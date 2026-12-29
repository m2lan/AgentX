package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeBaseCursor;
import com.agentx.platform.core.knowledge.KnowledgeBaseStatus;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeChunkCursor;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeDocumentCursor;
import com.agentx.platform.core.knowledge.KnowledgeStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC implementation of knowledge-base, document and chunk persistence.
 * Mutating paths use conditional UPDATEs and transaction boundaries; every
 * list uses a stable keyset order rather than an offset.
 */
public final class JdbcKnowledgeStore implements KnowledgeStore {

    private static final TypeReference<List<String>> ROLES_TYPE = new TypeReference<>() {
    };
    private static final String BASE_COLUMNS = """
        tenant_id, workspace_id, kb_id, name, description, status,
        chunk_config_json, allowed_roles_json, embedding_model, revision,
        created_at, created_by, updated_at, updated_by
        """;
    private static final String DOCUMENT_COLUMNS = """
        document_id, tenant_id, workspace_id, kb_id, filename, mime_type, size_bytes,
        content_sha256, raw_content_blob, status, error_code, lease_owner,
        lease_expires_at, attempt_count, created_at, updated_at, indexed_at
        """;
    private static final String CHUNK_COLUMNS = """
        chunk_id, tenant_id, workspace_id, kb_id, document_id, parent_chunk_id,
        chunk_index, heading_path, locator, content, token_estimate, enabled,
        content_sha256, created_at, updated_at
        """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final RowMapper<KnowledgeBase> baseMapper = this::mapBase;
    private final RowMapper<KnowledgeDocument> documentMapper = this::mapDocument;
    private final RowMapper<KnowledgeChunk> chunkMapper = this::mapChunk;

