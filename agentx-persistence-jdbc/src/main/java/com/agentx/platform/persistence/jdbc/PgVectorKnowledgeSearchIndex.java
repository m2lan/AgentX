package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchCandidate;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * PostgreSQL native hybrid-retrieval index. Base-table writes are delegated to
 * {@link JdbcKnowledgeSearchIndex}; the same transaction additionally maintains
 * the {@code agentx_knowledge_chunk_pgvector} embedding rows.
 *
 * <p>Candidate queries push every authorization and lifecycle predicate into a
 * single SQL statement before any vector or full-text ranking. The vector route
 * uses the HNSW cosine index; the lexical route uses the GIN index over
 * {@code search_tokens} only. The authorized union is then scored, fused and
 * reranked by the hybrid searcher.</p>
 */
public final class PgVectorKnowledgeSearchIndex implements KnowledgeSearchIndex {

    private static final TypeReference<Map<String, Integer>> TERM_TYPE =
        new TypeReference<>() {
        };

    private static final String CANDIDATE_SELECT = """
        SELECT i.chunk_id, c.parent_chunk_id, i.tenant_id, i.workspace_id,
               i.kb_id, i.document_id, d.filename AS document_name,
               c.heading_path, c.locator, c.content,
               COALESCE(pc.content, '') AS parent_content,
               i.embedding_model, i.dimensions, i.embedding_json,
               i.token_count, i.term_counts_json, i.content_sha256,
               i.indexed_at
        """;

    private static final String CANDIDATE_JOINS = """
        JOIN agentx_knowledge_chunk c
          ON c.chunk_id = i.chunk_id AND c.tenant_id = i.tenant_id
         AND c.workspace_id = i.workspace_id AND c.kb_id = i.kb_id
         AND c.document_id = i.document_id AND c.enabled = TRUE
        JOIN agentx_knowledge_document d
          ON d.document_id = i.document_id AND d.tenant_id = i.tenant_id
         AND d.workspace_id = i.workspace_id AND d.kb_id = i.kb_id
         AND d.status = 'READY'
        JOIN agentx_knowledge_base b
          ON b.tenant_id = i.tenant_id AND b.workspace_id = i.workspace_id
         AND b.kb_id = i.kb_id AND b.status = 'ACTIVE'
         AND b.embedding_model = i.embedding_model
        LEFT JOIN agentx_knowledge_chunk pc
          ON pc.chunk_id = c.parent_chunk_id AND pc.tenant_id = c.tenant_id
         AND pc.workspace_id = c.workspace_id AND pc.kb_id = c.kb_id
         AND pc.enabled = TRUE
        """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final PgVectorIndexConfig config;
    private final boolean iterativeScanSupported;
    private final JdbcKnowledgeSearchIndex base;
    private final RowMapper<KnowledgeSearchCandidate> candidateMapper = this::mapCandidate;

