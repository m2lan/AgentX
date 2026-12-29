package com.agentx.platform.core.model;

import java.util.List;

/**
 * Optional second-stage relevance scorer. Implementations return one bounded
 * score in {@code [0, 1]} per candidate, in the same order as the input.
 */
public interface Reranker {

    String model();

    List<Double> rerank(String query, List<String> candidates);
}
