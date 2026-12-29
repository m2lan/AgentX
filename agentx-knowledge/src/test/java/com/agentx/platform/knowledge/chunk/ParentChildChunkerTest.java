package com.agentx.platform.knowledge.chunk;

import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.knowledge.parse.KnowledgeParseErrorCode;
import com.agentx.platform.knowledge.parse.KnowledgeParseException;
import com.agentx.platform.knowledge.parse.KnowledgeParseLimits;
import com.agentx.platform.knowledge.parse.ParsedDocument;
import com.agentx.platform.knowledge.parse.ParsedSection;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParentChildChunkerTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private final ParentChildChunker chunker = new ParentChildChunker();

    @Test
    void childChunksInheritHeadingAndLocatorAndPointToParent() {
        String text = "abcdefghij".repeat(40);
        ParsedDocument parsed = new ParsedDocument("manual", List.of(
            new ParsedSection("订单手册 > 查询状态", "page:3", text)));

        List<KnowledgeChunk> chunks = chunker.chunk(
            "tenant-a", "workspace-1", "kb_1", "doc_1", parsed,
            new KnowledgeChunkConfig(200, 80, 20),
            KnowledgeParseLimits.defaults(), NOW);

        assertEquals(2, chunks.stream().filter(chunk -> chunk.parentChunkId() == null).count());
        assertTrue(chunks.size() > 2);
        KnowledgeChunk parent = chunks.get(0);
        KnowledgeChunk firstChild = chunks.get(1);
        KnowledgeChunk secondChild = chunks.get(2);
        assertEquals("tenant-a", chunks.get(0).tenantId());
        assertEquals("workspace-1", chunks.get(0).workspaceId());
        assertEquals("kb_1", chunks.get(0).kbId());
        assertEquals("doc_1", chunks.get(0).documentId());
        assertEquals(parent.chunkId(), firstChild.parentChunkId());
        assertEquals(parent.chunkId(), secondChild.parentChunkId());
        assertEquals("订单手册 > 查询状态", firstChild.headingPath());
        assertEquals("page:3", firstChild.locator());
        assertEquals(80, firstChild.content().length());
        assertEquals(80, secondChild.content().length());
        assertTrue(secondChild.content().startsWith(firstChild.content().substring(60)));
        assertTrue(chunks.stream().allMatch(chunk -> chunk.enabled()));
        assertTrue(chunks.stream().allMatch(chunk -> chunk.content().length() <= 200));
    }

    @Test
    void maxChunkBudgetFailsClosed() {
        ParsedDocument parsed = new ParsedDocument("manual", List.of(
            new ParsedSection("", "line:1-2", "abcdefghij".repeat(100))));
        KnowledgeParseLimits limits = new KnowledgeParseLimits(
            10_000, 10, 1000, 2, 100, 10_000, 10_000);

        KnowledgeParseException failure = assertThrows(KnowledgeParseException.class,
            () -> chunker.chunk(
                "tenant-a", "workspace-1", "kb_1", "doc_1", parsed,
                new KnowledgeChunkConfig(200, 80, 20), limits, NOW));

        assertEquals(KnowledgeParseErrorCode.TOO_MANY_CHUNKS, failure.code());
        assertEquals("TOO_MANY_CHUNKS", failure.getMessage());
    }

    @Test
    void eachChildInheritsScopeAndParentLocatorAndShortTextStaysWhole() {
        ParsedDocument parsed = new ParsedDocument("manual", List.of(
            new ParsedSection("FAQ > Billing", "line:10-12", "How to pay?")));

        List<KnowledgeChunk> chunks = chunker.chunk(
            "tenant-a", "workspace-1", "kb_1", "doc_1", parsed,
            KnowledgeChunkConfig.defaults(), KnowledgeParseLimits.defaults(), NOW);

        assertEquals(2, chunks.size());
        KnowledgeChunk parent = chunks.get(0);
        KnowledgeChunk child = chunks.get(1);
        assertNull(parent.parentChunkId());
        assertNotNull(child.parentChunkId());
        assertEquals(parent.chunkId(), child.parentChunkId());
        assertEquals("How to pay?", child.content());
        assertEquals("line:10-12", child.locator());
        assertEquals("FAQ > Billing", child.headingPath());
        assertEquals("tenant-a", child.tenantId());
    }
}