    public PgVectorKnowledgeSearchIndex(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json,
        PgVectorIndexConfig config,
        boolean iterativeScanSupported
    ) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.json = Objects.requireNonNull(json, "json");
        this.config = Objects.requireNonNull(config, "config");
        this.iterativeScanSupported = iterativeScanSupported;
        this.base = new JdbcKnowledgeSearchIndex(jdbc, transactions, json);
    }

    @Override
    public void replaceDocumentIndex(
        String documentId,
        List<KnowledgeChunkIndexEntry> entries
    ) {
        Objects.requireNonNull(entries, "entries");
        for (KnowledgeChunkIndexEntry entry : entries) {
            Objects.requireNonNull(entry, "entry");
            if (!documentId.equals(entry.documentId())) {
                throw new IllegalArgumentException(
                    "Index entry does not belong to the indexed document");
            }
            validateEntryDimensions(entry);
        }
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                "DELETE FROM agentx_knowledge_chunk_pgvector v USING "
                    + "agentx_knowledge_chunk_index i "
                    + "WHERE v.chunk_id = i.chunk_id AND i.document_id = ?",
                documentId);
            base.replaceDocumentIndex(documentId, entries);
            for (KnowledgeChunkIndexEntry entry : entries) {
                upsertVector(entry);
            }
        });
    }

    @Override
    public void upsertChunkIndex(KnowledgeChunkIndexEntry entry) {
        Objects.requireNonNull(entry, "entry");
        validateEntryDimensions(entry);
        transactions.executeWithoutResult(status -> {
            base.upsertChunkIndex(entry);
            upsertVector(entry);
        });
    }

    @Override
    public void deleteDocumentIndex(String documentId) {
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                "DELETE FROM agentx_knowledge_chunk_pgvector v USING "
                    + "agentx_knowledge_chunk_index i "
                    + "WHERE v.chunk_id = i.chunk_id AND i.document_id = ?",
                documentId);
            base.deleteDocumentIndex(documentId);
        });
    }

    @Override
    public void deleteChunkIndex(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId
    ) {
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                """
                    DELETE FROM agentx_knowledge_chunk_pgvector v USING
                        agentx_knowledge_chunk_index i
                    WHERE v.chunk_id = i.chunk_id
                      AND i.tenant_id = ? AND i.workspace_id = ? AND i.kb_id = ?
                      AND i.document_id = ? AND i.chunk_id = ?
                    """,
                tenantId, workspaceId, kbId, documentId, chunkId);
            base.deleteChunkIndex(
                tenantId, workspaceId, kbId, documentId, chunkId);
        });
    }

    @Override
    public void updateChunkEnabled(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        boolean enabled,
        Instant now
    ) {
        // The pgvector row is keyed by chunk_id only; every candidate query
        // joins the base index row and applies i.enabled, c.enabled and the
        // parent enabled predicates, so no vector-table update is required.
        base.updateChunkEnabled(
            tenantId, workspaceId, kbId, documentId, chunkId, enabled, now);
    }

    @Override
    public List<KnowledgeSearchCandidate> findCandidates(
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        int limit
    ) {
        return base.findCandidates(scope, embeddingModel, dimensions, limit);
    }

    @Override
    public List<KnowledgeSearchCandidate> findCandidates(
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        float[] queryVector,
        List<String> queryTerms,
        int vectorTopK,
        int lexicalTopK
    ) {
        Objects.requireNonNull(scope, "scope");
        if (embeddingModel == null || embeddingModel.isBlank() || dimensions < 1) {
            return List.of();
        }
        if (dimensions != config.dimensions()) {
            throw new IllegalStateException(
                "Query embedding dimensions do not match the configured pgvector dimensions");
        }
        List<String> kbIds = scope.sortedKbIds();
        if (kbIds.isEmpty()) {
            return List.of();
        }
        if (vectorTopK > 0 && queryVector == null) {
            throw new IllegalStateException("pgvector search requires a query embedding");
        }
        if (queryVector != null && queryVector.length != config.dimensions()) {
            throw new IllegalStateException(
                "Query embedding dimensions do not match the configured pgvector dimensions");
        }
        List<String> terms = queryTerms == null
            ? List.of()
            : queryTerms.stream()
                .filter(term -> term != null && !term.isBlank())
                .distinct()
                .toList();
        Map<String, KnowledgeSearchCandidate> union = new LinkedHashMap<>();
        if (vectorTopK > 0) {
            for (KnowledgeSearchCandidate candidate : vectorCandidates(
                scope, embeddingModel, dimensions, queryVector, kbIds, vectorTopK)) {
                union.putIfAbsent(candidate.chunkId(), candidate);
            }
        }
        if (lexicalTopK > 0 && !terms.isEmpty()) {
            for (KnowledgeSearchCandidate candidate : lexicalCandidates(
                scope, embeddingModel, dimensions, String.join(" ", terms),
                kbIds, lexicalTopK)) {
                union.putIfAbsent(candidate.chunkId(), candidate);
            }
        }
        return List.copyOf(union.values());
    }

    private List<KnowledgeSearchCandidate> vectorCandidates(
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        float[] queryVector,
        List<String> kbIds,
        int topK
    ) {
        String literal = PgVectorValues.literal(
            queryVector, config.dimensions(), "Query embedding");
        List<Object> arguments = new ArrayList<>();
        StringBuilder sql = new StringBuilder(CANDIDATE_SELECT)
            .append("FROM agentx_knowledge_chunk_index i ")
            .append("JOIN agentx_knowledge_chunk_pgvector v ON v.chunk_id = i.chunk_id ")
            .append(CANDIDATE_JOINS)
            .append(" WHERE ");
        appendAuthorizationPredicates(
            sql, arguments, scope, embeddingModel, dimensions, kbIds);
        sql.append(" ORDER BY v.embedding <=> ?::vector LIMIT ?");
        arguments.add(literal);
        arguments.add(topK);
        List<KnowledgeSearchCandidate> approximate = transactions.execute(status -> {
            if (iterativeScanSupported) {
                jdbc.execute("SET LOCAL hnsw.iterative_scan = 'relaxed_order'");
                jdbc.execute(
                    "SET LOCAL hnsw.max_scan_tuples = " + config.maxScanTuples());
            }
            jdbc.execute("SET LOCAL hnsw.ef_search = " + config.efSearch());
            return jdbc.query(sql.toString(), candidateMapper, arguments.toArray());
        });
        if (approximate == null) {
            approximate = List.of();
        }
        if (!config.exactFallback() || approximate.size() >= topK) {
            return approximate;
        }
        /*
         * HNSW is an approximate index. With highly selective predicates the
         * index scan can exhaust its candidate list (or its iterative-scan
         * tuple budget) before finding topK authorized rows, which would
         * silently miss relevant chunks. When fewer than topK rows come back,
         * rerun the identical authorized query with index scans disabled for
         * this transaction only: the planner then evaluates the full filtered
         * set and sorts by exact cosine distance. The transaction-local
         * settings revert on commit/rollback.
         */
        List<KnowledgeSearchCandidate> exact = transactions.execute(status -> {
            jdbc.execute("SET LOCAL enable_indexscan = off");
            jdbc.execute("SET LOCAL enable_bitmapscan = off");
            return jdbc.query(sql.toString(), candidateMapper, arguments.toArray());
        });
        return exact == null ? approximate : exact;
    }

    private List<KnowledgeSearchCandidate> lexicalCandidates(
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        String joinedTerms,
        List<String> kbIds,
        int topK
    ) {
        List<Object> arguments = new ArrayList<>();
        StringBuilder sql = new StringBuilder(CANDIDATE_SELECT)
            .append("FROM agentx_knowledge_chunk_index i ")
            .append(CANDIDATE_JOINS)
            .append(" WHERE ");
        appendAuthorizationPredicates(
            sql, arguments, scope, embeddingModel, dimensions, kbIds);
        sql.append(
                " AND to_tsvector('simple', COALESCE(i.search_tokens, '')) "
                    + "@@ plainto_tsquery('simple', ?)")
            .append(
                " ORDER BY ts_rank_cd(to_tsvector('simple', "
                    + "COALESCE(i.search_tokens, '')), "
                    + "plainto_tsquery('simple', ?)) DESC, i.chunk_id LIMIT ?");
        arguments.add(joinedTerms);
        arguments.add(joinedTerms);
        arguments.add(topK);
        return jdbc.query(sql.toString(), candidateMapper, arguments.toArray());
    }

    private void appendAuthorizationPredicates(
        StringBuilder sql,
        List<Object> arguments,
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        List<String> kbIds
    ) {
        sql.append(
                """
                i.tenant_id = ? AND i.workspace_id = ?
                  AND i.enabled = TRUE
                  AND i.embedding_model = ? AND i.dimensions = ?
                  AND i.content_sha256 = c.content_sha256
                  AND (c.parent_chunk_id IS NULL OR pc.chunk_id IS NOT NULL)
                """);
        arguments.add(scope.tenantId());
        arguments.add(scope.workspaceId());
        arguments.add(embeddingModel);
        arguments.add(dimensions);
        sql.append(" AND i.kb_id IN (");
        for (int i = 0; i < kbIds.size(); i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append('?');
            arguments.add(kbIds.get(i));
        }
        sql.append(')');
        List<String> roles = scope.sortedRoles();
        if (roles.isEmpty()) {
            sql.append(" AND b.allowed_roles_json = '[]'");
        } else {
            sql.append(
                """
                     AND (b.allowed_roles_json = '[]' OR EXISTS (
                         SELECT 1 FROM agentx_knowledge_base_role br
                         WHERE br.tenant_id = b.tenant_id
                           AND br.workspace_id = b.workspace_id
                           AND br.kb_id = b.kb_id AND br.role IN (""");
            for (int i = 0; i < roles.size(); i++) {
                if (i > 0) {
                    sql.append(", ");
                }
                sql.append('?');
                arguments.add(roles.get(i));
            }
            sql.append(")))");
        }
    }

    private void validateEntryDimensions(KnowledgeChunkIndexEntry entry) {
        if (entry.dimensions() != config.dimensions()
            || entry.embedding().length != config.dimensions()) {
            throw new IllegalStateException(
                "Knowledge index embedding dimensions do not match the configured "
                    + "pgvector dimensions");
        }
    }

    private void upsertVector(KnowledgeChunkIndexEntry entry) {
        jdbc.update(
            "INSERT INTO agentx_knowledge_chunk_pgvector (chunk_id, embedding) "
                + "VALUES (?, ?::vector) ON CONFLICT (chunk_id) "
                + "DO UPDATE SET embedding = EXCLUDED.embedding",
            entry.chunkId(),
            PgVectorValues.literal(
                entry.embedding(), config.dimensions(), "Knowledge index embedding"));
    }

    private KnowledgeSearchCandidate mapCandidate(ResultSet resultSet, int rowNumber)
        throws SQLException {
        float[] embedding = readEmbedding(resultSet.getString("embedding_json"));
        if (embedding.length != resultSet.getInt("dimensions")) {
            throw new IllegalStateException(
                "Stored knowledge embedding dimension is inconsistent");
        }
        return new KnowledgeSearchCandidate(
            resultSet.getString("chunk_id"),
            resultSet.getString("parent_chunk_id"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("kb_id"),
            resultSet.getString("document_id"),
            resultSet.getString("document_name"),
            resultSet.getString("heading_path"),
            resultSet.getString("locator"),
            resultSet.getString("content"),
            resultSet.getString("parent_content"),
            resultSet.getString("embedding_model"),
            resultSet.getInt("dimensions"),
            embedding,
            resultSet.getInt("token_count"),
            readTermCounts(resultSet.getString("term_counts_json")),
            resultSet.getString("content_sha256"),
            JdbcValues.instant(resultSet, "indexed_at"));
    }

    private float[] readEmbedding(String value) {
        try {
            float[] embedding = json.readValue(value, float[].class);
            return embedding == null ? new float[0] : embedding;
        } catch (RuntimeException malformed) {
            throw new IllegalStateException("Stored knowledge embedding is not valid JSON");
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
}
