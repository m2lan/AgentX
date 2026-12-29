package com.agentx.platform.knowledge.search;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lightweight Chinese/English mixed tokenizer. CJK runs are emitted as
 * character bigrams (a single-character run as one unigram); Latin and other
 * non-CJK words are NFKC-normalized to lowercase terms. No external
 * segmentation dictionary is required.
 */
public final class KnowledgeTokenizer {

    private static final int MAX_TERMS = 8_192;

    public List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        StringBuilder cjk = new StringBuilder();
        StringBuilder word = new StringBuilder();
        for (int offset = 0; offset < normalized.length(); ) {
            int codePoint = normalized.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (isCjk(codePoint)) {
                appendWord(tokens, word);
                cjk.appendCodePoint(codePoint);
            } else if (isWordPart(codePoint)) {
                appendCjk(tokens, cjk);
                word.appendCodePoint(codePoint);
            } else {
                appendWord(tokens, word);
                appendCjk(tokens, cjk);
            }
            if (tokens.size() > MAX_TERMS) {
                throw new IllegalArgumentException("Text contains too many search terms");
            }
        }
        appendWord(tokens, word);
        appendCjk(tokens, cjk);
        return List.copyOf(tokens);
    }

    public Map<String, Integer> termCounts(String text) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String token : tokens(text)) {
            counts.merge(token, 1, Integer::sum);
        }
        return Map.copyOf(counts);
    }

    public int tokenCount(String text) {
        return tokens(text).size();
    }

    private static void appendWord(List<String> tokens, StringBuilder word) {
        if (word.length() > 0) {
            tokens.add(word.toString());
            word.setLength(0);
        }
    }

    private static void appendCjk(List<String> tokens, StringBuilder run) {
        if (run.length() == 0) {
            return;
        }
        int[] codePoints = run.codePoints().toArray();
        if (codePoints.length == 1) {
            tokens.add(new String(Character.toChars(codePoints[0])));
        } else {
            for (int i = 0; i + 1 < codePoints.length; i++) {
                tokens.add(new String(Character.toChars(codePoints[i]))
                    + new String(Character.toChars(codePoints[i + 1])));
            }
        }
        run.setLength(0);
    }

    private static boolean isCjk(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN
            || script == Character.UnicodeScript.HIRAGANA
            || script == Character.UnicodeScript.KATAKANA
            || script == Character.UnicodeScript.HANGUL;
    }

    private static boolean isWordPart(int codePoint) {
        return Character.isLetterOrDigit(codePoint) || codePoint == '_';
    }
}
