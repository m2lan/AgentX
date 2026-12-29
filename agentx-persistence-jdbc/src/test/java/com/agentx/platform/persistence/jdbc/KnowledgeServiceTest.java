package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeBasePage;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeChunkPage;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeDocumentPage;
import com.agentx.platform.core.knowledge.KnowledgeService;
import com.agentx.platform.core.knowledge.KnowledgeText;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String TENANT = "tenant-a";
    private static final String WORKSPACE = "workspace-1";

    @Test
    void scopeIsolationAndKeysetPaginationNeverUseOffset() {
        Harness harness = harness(new RoleCatalog(List.of()));
        KnowledgeBase first = harness.create("orders", List.of());
        KnowledgeBase second = harness.create("policies", List.of());
        KnowledgeBase third = harness.create("handbook", List.of());

        assertThrows(PlatformException.class, () ->
            harness.service.requireBase("tenant-b", WORKSPACE, first.kbId()));
        assertThrows(PlatformException.class, () ->
            harness.service.requireBase(TENANT, "workspace-2", first.kbId()));
        KnowledgeBasePage firstPage =
            harness.service.listBases(TENANT, WORKSPACE, null, 2);
        assertEquals(2, firstPage.items().size());
        assertTrue(firstPage.nextCursor() != null);
        KnowledgeBasePage secondPage = harness.service.listBases(
            TENANT, WORKSPACE, firstPage.nextCursor(), 2);
        assertEquals(1, secondPage.items().size());
        assertEquals(null, secondPage.nextCursor());
        List<String> seen = new ArrayList<>();
        firstPage.items().forEach(item -> seen.add(item.kbId()));
        secondPage.items().forEach(item -> seen.add(item.kbId()));
        assertEquals(3, seen.stream().distinct().count());
        assertTrue(seen.containsAll(List.of(
            first.kbId(), second.kbId(), third.kbId())));
        assertEquals(3, harness.store.listBases(TENANT, WORKSPACE, null, 100).size());
    }

    @Test
    void roleCatalogValidationSortsAndRejectsUnknownRoles() {
        Harness harness = harness(new RoleCatalog(List.of("manager", "employee")));

        PlatformException invalid = assertThrows(PlatformException.class, () ->
            harness.create("orders", List.of("employee", "unknown-role")));
        assertEquals(PlatformException.Code.INVALID_REQUEST, invalid.code());

        KnowledgeBase created = harness.create(
            "policies", List.of("manager", "employee", "manager"));
        assertEquals(List.of("employee", "manager"), created.allowedRoles());
        KnowledgeBase loaded = harness.service.requireBase(
            TENANT, WORKSPACE, created.kbId());
        assertEquals(List.of("employee", "manager"), loaded.allowedRoles());
    }

    @Test
    void archivedBaseBlocksUploadAndBindingUntilRestored() {
        Harness harness = harness(new RoleCatalog(List.of()));
        KnowledgeBase base = harness.create("orders", List.of());
        KnowledgeDocument uploaded = harness.service.uploadDocument(
            TENANT, WORKSPACE, base.kbId(), "orders.md", "text/markdown",
            "order status".getBytes(StandardCharsets.UTF_8));
        assertEquals(DocumentStatus.PENDING, uploaded.status());

        KnowledgeBase archived = harness.service.archive(
            TENANT, WORKSPACE, base.kbId(), "admin");
        assertEquals("ARCHIVED", archived.status().name());
        assertTrue(archived.revision() > base.revision());

        PlatformException uploadConflict = assertThrows(PlatformException.class, () ->
            harness.service.uploadDocument(
                TENANT, WORKSPACE, base.kbId(), "new.md", "text/markdown",
                "new content".getBytes(StandardCharsets.UTF_8)));
        assertEquals(PlatformException.Code.CONFLICT, uploadConflict.code());
        PlatformException bindInvalid = assertThrows(PlatformException.class, () ->
            harness.service.requireBindable(TENANT, WORKSPACE, List.of(base.kbId())));
        assertEquals(PlatformException.Code.INVALID_REQUEST, bindInvalid.code());

        KnowledgeBase restored = harness.service.restore(
            TENANT, WORKSPACE, base.kbId(), "admin");
        assertEquals("ACTIVE", restored.status().name());
        assertEquals(List.of(base.kbId()), harness.service.requireBindable(
            TENANT, WORKSPACE, List.of(base.kbId(), base.kbId())));
        harness.service.uploadDocument(
            TENANT, WORKSPACE, base.kbId(), "new.md", "text/markdown",
            "new content".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void duplicateContentShaIsRejectedAndDocumentListIsKeysetPaginated() {
        Harness harness = harness(new RoleCatalog(List.of()));
        KnowledgeBase base = harness.create("orders", List.of());
        byte[] shaContent = "same document body".getBytes(StandardCharsets.UTF_8);
        KnowledgeDocument first = harness.service.uploadDocument(
            TENANT, WORKSPACE, base.kbId(), "../docs/orders.md", "text/markdown",
            shaContent);
        assertEquals("orders.md", first.filename());
        assertEquals(KnowledgeText.sha256Hex(shaContent), first.contentSha256());

        PlatformException duplicate = assertThrows(PlatformException.class, () ->
            harness.service.uploadDocument(
                TENANT, WORKSPACE, base.kbId(), "copy.md", "text/markdown",
                shaContent));
        assertEquals(PlatformException.Code.CONFLICT, duplicate.code());
        KnowledgeDocument second = harness.service.uploadDocument(
            TENANT, WORKSPACE, base.kbId(), "policies.md", "text/markdown",
            "different body".getBytes(StandardCharsets.UTF_8));

        KnowledgeDocumentPage pageOne = harness.service.listDocuments(
            TENANT, WORKSPACE, base.kbId(), null, 1);
        assertEquals(1, pageOne.items().size());
        KnowledgeDocumentPage pageTwo = harness.service.listDocuments(
            TENANT, WORKSPACE, base.kbId(), pageOne.nextCursor(), 1);
        assertEquals(1, pageTwo.items().size());
        assertEquals(null, pageTwo.nextCursor());
        assertTrue(List.of(first.documentId(), second.documentId()).containsAll(
            List.of(pageOne.items().get(0).documentId(),
                pageTwo.items().get(0).documentId())));
    }

    @Test
    void chunkPaginationToggleAndContentEditAreScoped() {
        Harness harness = harness(new RoleCatalog(List.of()));
        KnowledgeBase base = harness.create("orders", List.of());
        KnowledgeDocument document = harness.service.uploadDocument(
            TENANT, WORKSPACE, base.kbId(), "orders.md", "text/markdown",
            "orders".getBytes(StandardCharsets.UTF_8));
        List<KnowledgeChunk> chunks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String content = "chunk " + i;
            chunks.add(new KnowledgeChunk(
                "chk_" + i, TENANT, WORKSPACE, base.kbId(), document.documentId(),
                null, i, "Orders > Details", "line:" + (i + 1), content,
                KnowledgeText.estimateTokens(content), true,
                KnowledgeText.sha256Hex(content), NOW, NOW));
        }
        harness.store.replaceChunks(document.documentId(), chunks);

        KnowledgeChunkPage first = harness.service.listChunks(
            TENANT, WORKSPACE, base.kbId(), document.documentId(), null, null, 2);
        assertEquals(2, first.items().size());
        KnowledgeChunkPage second = harness.service.listChunks(
            TENANT, WORKSPACE, base.kbId(), document.documentId(), null,
            first.nextCursor(), 2);
        assertEquals(1, second.items().size());
        assertEquals(null, second.nextCursor());

        KnowledgeChunk disabled = harness.service.setChunkEnabled(
            TENANT, WORKSPACE, base.kbId(), document.documentId(), "chk_1", false);
        assertEquals(false, disabled.enabled());
        assertEquals(2, harness.service.listChunks(
            TENANT, WORKSPACE, base.kbId(), document.documentId(),
            true, null, 100).items().size());

        KnowledgeChunk edited = harness.service.updateChunkContent(
            TENANT, WORKSPACE, base.kbId(), document.documentId(), "chk_1",
            "edited content");
        assertEquals("edited content", edited.content());
        assertEquals(KnowledgeText.sha256Hex("edited content"), edited.contentSha256());
        assertThrows(PlatformException.class, () -> harness.service.setChunkEnabled(
            "tenant-b", WORKSPACE, base.kbId(), document.documentId(), "chk_1", true));
        assertThrows(PlatformException.class, () -> harness.service.requireBindable(
            TENANT, WORKSPACE, List.of("missing-kb")));
    }

    @Test
    void updateBaseHonorsExpectedRevisionAndSearchRolesAreValidated() {
        Harness harness = harness(new RoleCatalog(List.of("manager", "employee")));
        KnowledgeBase created = harness.create("orders", List.of("employee"));

        KnowledgeBase updated = harness.service.updateBase(
            TENANT, WORKSPACE, created.kbId(), "orders v2", "updated",
            KnowledgeChunkConfig.defaults(), List.of("manager"),
            "contract-embedding", "admin", created.revision());
        assertEquals(2L, updated.revision());
        assertEquals("orders v2", updated.name());

        PlatformException stale = assertThrows(PlatformException.class, () ->
            harness.service.updateBase(
                TENANT, WORKSPACE, created.kbId(), "stale write", "stale",
                KnowledgeChunkConfig.defaults(), List.of("employee"),
                "contract-embedding", "admin", 1L));
        assertEquals(PlatformException.Code.CONFLICT, stale.code());

        assertEquals(List.of("employee", "manager"),
            harness.service.validateSearchRoles(List.of("manager", "employee", "manager")));
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class, () ->
                harness.service.validateSearchRoles(List.of("   "))).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class, () ->
                harness.service.validateSearchRoles(List.of("bad role!"))).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class, () ->
                harness.service.validateSearchRoles(List.of("unknown"))).code());
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < KnowledgeService.MAX_ROLES + 1; i++) {
            tooMany.add("role_" + i);
        }
        Harness openHarness = harness(new RoleCatalog(List.of()));
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class, () ->
                openHarness.service.validateSearchRoles(tooMany)).code());
    }

    private Harness harness(RoleCatalog roles) {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:knowledge_service_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcKnowledgeStore store = new JdbcKnowledgeStore(
            jdbc, transactions, JsonMapper.builder().build());
        return new Harness(store, new KnowledgeService(store, roles, CLOCK));
    }

    private record Harness(JdbcKnowledgeStore store, KnowledgeService service) {
        KnowledgeBase create(String name, List<String> roles) {
            return service.createBase(
                TENANT, WORKSPACE, name, "description",
                KnowledgeChunkConfig.defaults(), roles, "contract-embedding", "admin");
        }
    }
}
