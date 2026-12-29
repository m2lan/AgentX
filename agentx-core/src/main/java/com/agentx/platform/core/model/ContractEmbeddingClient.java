package com.agentx.platform.core.model;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, dependency-free embedding implementation for offline tests,
 * local acceptance and the console search test bench. It hashes whole terms
 * and character bigrams into a fixed-width signed feature vector and
 * L2-normalizes it. Identical text always produces the same vector; texts that
 * share terms or Chinese character bigrams have a larger cosine similarity.
 *
 * <p>This is a contract fixture, not a semantic production embedding model.</p>
 */
public final class ContractEmbeddingClient implements EmbeddingClient {

    public static final String MODEL = "contract-embedding";
    public static final int DEFAULT_DIMENSIONS = 128;

    private static final Pattern TERM = Pattern.compile("[\\p{L}\\p{N}_]+");
    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    private final int dimensions;

    public ContractEmbeddingClient() {
        this(DEFAULT_DIMENSIONS);
    }

    public ContractEmbeddingClient(int dimensions) {
        if (dimensions < 8 || dimensions > 4096) {
            throw new IllegalArgumentException("dimensions must be between 8 and 4096");
        }
        this.dimensions = dimensions;
    }

    @Override
    public String model() {
        return MODEL;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts == null) {
            throw new IllegalArgumentException("texts are required");
        }
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (String text : texts) {
            vectors.add(vector(text == null ? "" : text));
        }
        return vectors;
    }

    public static double cosine(float[] left, float[] right) {
        if (left == null || right == null || left.length != right.length) {
            throw new IllegalArgumentException("vectors must have the same dimension");
        }
        double dot = 0;
        double leftNorm = 0;
        double rightNorm = 0;
        for (int i = 0; i < left.length; i++) {
            dot += left[i] * right[i];
            leftNorm += left[i] * left[i];
            rightNorm += right[i] * right[i];
        }
        if (leftNorm == 0 || rightNorm == 0) {
            return 0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }

    private float[] vector(String raw) {
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT);
        Map<String, Double> features = new HashMap<>();
        Matcher matcher = TERM.matcher(normalized);
        while (matcher.find()) {
            String term = matcher.group();
            if (term.length() < 2) {
                continue;
            }
            features.merge("w:" + term, 2.0, Double::sum);
            for (int i = 0; i + 1 < term.length(); i++) {
                features.merge("g:" + term.substring(i, i + 2), 1.0, Double::sum);
            }
        }
        float[] vector = new float[dimensions];
        for (Map.Entry<String, Double> feature : features.entrySet()) {
            long hash = fnv1a(feature.getKey());
            int index = (int) Math.floorMod(hash, dimensions);
            double sign = (hash >>> 63) == 0 ? 1.0 : -1.0;
            vector[index] += (float) (sign * feature.getValue());
        }
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        if (norm == 0) {
            return vector;
        }
        float inverse = (float) (1.0 / Math.sqrt(norm));
        for (int i = 0; i < vector.length; i++) {
            vector[i] *= inverse;
        }
        return vector;
    }

    private static long fnv1a(String value) {
        long hash = FNV_OFFSET;
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xffL;
            hash *= FNV_PRIME;
        }
        return hash;
    }
}
