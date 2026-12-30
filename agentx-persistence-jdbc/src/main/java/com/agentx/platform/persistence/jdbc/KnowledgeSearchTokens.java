package com.agentx.platform.persistence.jdbc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Builds the space-joined lexical token text persisted in
 * {@code agentx_knowledge_chunk_index.search_tokens}.
 *
 * <p>The hybrid indexer stores {@code term_counts_json}, which is a multiset
 * of the terms produced by {@code KnowledgeTokenizer}. The lexical text is
 * derived deterministically from that multiset (terms sorted, each repeated
 * its count) instead of persisting raw chunk content. The tokenizer never
 * emits whitespace inside a term, so the mapping is reversible for
 * full-text search and cross-dialect storage.</p>
 */
final class KnowledgeSearchTokens {

    private static final int MAX_TOKENS = 1_000_000;

    private KnowledgeSearchTokens() {
    }

    static String fromTermCounts(Map<String, Integer> termCounts) {
        if (termCounts == null || termCounts.isEmpty()) {
            return "";
        }
        List<String> terms = new ArrayList<>(termCounts.keySet());
        Collections.sort(terms);
        StringBuilder tokens = new StringBuilder();
        int total = 0;
        for (String term : terms) {
            if (term == null || term.isEmpty()
                || term.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalStateException(
                    "Knowledge index terms must be non-empty whitespace-free tokens");
            }
            Integer count = termCounts.get(term);
            if (count == null || count <= 0) {
                continue;
            }
            total += count;
            if (total > MAX_TOKENS) {
                throw new IllegalStateException("Knowledge index contains too many tokens");
            }
            for (int i = 0; i < count; i++) {
                if (tokens.length() > 0) {
                    tokens.append(' ');
                }
                tokens.append(term);
            }
        }
        return tokens.toString();
    }
}
