package com.agentx.platform.persistence.jdbc;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Creates the PostgreSQL-only objects required by
 * {@code agentx.knowledge.index.mode=pgvector}: the {@code vector} extension,
 * the embedding table with an HNSW cosine index, and the GIN full-text index
 * over {@code search_tokens}.
 *
 * <p>This initializer is only constructed when pgvector mode is selected.
 * Any mismatch (non-PostgreSQL datasource, unavailable extension, embedding
 * dimension difference, existing table with another dimension) fails startup
 * instead of silently falling back to the truncated jdbc candidate scan.</p>
 */
public final class PgVectorSchemaInitializer {

    private static final TypeReference<Map<String, Integer>> TERM_TYPE =
        new TypeReference<>() {
        };

    public static final String VECTOR_TABLE = "agentx_knowledge_chunk_pgvector";
    public static final String HNSW_INDEX = "idx_agentx_knowledge_chunk_pgvector_hnsw";
    public static final String LEXICAL_INDEX = "idx_agentx_knowledge_chunk_index_tokens_gin";

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final PgVectorIndexConfig config;

    public PgVectorSchemaInitializer(
        DataSource dataSource,
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json,
        PgVectorIndexConfig config
    ) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.json = Objects.requireNonNull(json, "json");
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * Creates/verifies the pgvector schema and backfills lexical tokens and
     * vectors for rows indexed before this mode was enabled.
     *
     * @return true when the installed pgvector version supports iterative
     *     HNSW scans (0.8+) and the caller enabled them
     */
    public boolean initialize(int embeddingDimensions) {
        if (!JdbcPostgresSupport.isPostgres(dataSource)) {
            throw new IllegalStateException(
                "agentx.knowledge.index.mode=pgvector requires a PostgreSQL datasource; "
                    + "refusing to fall back to jdbc");
        }
        if (embeddingDimensions < 1 || embeddingDimensions != config.dimensions()) {
            throw new IllegalStateException(
                "agentx.knowledge.index.dimensions (" + config.dimensions()
                    + ") must be positive and match the embedding client dimensions ("
                    + embeddingDimensions + ")");
        }
        List<String> available = jdbc.query(
            "SELECT name FROM pg_available_extensions WHERE name = 'vector'",
            (resultSet, rowNumber) -> resultSet.getString(1));
        if (available.isEmpty()) {
            throw new IllegalStateException(
                "agentx.knowledge.index.mode=pgvector requires the PostgreSQL vector "
                    + "(pgvector) extension, but it is not installed on the server; "
                    + "install pgvector or switch back to mode=jdbc; "
                    + "refusing to fall back to jdbc");
        }
        try {
            jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector");
        } catch (RuntimeException failure) {
            throw new IllegalStateException(
                "agentx.knowledge.index.mode=pgvector could not enable the PostgreSQL "
                    + "vector extension; refusing to fall back to jdbc", failure);
        }
        String version = jdbc.query(
            "SELECT extversion FROM pg_extension WHERE extname = 'vector'",
            resultSet -> resultSet.next() ? resultSet.getString(1) : null);
        if (version == null) {
            throw new IllegalStateException(
                "agentx.knowledge.index.mode=pgvector requires the PostgreSQL vector "
                    + "extension, but it is not installed; refusing to fall back to jdbc");
        }
        int dimensions = config.dimensions();
        jdbc.execute(
            "CREATE TABLE IF NOT EXISTS " + VECTOR_TABLE + " ("
                + "chunk_id VARCHAR(80) NOT NULL PRIMARY KEY, "
                + "embedding vector(" + dimensions + ") NOT NULL)");
        String embeddingType = jdbc.queryForObject(
            "SELECT format_type(atttypid, atttypmod) FROM pg_attribute "
                + "WHERE attrelid = '" + VECTOR_TABLE + "'::regclass "
                + "AND attname = 'embedding' AND NOT attisdropped",
            String.class);
        if (!("vector(" + dimensions + ")").equalsIgnoreCase(embeddingType)) {
            throw new IllegalStateException(
                "Existing " + VECTOR_TABLE + " embedding column does not match the "
                    + "configured vector dimensions");
        }
        jdbc.execute(
            "CREATE INDEX IF NOT EXISTS " + HNSW_INDEX + " ON " + VECTOR_TABLE
                + " USING hnsw (embedding vector_cosine_ops) "
                + "WITH (m = " + config.hnswM()
                + ", ef_construction = " + config.hnswEfConstruction() + ")");
        jdbc.execute(
            "CREATE INDEX IF NOT EXISTS " + LEXICAL_INDEX
                + " ON agentx_knowledge_chunk_index USING gin "
                + "(to_tsvector('simple', COALESCE(search_tokens, '')))");
        backfillSearchTokens();
        backfillVectors();
        return config.iterativeScan() && versionAtLeast(version, 0, 8);
    }

