package com.agentx.platform.knowledge.chunk;

import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeText;
import com.agentx.platform.knowledge.parse.KnowledgeParseErrorCode;
import com.agentx.platform.knowledge.parse.KnowledgeParseException;
import com.agentx.platform.knowledge.parse.KnowledgeParseLimits;
import com.agentx.platform.knowledge.parse.ParsedDocument;
import com.agentx.platform.knowledge.parse.ParsedSection;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Heading-aware parent/child chunker. Each section is split into bounded parent
 * windows; every parent is then split into searchable children with optional
 * overlap. Children inherit heading_path and locator and point at their parent.
 */
public final class ParentChildChunker {

    public List<KnowledgeChunk> chunk(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        ParsedDocument document,
        KnowledgeChunkConfig config,
        KnowledgeParseLimits limits,
        Instant now
    ) {
        if (document == null || config == null || limits == null || now == null) {
            throw new IllegalArgumentException("chunk inputs are required");
        }
        if (document.sections().isEmpty()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        List<KnowledgeChunk> chunks = new ArrayList<>();
        for (ParsedSection section : document.sections()) {
            String sectionText = normalize(section.text());
            if (sectionText.isEmpty()) {
                continue;
            }
            for (String parentText : windows(sectionText, config.maxParentChars(), 0)) {
                if (chunks.size() >= limits.maxChunks()) {
                    throw new KnowledgeParseException(
                        KnowledgeParseErrorCode.TOO_MANY_CHUNKS);
                }
                String parentId = chunkId(documentId, chunks.size());
                chunks.add(chunk(
                    tenantId, workspaceId, kbId, documentId,
                    parentId, null, chunks.size(), section, parentText, now));
                for (String childText : windows(
                    parentText, config.maxChildChars(), config.overlapChars())) {
                    if (chunks.size() >= limits.maxChunks()) {
                        throw new KnowledgeParseException(
                            KnowledgeParseErrorCode.TOO_MANY_CHUNKS);
                    }
                    String childId = chunkId(documentId, chunks.size());
                    chunks.add(chunk(
                        tenantId, workspaceId, kbId, documentId,
                        childId, parentId, chunks.size(), section, childText, now));
                }
            }
        }
        if (chunks.isEmpty()) {
            throw new KnowledgeParseException(KnowledgeParseErrorCode.MALFORMED);
        }
        return chunks;
    }

    private KnowledgeChunk chunk(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        String parentChunkId,
        int index,
        ParsedSection section,
        String content,
        Instant now
    ) {
        return new KnowledgeChunk(
            chunkId,
            tenantId,
            workspaceId, kbId, documentId, parentChunkId, index,
            section.headingPath(), section.locator(), content,
            KnowledgeText.estimateTokens(content), true,
            KnowledgeText.sha256Hex(content), now, now);
    }

    private static String chunkId(String documentId, int index) {
        return "chk_" + KnowledgeText.sha256Hex(documentId + ":" + index)
            .substring(0, 40);
    }

    private static String normalize(String text) {
        return text == null ? "" : text
            .replace("\u0000", "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .strip();
    }

    /**
     * Splits text into non-overlapping windows of at most {@code maxChars}, and
     * optionally starts the next window {@code overlapChars} earlier. The method
     * prefers line and sentence boundaries near the end of each window.
     */
    static List<String> windows(String text, int maxChars, int overlapChars) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        if (text.length() <= maxChars) {
            return List.of(text);
        }
        List<String> windows = new ArrayList<>();
        int start = 0;
        int length = text.length();
        while (start < length) {
            int end = Math.min(length, start + maxChars);
            if (end < length) {
                int minimum = start + Math.max(1, (int) (maxChars * 0.6));
                for (int i = end - 1; i >= minimum; i--) {
                    if (isBoundary(text.charAt(i))) {
                        end = i + 1;
                        break;
                    }
                }
            }
            String window = text.substring(start, end).strip();
            if (!window.isEmpty()) {
                windows.add(window);
            }
            if (end >= length) {
                break;
            }
            int next = Math.max(start + 1, end - overlapChars);
            if (next > start && next < end
                && Character.isLowSurrogate(text.charAt(next))) {
                next++;
            }
            start = Math.min(next, end);
        }
        return windows;
    }

    private static boolean isBoundary(char c) {
        return c == '\n' || c == '。' || c == '！' || c == '？'
            || c == '.' || c == '!' || c == '?' || c == '；' || c == ';';
    }
}
