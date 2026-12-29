package com.agentx.platform.server.config;

import com.agentx.platform.core.knowledge.KnowledgeStore;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.model.EmbeddingClient;
import com.agentx.platform.core.model.Reranker;
import com.agentx.platform.knowledge.chunk.ParentChildChunker;
import com.agentx.platform.knowledge.parse.DefaultDocumentParser;
import com.agentx.platform.knowledge.parse.DocumentParser;
import com.agentx.platform.knowledge.parse.KnowledgeParseLimits;
import com.agentx.platform.knowledge.search.KnowledgeHybridSearcher;
import com.agentx.platform.knowledge.search.KnowledgeIndexer;
import com.agentx.platform.knowledge.search.KnowledgeSearchToolProvider;
import com.agentx.platform.knowledge.search.KnowledgeTokenizer;
import com.agentx.platform.server.worker.KnowledgeIngestionWorker;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Wiring for the pure-Java parser, parent/child chunker and lease worker.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "agentx.knowledge", name = "enabled", havingValue = "true")
public class KnowledgeIngestionConfiguration {

    @Bean
    DocumentParser knowledgeDocumentParser() {
        return new DefaultDocumentParser();
    }

    @Bean
    ParentChildChunker knowledgeParentChildChunker() {
        return new ParentChildChunker();
    }

    @Bean
    KnowledgeTokenizer knowledgeTokenizer() {
        return new KnowledgeTokenizer();
    }

    @Bean
    KnowledgeIndexer knowledgeIndexer(
        KnowledgeSearchIndex index,
        EmbeddingClient embeddingClient,
        KnowledgeTokenizer tokenizer
    ) {
        return new KnowledgeIndexer(index, embeddingClient, tokenizer);
    }

    @Bean
    KnowledgeHybridSearcher knowledgeHybridSearcher(
        KnowledgeSearchIndex index,
        EmbeddingClient embeddingClient,
        KnowledgeTokenizer tokenizer,
        ObjectProvider<Reranker> reranker
    ) {
        return new KnowledgeHybridSearcher(
            index, embeddingClient, tokenizer, reranker.getIfAvailable());
    }

    @Bean
    KnowledgeSearchToolProvider knowledgeSearchToolProvider(
        KnowledgeHybridSearcher searcher
    ) {
        return new KnowledgeSearchToolProvider(searcher);
    }

    @Bean
    KnowledgeParseLimits knowledgeParseLimits(KnowledgeProperties properties) {
        KnowledgeProperties.Ingestion ingestion = properties.getIngestion();
        try {
            return new KnowledgeParseLimits(
                ingestion.getMaxFileBytes(),
                ingestion.getMaxPages(),
                ingestion.getMaxLines(),
                ingestion.getMaxChunks(),
                ingestion.getMaxZipRatioPercent(),
                ingestion.getMaxZipUncompressedBytes(),
                ingestion.getMaxTextChars());
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException(
                "agentx.knowledge.ingestion limits must all be positive", invalid);
        }
    }

    @Bean
    @ConditionalOnProperty(
        prefix = "agentx.knowledge.ingestion",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
    )
    KnowledgeIngestionWorker knowledgeIngestionWorker(
        KnowledgeStore store,
        DocumentParser parser,
        ParentChildChunker chunker,
        KnowledgeIndexer indexer,
        KnowledgeParseLimits limits,
        Clock clock,
        @Value("${agentx.knowledge.ingestion.poll-interval-ms:500}") long pollIntervalMs,
        @Value("${agentx.knowledge.ingestion.lease-ttl-ms:60000}") long leaseTtlMs,
        @Value("${agentx.knowledge.ingestion.batch-size:4}") int batchSize
    ) {
        return new KnowledgeIngestionWorker(
            store, parser, chunker, indexer, limits, clock,
            pollIntervalMs, leaseTtlMs, batchSize);
    }
}