    private void backfillSearchTokens() {
        List<Object[]> rows = jdbc.query(
            "SELECT chunk_id, term_counts_json FROM agentx_knowledge_chunk_index "
                + "WHERE search_tokens IS NULL",
            (resultSet, rowNumber) -> new Object[]{
                resultSet.getString(1), resultSet.getString(2)
            });
        if (rows.isEmpty()) {
            return;
        }
        List<Object[]> updates = new ArrayList<>(Math.min(rows.size(), 500));
        for (Object[] row : rows) {
            String chunkId = (String) row[0];
            updates.add(new Object[]{
                KnowledgeSearchTokens.fromTermCounts(readTermCounts((String) row[1])),
                chunkId
            });
            if (updates.size() >= 500) {
                jdbc.batchUpdate(
                    "UPDATE agentx_knowledge_chunk_index SET search_tokens = ? "
                        + "WHERE chunk_id = ?", updates);
                updates.clear();
            }
        }
        if (!updates.isEmpty()) {
            jdbc.batchUpdate(
                "UPDATE agentx_knowledge_chunk_index SET search_tokens = ? "
                    + "WHERE chunk_id = ?", updates);
        }
    }

    private Map<String, Integer> readTermCounts(String value) {
        try {
            Map<String, Integer> terms = json.readValue(value, TERM_TYPE);
            return terms == null ? Map.of() : new LinkedHashMap<>(terms);
        } catch (RuntimeException malformed) {
            throw new IllegalStateException("Stored knowledge term counts are not valid JSON");
        }
    }

    private void backfillVectors() {
        jdbc.update(
            "DELETE FROM " + VECTOR_TABLE + " v WHERE NOT EXISTS ("
                + "SELECT 1 FROM agentx_knowledge_chunk_index i WHERE i.chunk_id = v.chunk_id)");
        List<Object[]> rows = jdbc.query(
            "SELECT i.chunk_id, i.embedding_json FROM agentx_knowledge_chunk_index i "
                + "WHERE i.dimensions = ? AND NOT EXISTS ("
                + "SELECT 1 FROM " + VECTOR_TABLE + " v WHERE v.chunk_id = i.chunk_id)",
            (resultSet, rowNumber) -> new Object[]{
                resultSet.getString(1), resultSet.getString(2)
            },
            config.dimensions());
        if (rows.isEmpty()) {
            return;
        }
        List<Object[]> inserts = new ArrayList<>(Math.min(rows.size(), 500));
        for (Object[] row : rows) {
            float[] embedding;
            try {
                embedding = json.readValue((String) row[1], float[].class);
            } catch (RuntimeException malformed) {
                throw new IllegalStateException("Stored knowledge embedding is not valid JSON");
            }
            String literal = PgVectorValues.literal(
                embedding, config.dimensions(), "Stored knowledge embedding");
            inserts.add(new Object[]{row[0], literal});
            if (inserts.size() >= 500) {
                flushVectorInserts(inserts);
            }
        }
        if (!inserts.isEmpty()) {
            flushVectorInserts(inserts);
        }
    }

    private void flushVectorInserts(List<Object[]> inserts) {
        jdbc.batchUpdate(
            "INSERT INTO " + VECTOR_TABLE + " (chunk_id, embedding) VALUES (?, ?::vector)",
            inserts);
        inserts.clear();
    }

    static boolean versionAtLeast(String version, int major, int minor) {
        String[] parts = version == null ? new String[0] : version.split("[^0-9]+");
        int actualMajor = parts.length > 0 ? parse(parts[0]) : 0;
        int actualMinor = parts.length > 1 ? parse(parts[1]) : 0;
        return actualMajor > major || (actualMajor == major && actualMinor >= minor);
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }
}