    public JdbcKnowledgeStore(
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        ObjectMapper json
    ) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.json = Objects.requireNonNull(json, "json");
    }

    public JdbcKnowledgeStore(JdbcTemplate jdbc, ObjectMapper json) {
        this(jdbc, new TransactionTemplate(
            new DataSourceTransactionManager(
                Objects.requireNonNull(jdbc, "jdbc").getDataSource())), json);
    }

    @Override
    public void insertBase(KnowledgeBase base) {
        transactions.executeWithoutResult(status -> {
            try {
                jdbc.update(
                    """
                        INSERT INTO agentx_knowledge_base
                            (tenant_id, workspace_id, kb_id, name, description, status,
                             chunk_config_json, allowed_roles_json, embedding_model, revision,
                             created_at, created_by, updated_at, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                    base.tenantId(), base.workspaceId(), base.kbId(), base.name(),
                    base.description(), base.status().name(),
                    writeJson(base.chunkConfig()), writeJson(base.allowedRoles()),
                    base.embeddingModel(), base.revision(),
                    JdbcValues.timestamp(base.createdAt()), base.createdBy(),
                    JdbcValues.timestamp(base.updatedAt()), base.updatedBy());
            } catch (DataIntegrityViolationException duplicate) {
                throw conflict("Knowledge base already exists");
            }
            replaceRoles(base.tenantId(), base.workspaceId(), base.kbId(),
                base.allowedRoles());
        });
    }

    @Override
    public Optional<KnowledgeBase> findBase(
        String tenantId,
        String workspaceId,
        String kbId
    ) {
        return jdbc.query(
            "SELECT " + BASE_COLUMNS + " FROM agentx_knowledge_base"
                + " WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?",
            baseMapper, tenantId, workspaceId, kbId
        ).stream().findFirst();
    }

    @Override
    public List<KnowledgeBase> listBases(
        String tenantId,
        String workspaceId,
        KnowledgeBaseCursor after,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT " + BASE_COLUMNS
            + " FROM agentx_knowledge_base WHERE tenant_id = ? AND workspace_id = ?");
        List<Object> args = new ArrayList<>(List.of(tenantId, workspaceId));
        if (after != null) {
            sql.append(
                " AND (updated_at < ? OR (updated_at = ? AND kb_id < ?))");
            long updatedAt = after.updatedAt().toEpochMilli();
            args.add(updatedAt);
            args.add(updatedAt);
            args.add(after.kbId());
        }
        sql.append(" ORDER BY updated_at DESC, kb_id DESC LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), baseMapper, args.toArray());
    }

    @Override
    public KnowledgeBase updateBase(KnowledgeBase base, long expectedRevision) {
        transactions.executeWithoutResult(status -> {
            int updated = jdbc.update(
                """
                    UPDATE agentx_knowledge_base
                    SET name = ?, description = ?, status = ?, chunk_config_json = ?,
                        allowed_roles_json = ?, embedding_model = ?, revision = ?,
                        updated_at = ?, updated_by = ?
                    WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?
                      AND revision = ?
                    """,
                base.name(), base.description(), base.status().name(),
                writeJson(base.chunkConfig()), writeJson(base.allowedRoles()),
                base.embeddingModel(), base.revision(),
                JdbcValues.timestamp(base.updatedAt()), base.updatedBy(),
                base.tenantId(), base.workspaceId(), base.kbId(), expectedRevision);
            if (updated != 1) {
                if (findBase(base.tenantId(), base.workspaceId(), base.kbId()).isEmpty()) {
                    throw PlatformException.notFound("Knowledge base not found");
                }
                throw conflict("Knowledge base has been modified; reload and retry");
            }
            replaceRoles(base.tenantId(), base.workspaceId(), base.kbId(),
                base.allowedRoles());
        });
        return findBase(base.tenantId(), base.workspaceId(), base.kbId())
            .orElseThrow(() -> PlatformException.notFound("Knowledge base not found"));
    }

    @Override
    public void insertDocument(KnowledgeDocument document) {
        try {
            jdbc.update(
                """
                    INSERT INTO agentx_knowledge_document
                        (document_id, tenant_id, workspace_id, kb_id, filename, mime_type,
                         size_bytes, content_sha256, raw_content_blob, status, error_code,
                         lease_owner, lease_expires_at, attempt_count, created_at,
                         updated_at, indexed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                document.documentId(), document.tenantId(), document.workspaceId(),
                document.kbId(), document.filename(), document.mimeType(),
                document.sizeBytes(), document.contentSha256(), document.rawContent(),
                document.status().name(), document.errorCode(), document.leaseOwner(),
                JdbcValues.timestamp(document.leaseExpiresAt()), document.attemptCount(),
                JdbcValues.timestamp(document.createdAt()),
                JdbcValues.timestamp(document.updatedAt()),
                JdbcValues.timestamp(document.indexedAt()));
        } catch (DataIntegrityViolationException duplicate) {
            throw conflict(
                "A document with the same content already exists in this knowledge base");
        }
    }

    @Override
    public Optional<KnowledgeDocument> findDocument(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId
    ) {
        return jdbc.query(
            "SELECT " + DOCUMENT_COLUMNS + " FROM agentx_knowledge_document"
                + " WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?"
                + " AND document_id = ?",
            documentMapper, tenantId, workspaceId, kbId, documentId
        ).stream().findFirst();
    }

    @Override
    public Optional<KnowledgeDocument> findDocumentBySha(
        String tenantId,
        String workspaceId,
        String kbId,
        String contentSha256
    ) {
        return jdbc.query(
            "SELECT " + DOCUMENT_COLUMNS + " FROM agentx_knowledge_document"
                + " WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?"
                + " AND content_sha256 = ?",
            documentMapper, tenantId, workspaceId, kbId, contentSha256
        ).stream().findFirst();
    }

    @Override
    public List<KnowledgeDocument> listDocuments(
        String tenantId,
        String workspaceId,
        String kbId,
        KnowledgeDocumentCursor after,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT " + DOCUMENT_COLUMNS
            + " FROM agentx_knowledge_document"
            + " WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?");
        List<Object> args = new ArrayList<>(List.of(tenantId, workspaceId, kbId));
        if (after != null) {
            sql.append(
                " AND (created_at < ? OR (created_at = ? AND document_id < ?))");
            long createdAt = after.createdAt().toEpochMilli();
            args.add(createdAt);
            args.add(createdAt);
            args.add(after.documentId());
        }
        sql.append(" ORDER BY created_at DESC, document_id DESC LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), documentMapper, args.toArray());
    }

    @Override
    public boolean resetDocumentForIngestion(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        Instant now
    ) {
        return jdbc.update(
            """
                UPDATE agentx_knowledge_document
                SET status = 'PENDING', error_code = NULL, lease_owner = NULL,
                    lease_expires_at = NULL, updated_at = ?, indexed_at = NULL
                WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?
                  AND document_id = ? AND status IN ('FAILED', 'READY')
                """,
            JdbcValues.timestamp(now), tenantId, workspaceId, kbId, documentId
        ) == 1;
    }

    @Override
    public List<KnowledgeDocument> claimPendingDocuments(
        String workerId,
        Instant now,
        Instant leaseExpiresAt,
        int limit
    ) {
        if (workerId == null || workerId.isBlank()
            || leaseExpiresAt == null || !leaseExpiresAt.isAfter(now)
            || limit < 1) {
            throw new IllegalArgumentException(
                "A worker, future lease and positive limit are required");
        }
        List<String> candidates = jdbc.query(
            """
                SELECT document_id FROM agentx_knowledge_document
                WHERE status IN ('PENDING', 'PARSING', 'CHUNKING', 'INDEXING')
                  AND (status = 'PENDING' OR lease_expires_at IS NULL
                       OR lease_expires_at <= ?)
                ORDER BY created_at, document_id
                LIMIT ?
                """,
            (resultSet, rowNumber) -> resultSet.getString(1),
            JdbcValues.timestamp(now), limit);
        List<KnowledgeDocument> claimed = new ArrayList<>();
        for (String documentId : candidates) {
            KnowledgeDocument document = transactions.execute(status -> {
                int updated = jdbc.update(
                    """
                        UPDATE agentx_knowledge_document
                        SET status = 'PARSING', lease_owner = ?, lease_expires_at = ?,
                            attempt_count = attempt_count + 1, error_code = NULL,
                            updated_at = ?
                        WHERE document_id = ?
                          AND status IN ('PENDING', 'PARSING', 'CHUNKING', 'INDEXING')
                          AND (status = 'PENDING' OR lease_expires_at IS NULL
                               OR lease_expires_at <= ?)
                        """,
                    workerId, JdbcValues.timestamp(leaseExpiresAt),
                    JdbcValues.timestamp(now), documentId,
                    JdbcValues.timestamp(now));
                if (updated != 1) {
                    return null;
                }
                return findDocumentById(documentId).orElse(null);
            });
            if (document != null) {
                claimed.add(document);
            }
        }
        return claimed;
    }

    @Override
    public boolean transitionDocument(
        String documentId,
        String workerId,
        DocumentStatus expected,
        DocumentStatus target,
        Instant now
    ) {
        return jdbc.update(
            """
                UPDATE agentx_knowledge_document
                SET status = ?, updated_at = ?
                WHERE document_id = ? AND lease_owner = ? AND status = ?
                """,
            target.name(), JdbcValues.timestamp(now), documentId,
            workerId, expected.name()) == 1;
    }

    @Override
    public boolean renewDocumentLease(
        String documentId,
        String workerId,
        Instant now,
        Instant leaseExpiresAt
    ) {
        return jdbc.update(
            """
                UPDATE agentx_knowledge_document
                SET lease_expires_at = ?, updated_at = ?
                WHERE document_id = ? AND lease_owner = ?
                  AND status IN ('PARSING', 'CHUNKING', 'INDEXING')
                """,
            JdbcValues.timestamp(leaseExpiresAt), JdbcValues.timestamp(now),
            documentId, workerId
        ) == 1;
    }

    @Override
    public boolean finishDocument(String documentId, String workerId, Instant now) {
        return jdbc.update(
            """
                UPDATE agentx_knowledge_document
                SET status = 'READY', error_code = NULL, lease_owner = NULL,
                    lease_expires_at = NULL, updated_at = ?, indexed_at = ?
                WHERE document_id = ? AND lease_owner = ? AND status = 'INDEXING'
                """,
            JdbcValues.timestamp(now), JdbcValues.timestamp(now),
            documentId, workerId
        ) == 1;
    }

    @Override
    public boolean failDocument(
        String documentId,
        String workerId,
        String errorCode,
        Instant now
    ) {
        return jdbc.update(
            """
                UPDATE agentx_knowledge_document
                SET status = 'FAILED', error_code = ?, lease_owner = NULL,
                    lease_expires_at = NULL, updated_at = ?
                WHERE document_id = ? AND lease_owner = ?
                  AND status IN ('PARSING', 'CHUNKING', 'INDEXING')
                """,
            errorCode, JdbcValues.timestamp(now), documentId, workerId
        ) == 1;
    }

    @Override
    public void replaceChunks(String documentId, List<KnowledgeChunk> chunks) {
        validateChunks(documentId, chunks);
        transactions.executeWithoutResult(status -> insertChunks(documentId, chunks));
    }

    @Override
    public boolean replaceChunksForWorker(
        String documentId,
        String workerId,
        List<KnowledgeChunk> chunks,
        Instant now
    ) {
        validateChunks(documentId, chunks);
        Boolean replaced = transactions.execute(status -> {
            int owned = jdbc.update(
                """
                    UPDATE agentx_knowledge_document
                    SET updated_at = ?
                    WHERE document_id = ? AND lease_owner = ? AND status = 'INDEXING'
                    """,
                JdbcValues.timestamp(now), documentId, workerId);
            if (owned != 1) {
                return false;
            }
            insertChunks(documentId, chunks);
            return true;
        });
        return Boolean.TRUE.equals(replaced);
    }

    private static void validateChunks(String documentId, List<KnowledgeChunk> chunks) {
        Objects.requireNonNull(chunks, "chunks");
        for (KnowledgeChunk chunk : chunks) {
            if (!documentId.equals(chunk.documentId())) {
                throw new IllegalArgumentException(
                    "Chunk does not belong to the document being indexed");
            }
        }
    }

    private void insertChunks(String documentId, List<KnowledgeChunk> chunks) {
        jdbc.update(
            "DELETE FROM agentx_knowledge_chunk WHERE document_id = ?",
            documentId);
        for (KnowledgeChunk chunk : chunks) {
            jdbc.update(
                """
                    INSERT INTO agentx_knowledge_chunk
                        (chunk_id, tenant_id, workspace_id, kb_id, document_id,
                         parent_chunk_id, chunk_index, heading_path, locator,
                         content, token_estimate, enabled, content_sha256,
                         created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                chunk.chunkId(), chunk.tenantId(), chunk.workspaceId(),
                chunk.kbId(), chunk.documentId(), chunk.parentChunkId(),
                chunk.chunkIndex(), chunk.headingPath(), chunk.locator(),
                chunk.content(), chunk.tokenEstimate(), chunk.enabled(),
                chunk.contentSha256(), JdbcValues.timestamp(chunk.createdAt()),
                JdbcValues.timestamp(chunk.updatedAt()));
        }
    }

    @Override
    public Optional<KnowledgeChunk> findChunk(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId
    ) {
        return jdbc.query(
            "SELECT " + CHUNK_COLUMNS + " FROM agentx_knowledge_chunk"
                + " WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?"
                + " AND document_id = ? AND chunk_id = ?",
            chunkMapper, tenantId, workspaceId, kbId, documentId, chunkId
        ).stream().findFirst();
    }

    @Override
    public List<KnowledgeChunk> listChunks(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        Boolean enabled,
        KnowledgeChunkCursor after,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT " + CHUNK_COLUMNS
            + " FROM agentx_knowledge_chunk"
            + " WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?"
            + " AND document_id = ?");
        List<Object> args = new ArrayList<>(
            List.of(tenantId, workspaceId, kbId, documentId));
        if (enabled != null) {
            sql.append(" AND enabled = ?");
            args.add(enabled);
        }
        if (after != null) {
            sql.append(
                " AND (chunk_index > ? OR (chunk_index = ? AND chunk_id > ?))");
            args.add(after.chunkIndex());
            args.add(after.chunkIndex());
            args.add(after.chunkId());
        }
        sql.append(" ORDER BY chunk_index, chunk_id LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), chunkMapper, args.toArray());
    }

    @Override
    public Optional<KnowledgeChunk> updateChunkEnabled(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        boolean enabled,
        Instant now
    ) {
        int updated = jdbc.update(
            """
                UPDATE agentx_knowledge_chunk
                SET enabled = ?, updated_at = ?
                WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?
                  AND document_id = ? AND chunk_id = ?
                """,
            enabled, JdbcValues.timestamp(now), tenantId, workspaceId, kbId,
            documentId, chunkId);
        if (updated != 1) {
            return Optional.empty();
        }
        return findChunk(tenantId, workspaceId, kbId, documentId, chunkId);
    }

    @Override
    public Optional<KnowledgeChunk> updateChunkContent(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        String content,
        String contentSha256,
        int tokenEstimate,
        Instant now
    ) {
        int updated = jdbc.update(
            """
                UPDATE agentx_knowledge_chunk
                SET content = ?, content_sha256 = ?, token_estimate = ?, updated_at = ?
                WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?
                  AND document_id = ? AND chunk_id = ?
                """,
            content, contentSha256, tokenEstimate, JdbcValues.timestamp(now),
            tenantId, workspaceId, kbId, documentId, chunkId);
        if (updated != 1) {
            return Optional.empty();
        }
        return findChunk(tenantId, workspaceId, kbId, documentId, chunkId);
    }

    private Optional<KnowledgeDocument> findDocumentById(String documentId) {
        return jdbc.query(
            "SELECT " + DOCUMENT_COLUMNS + " FROM agentx_knowledge_document"
                + " WHERE document_id = ?",
            documentMapper, documentId
        ).stream().findFirst();
    }

    private void replaceRoles(
        String tenantId,
        String workspaceId,
        String kbId,
        List<String> roles
    ) {
        jdbc.update(
            "DELETE FROM agentx_knowledge_base_role "
                + "WHERE tenant_id = ? AND workspace_id = ? AND kb_id = ?",
            tenantId, workspaceId, kbId);
        for (String role : roles) {
            jdbc.update(
                """
                    INSERT INTO agentx_knowledge_base_role
                        (tenant_id, workspace_id, kb_id, role)
                    VALUES (?, ?, ?, ?)
                    """,
                tenantId, workspaceId, kbId, role);
        }
    }

    private KnowledgeBase mapBase(ResultSet resultSet, int rowNumber) throws SQLException {
        return new KnowledgeBase(
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("kb_id"),
            resultSet.getString("name"),
            resultSet.getString("description"),
            KnowledgeBaseStatus.valueOf(resultSet.getString("status")),
            readChunkConfig(resultSet.getString("chunk_config_json")),
            readRoles(resultSet.getString("allowed_roles_json")),
            resultSet.getString("embedding_model"),
            resultSet.getLong("revision"),
            JdbcValues.instant(resultSet, "created_at"),
            resultSet.getString("created_by"),
            JdbcValues.instant(resultSet, "updated_at"),
            resultSet.getString("updated_by"));
    }

    private KnowledgeDocument mapDocument(ResultSet resultSet, int rowNumber)
        throws SQLException {
        return new KnowledgeDocument(
            resultSet.getString("document_id"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("kb_id"),
            resultSet.getString("filename"),
            resultSet.getString("mime_type"),
            resultSet.getLong("size_bytes"),
            resultSet.getString("content_sha256"),
            resultSet.getBytes("raw_content_blob"),
            DocumentStatus.valueOf(resultSet.getString("status")),
            resultSet.getString("error_code"),
            resultSet.getString("lease_owner"),
            JdbcValues.instant(resultSet, "lease_expires_at"),
            resultSet.getInt("attempt_count"),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "updated_at"),
            JdbcValues.instant(resultSet, "indexed_at"));
    }

    private KnowledgeChunk mapChunk(ResultSet resultSet, int rowNumber) throws SQLException {
        return new KnowledgeChunk(
            resultSet.getString("chunk_id"),
            resultSet.getString("tenant_id"),
            resultSet.getString("workspace_id"),
            resultSet.getString("kb_id"),
            resultSet.getString("document_id"),
            resultSet.getString("parent_chunk_id"),
            resultSet.getInt("chunk_index"),
            resultSet.getString("heading_path"),
            resultSet.getString("locator"),
            resultSet.getString("content"),
            resultSet.getInt("token_estimate"),
            resultSet.getBoolean("enabled"),
            resultSet.getString("content_sha256"),
            JdbcValues.instant(resultSet, "created_at"),
            JdbcValues.instant(resultSet, "updated_at"));
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Knowledge metadata is not JSON-serializable");
        }
    }

    private List<String> readRoles(String value) {
        try {
            return json.readValue(value, ROLES_TYPE);
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Stored knowledge roles are not valid JSON");
        }
    }

    private KnowledgeChunkConfig readChunkConfig(String value) {
        try {
            return json.readValue(value, KnowledgeChunkConfig.class);
        } catch (RuntimeException failure) {
            throw new IllegalStateException("Stored chunk configuration is not valid JSON");
        }
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
