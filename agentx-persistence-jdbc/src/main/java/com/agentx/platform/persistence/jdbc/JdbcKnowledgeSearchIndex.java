package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchCandidate;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * JDBC hybrid-retrieval index. Candidate selection is a single SQL statement
 * with every security predicate pushed down: tenant, workspace, verified role
 * intersection, bound KB ids, ACTIVE base, READY document, enabled child and
 * enabled parent chunk. The in-memory scorer never sees unauthorized rows.
 */
public final class JdbcKnowledgeSearchIndex implements KnowledgeSearchIndex {

    private static final TypeReference<Map<String, Integer>> TERM_TYPE =
        new TypeReference<>() {
        };

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final RowMapper<KnowledgeSearchCandidate> candidateMapper = this::mapCandidate;

    public JdbcKnowledgeSearchIndex(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json
    ) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.json = Objects.requireNonNull(json, "json");
    }

    public JdbcKnowledgeSearchIndex(JdbcTemplate jdbc, ObjectMapper json) {
        this(jdbc, new TransactionTemplate(
            new DataSourceTransactionManager(
                Objects.requireNonNull(jdbc, "jdbc").getDataSource())), json);
    }

    @Override
    public void replaceDocumentIndex(
        String documentId,
        List<KnowledgeChunkIndexEntry> entries
    ) {
        Objects.requireNonNull(entries, "entries");
        for (KnowledgeChunkIndexEntry entry : entries) {
            if (!documentId.equals(entry.documentId())) {
                throw new IllegalArgumentException(
                    "Index entry does not belong to the indexed document");
            }
        }
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                "DELETE FROM agentx_knowledge_chunk_index WHERE document_id = ?",
                documentId);
            for (KnowledgeChunkIndexEntry entry : entries) {
                insert(entry);
            }
        });
    }

    @Override
    public void upsertChunkIndex(KnowledgeChunkIndexEntry entry) {
        Objects.requireNonNull(entry, "entry");
        transactions.executeWithoutResult(status -> {
            jdbc.update(
                "DELETE FROM agentx_knowledge_chunk_index WHERE chunk_id = ?",
                entry.chunkId());
            insert(entry);
        });
    }

    @Override
    public void deleteDocumentIndex(String documentId) {
        jdbc.update(
            "DELETE FROM agentx_knowledge_chunk_index WHERE document_id = ?",
            documentId);
    }

    @Override
    public void deleteChunkIndex(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId
    ) {
        jdbc.update(
            """
                DELETE FROM agentx_knowledge_chunk_index
                WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?
                  AND document_id = ? AND chunk_id = ?
                """,
            tenantId, workspaceId, kbId, documentId, chunkId);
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
        jdbc.update(
            """
                UPDATE agentx_knowledge_chunk_index
                SET enabled = ?, updated_at = ?
                WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?
                  AND document_id = ? AND chunk_id = ?
                """,
            enabled, JdbcValues.timestamp(now),
            tenantId, workspaceId, kbId, documentId, chunkId);
    }

    @Override
    public List<KnowledgeSearchCandidate> findCandidates(
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        int limit
    ) {
        Objects.requireNonNull(scope, "scope");
        if (embeddingModel == null || embeddingModel.isBlank() || dimensions < 1 || limit < 1) {
            return List.of();
        }
        List<String> kbIds = scope.sortedKbIds();
        if (kbIds.isEmpty()) {
            return List.of();
        }
        List<String> roles = scope.sortedRoles();
        StringBuilder sql = new StringBuilder(
            """
                SELECT i.chunk_id, c.parent_chunk_id, i.tenant_id, i.workspace_id,
                       i.kb_id, i.document_id, d.filename AS document_name,
                       c.heading_path, c.locator, c.content,
                       COALESCE(pc.content, '') AS parent_content,
                       i.embedding_model, i.dimensions, i.embedding_json,
                       i.token_count, i.term_counts_json, i.content_sha256,
                       i.indexed_at
                FROM agentx_knowledge_chunk_index i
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
                WHERE i.tenant_id = ? AND i.workspace_id = ?
                  AND i.enabled = TRUE
                  AND i.embedding_model = ? AND i.dimensions = ?
                  AND i.content_sha256 = c.content_sha256
                  AND (c.parent_chunk_id IS NULL OR pc.chunk_id IS NOT NULL)
                """);
        List<Object> arguments = new ArrayList<>(List.of(
            scope.tenantId(), scope.workspaceId(), embeddingModel, dimensions));
        sql.append(" AND i.kb_id IN (");
        for (int i = 0; i < kbIds.size(); i++) {
            if (i > 0) {
                sql.append(", ");
            }
            sql.append('?');
            arguments.add(kbIds.get(i));
        }
        sql.append(')');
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
        sql.append(" ORDER BY i.chunk_id LIMIT ?");
        arguments.add(limit);
        return jdbc.query(sql.toString(), candidateMapper, arguments.toArray());
    }

    private void insert(KnowledgeChunkIndexEntry entry) {
        jdbc.update(
            """
                INSERT INTO agentx_knowledge_chunk_index
                    (chunk_id, tenant_id, workspace_id, kb_id, document_id, enabled,
                     embedding_model, dimensions, embedding_json, token_count,
                     term_counts_json, search_tokens, content_sha256, indexed_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            entry.chunkId(), entry.tenantId(), entry.workspaceId(), entry.kbId(),
            entry.documentId(), entry.enabled(), entry.embeddingModel(),
            entry.dimensions(), writeJson(entry.embedding()), entry.tokenCount(),
            writeJson(entry.termCounts()),
            KnowledgeSearchTokens.fromTermCounts(entry.termCounts()),
            entry.contentSha256(),
            JdbcValues.timestamp(entry.indexedAt()),
            JdbcValues.timestamp(entry.indexedAt()));
    }

    private KnowledgeSearchCandidate mapCandidate(ResultSet resultSet, int rowNumber)
        throws SQLException {
        float[] embedding = readEmbedding(resultSet.getString("embedding_json"));
        if (embedding.length != resultSet.getInt("dimensions")) {
            throw new IllegalStateException("Stored knowledge embedding dimension is inconsistent");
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

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Knowledge index metadata is not JSON-serializable");
        }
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
