package com.agentx.platform.core.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContractEmbeddingClientTest {

    @Test
    void identicalTextProducesStableNormalizedVectors() {
        ContractEmbeddingClient client = new ContractEmbeddingClient(64);

        float[] first = client.embed("订单状态查询 Order status");
        float[] second = client.embed("订单状态查询 Order status");

        assertEquals(64, first.length);
        assertEquals(64, client.dimensions());
        assertEquals(ContractEmbeddingClient.MODEL, client.model());
        assertArrayEquals(first, second);
        double norm = 0;
        for (float value : first) {
            norm += value * value;
        }
        assertEquals(1.0, Math.sqrt(norm), 0.0001);
        assertEquals(1.0, ContractEmbeddingClient.cosine(first, second), 0.0001);
    }

    @Test
    void similarTermsHaveDistinguishableCosineSimilarity() {
        ContractEmbeddingClient client = new ContractEmbeddingClient();
        float[] query = client.embed("订单状态查询");
        float[] related = client.embed("如何查询订单状态");
        float[] unrelated = client.embed("今天天气预报");

        double relatedScore = ContractEmbeddingClient.cosine(query, related);
        double unrelatedScore = ContractEmbeddingClient.cosine(query, unrelated);

        assertTrue(relatedScore > 0.25, "related cosine=" + relatedScore);
        assertTrue(relatedScore > unrelatedScore + 0.2,
            "related=" + relatedScore + " unrelated=" + unrelatedScore);
    }

    @Test
    void preservesInputOrderAndRejectsInvalidConfiguration() {
        ContractEmbeddingClient client = new ContractEmbeddingClient(12);

        List<float[]> vectors = client.embed(List.of("alpha", "beta", "alpha"));

        assertEquals(3, vectors.size());
        assertArrayEquals(vectors.get(0), vectors.get(2));
        assertThrows(IllegalArgumentException.class, () -> new ContractEmbeddingClient(4));
        assertThrows(IllegalArgumentException.class, () -> new ContractEmbeddingClient(5000));
    }
}
