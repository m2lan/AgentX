package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.auth.SigningKey;
import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.policy.ConnectorAccessPolicyProvider;
import com.agentx.platform.core.policy.ConnectorAccessPolicyService;
import com.agentx.platform.core.policy.ConnectorAccessPolicyVersionStore;
import com.agentx.platform.core.policy.LayeredConnectorAccessPolicy;
import com.agentx.platform.core.pricing.ModelCostEstimator;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.approval.ApprovalCheckpointStore;
import com.agentx.platform.core.approval.ApprovalResumeService;
import com.agentx.platform.core.approval.ApprovalSuspensionService;
import com.agentx.platform.core.agent.AgentCatalog;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.approval.ApprovalAccessPolicy;
import com.agentx.platform.core.execution.WriteExecutionLedger;
import com.agentx.platform.core.execution.WriteExecutionService;
import com.agentx.platform.core.knowledge.KnowledgeService;
import com.agentx.platform.core.knowledge.KnowledgeStore;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.execution.WriteExecutionStore;
import com.agentx.platform.core.event.RunEventNotifier;
import com.agentx.platform.core.audit.AuditStore;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.audit.ToolCallAuditForwardService;
import com.agentx.platform.core.audit.ToolCallAuditForwardStore;
import com.agentx.platform.core.metrics.RuntimeMetricsStore;
import com.agentx.platform.core.model.ModelCatalog;
import com.agentx.platform.core.model.EmbeddingClient;
import com.agentx.platform.core.quota.QuotaStore;
import com.agentx.platform.core.quota.RunLimitPolicy;
import com.agentx.platform.core.quota.RunQuotaService;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.run.ConversationHistoryPolicy;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.session.SessionRepository;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.persistence.jdbc.JdbcRunStore;
import com.agentx.platform.persistence.jdbc.JdbcPgRunEventNotifier;
import com.agentx.platform.persistence.jdbc.JdbcPostgresSupport;
import com.agentx.platform.persistence.jdbc.JdbcRuntimeMetricsStore;
import com.agentx.platform.persistence.jdbc.JdbcAuditStore;
import com.agentx.platform.persistence.jdbc.JdbcConnectorAccessPolicyStore;
import com.agentx.platform.persistence.jdbc.JdbcAuditSiemCursorStore;
import com.agentx.platform.persistence.jdbc.JdbcQuotaStore;
import com.agentx.platform.persistence.jdbc.JdbcSchemaMigrator;
import com.agentx.platform.persistence.jdbc.JdbcSessionRepository;
import com.agentx.platform.persistence.jdbc.JdbcToolApprovalStore;
import com.agentx.platform.persistence.jdbc.JdbcWriteExecutionStore;
import com.agentx.platform.persistence.jdbc.JdbcKnowledgeStore;
import com.agentx.platform.persistence.jdbc.JdbcKnowledgeSearchIndex;
import com.agentx.platform.persistence.jdbc.PgVectorIndexConfig;
import com.agentx.platform.persistence.jdbc.PgVectorKnowledgeSearchIndex;
import com.agentx.platform.persistence.jdbc.PgVectorSchemaInitializer;
import com.agentx.platform.persistence.jdbc.JdbcApprovalCheckpointStore;
import com.agentx.platform.server.worker.WorkerSlots;
import com.agentx.platform.server.stream.PgRunEventListener;
import com.agentx.platform.server.stream.RunEventWakeup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;

@Configuration
@EnableConfigurationProperties({
    SecurityProperties.class,
    ConnectorAccessPolicyProperties.class,
    ModelCostProperties.class,
    QuotaLimitOverridesProperties.class,
    AgentModelsProperties.class,
    KnowledgeProperties.class
})
public class PlatformConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PlatformConfiguration.class);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ModelCatalog modelCatalog(AgentModelsProperties properties) {
        return new ConfiguredModelCatalog(properties);
    }

    @Bean
    JdbcSchemaMigrator schemaMigrator(
        DataSource dataSource,
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions,
        Clock clock
    ) {
        JdbcSchemaMigrator migrator = new JdbcSchemaMigrator(
            dataSource, jdbc, new TransactionTemplate(transactions), clock);
        migrator.migrate();
        return migrator;
    }

    @Bean
    EmbedTokenService embedTokenService(SecurityProperties security, Clock clock) {
        return new EmbedTokenService(
            new SigningKey(security.getSigningKeyId(), security.getSigningSecret()),
            security.getVerificationKeys().stream()
                .map(key -> new SigningKey(key.getId(), key.getSecret()))
                .toList(),
            clock);
    }

    @Bean
    RoleCatalog roleCatalog(SecurityProperties security) {
        return new RoleCatalog(security.getAllowedRoles());
    }

    @Bean
    @DependsOn("schemaMigrator")
    SessionRepository sessionRepository(JdbcTemplate jdbc, ObjectMapper json) {
        return new JdbcSessionRepository(jdbc, json);
    }

    @Bean
    SessionService sessionService(SessionRepository sessions, Clock clock) {
        return new SessionService(sessions, clock);
    }

    @Bean
    @DependsOn("schemaMigrator")
    RunStore runStore(
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions,
        ObjectMapper json,
        RunEventNotifier notifier
    ) {
        return new JdbcRunStore(jdbc, new TransactionTemplate(transactions), json, notifier);
    }

    /**
     * Optional PostgreSQL wake-up hint after a run-event transaction commits.
     * Disabled by default; non-PostgreSQL datasources (SQLite/H2) always stay
     * on polling and never execute PostgreSQL-specific notification SQL.
     */
    @Bean
    @DependsOn("schemaMigrator")
    RunEventNotifier runEventNotifier(
        DataSource dataSource,
        @Value("${agentx.events.pg-notify.enabled:false}") boolean enabled
    ) {
        if (!enabled) {
            return RunEventNotifier.NOOP;
        }
        if (!JdbcPostgresSupport.isPostgres(dataSource)) {
            log.info("agentx.events.pg-notify.enabled=true but the datasource is not PostgreSQL; "
                + "run-event NOTIFY stays disabled and SSE keeps polling");
            return RunEventNotifier.NOOP;
        }
        return new JdbcPgRunEventNotifier(dataSource);
    }

    @Bean
    RunEventWakeup runEventWakeup() {
        return new RunEventWakeup();
    }

    @Bean
    PgRunEventListener pgRunEventListener(
        DataSource dataSource,
        RunEventWakeup wakeup,
        @Value("${agentx.events.pg-notify.enabled:false}") boolean enabled
    ) {
        return new PgRunEventListener(dataSource, wakeup, enabled);
    }

    @Bean
    @DependsOn("schemaMigrator")
    JdbcAuditStore auditStore(JdbcTemplate jdbc, ObjectMapper json) {
        return new JdbcAuditStore(jdbc, json);
    }

    @Bean
    ToolCallAuditService toolCallAuditService(AuditStore audit) {
        return new ToolCallAuditService(audit);
    }

    @Bean
    ToolCallAuditForwardService toolCallAuditForwardService(ToolCallAuditForwardStore forward) {
        return new ToolCallAuditForwardService(forward);
    }

    @Bean
    @DependsOn("schemaMigrator")
    AuditSiemCursorStore auditSiemCursorStore(JdbcTemplate jdbc) {
        return new JdbcAuditSiemCursorStore(jdbc);
    }

    @Bean
    @DependsOn("schemaMigrator")
    ConnectorAccessPolicyVersionStore connectorAccessPolicyVersionStore(
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions,
        ObjectMapper json
    ) {
        return new JdbcConnectorAccessPolicyStore(
            jdbc, new TransactionTemplate(transactions), json);
    }

    @Bean
    ConnectorAccessPolicyProvider connectorAccessPolicyProvider(
        ConnectorAccessPolicyVersionStore store
    ) {
        return (tenantId, workspaceId) -> store
            .findPublishedDefinition(tenantId, workspaceId)
            .map(definition -> definition.toPolicy());
    }

    @Bean
    ConnectorAccessPolicy connectorAccessPolicy(
        ConnectorAccessPolicyProperties properties,
        ConnectorAccessPolicyProvider dynamicPolicies
    ) {
        return new LayeredConnectorAccessPolicy(properties.toPolicy(), dynamicPolicies);
    }

    @Bean
    ConnectorAccessPolicyService connectorAccessPolicyService(
        ConnectorAccessPolicyVersionStore store,
        ConnectorAccessPolicyProperties properties,
        RoleCatalog roleCatalog,
        Clock clock
    ) {
        return new ConnectorAccessPolicyService(store, properties.toPolicy(), roleCatalog, clock);
    }

    @Bean
    ModelCostEstimator modelCostEstimator(ModelCostProperties properties) {
        return properties.toEstimator();
    }

    @Bean
    RunLimitPolicy runLimitPolicy(
        @Value("${agentx.limits.run-starts.max:0}") long maxRunStarts,
        @Value("${agentx.limits.run-starts.window-seconds:60}") long runStartWindowSeconds,
        @Value("${agentx.limits.tokens.max:0}") long maxTokens,
        @Value("${agentx.limits.tokens.window-hours:24}") long tokenWindowHours,
        @Value("${agentx.limits.cost.max:0}") BigDecimal maxCost,
        @Value("${agentx.limits.cost.window-hours:24}") long costWindowHours
    ) {
        return new RunLimitPolicy(
            maxRunStarts,
            Duration.ofSeconds(runStartWindowSeconds),
            maxTokens,
            Duration.ofHours(tokenWindowHours),
            maxCost,
            Duration.ofHours(costWindowHours)
        );
    }

    @Bean
    @DependsOn("schemaMigrator")
    QuotaStore quotaStore(JdbcTemplate jdbc) {
        return new JdbcQuotaStore(jdbc);
    }

    @Bean
    RuntimeMetricsStore runtimeMetricsStore(JdbcTemplate jdbc) {
        return new JdbcRuntimeMetricsStore(jdbc);
    }

    @Bean
    RunQuotaService runQuotaService(
        QuotaStore quotaStore,
        RunLimitPolicy policy,
        Clock clock,
        ModelCostEstimator costEstimator,
        QuotaLimitOverridesProperties overridesProperties
    ) {
        return new RunQuotaService(
            quotaStore,
            policy,
            clock,
            costEstimator.currency(),
            overridesProperties.toOverrides()
        );
    }

    @Bean
    @DependsOn("schemaMigrator")
    ToolApprovalStore toolApprovalStore(
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions,
        ObjectMapper json,
        RunEventNotifier notifier
    ) {
        return new JdbcToolApprovalStore(
            jdbc, new TransactionTemplate(transactions), json, notifier);
    }

    @Bean
    @DependsOn("schemaMigrator")
    WriteExecutionStore writeExecutionStore(
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions
    ) {
        return new JdbcWriteExecutionStore(jdbc, new TransactionTemplate(transactions));
    }

    @Bean
    WriteExecutionLedger writeExecutionLedger(WriteExecutionStore store, Clock clock) {
        return new WriteExecutionLedger(store, clock);
    }

    @Bean
    WriteExecutionService writeExecutionService(
        WriteExecutionStore store,
        ApprovalAccessPolicy accessPolicy,
        Clock clock
    ) {
        return new WriteExecutionService(store, accessPolicy, clock);
    }

    @Bean
    @DependsOn("schemaMigrator")
    KnowledgeStore knowledgeStore(
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions,
        ObjectMapper json
    ) {
        return new JdbcKnowledgeStore(jdbc, new TransactionTemplate(transactions), json);
    }

    @Bean
    @DependsOn("schemaMigrator")
    KnowledgeSearchIndex knowledgeSearchIndex(
        DataSource dataSource,
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions,
        ObjectMapper json,
        KnowledgeProperties properties,
        ObjectProvider<EmbeddingClient> embeddingClients
    ) {
        TransactionTemplate template = new TransactionTemplate(transactions);
        KnowledgeProperties.Index index = properties.getIndex();
        if ("jdbc".equals(index.getMode())) {
            return new JdbcKnowledgeSearchIndex(jdbc, template, json);
        }
        PgVectorIndexConfig config = new PgVectorIndexConfig(
            index.getDimensions(),
            index.getHnswM(),
            index.getHnswEfConstruction(),
            index.getEfSearch(),
            index.isIterativeScan(),
            index.getMaxScanTuples(),
            index.isExactFallback());
        PgVectorSchemaInitializer initializer = new PgVectorSchemaInitializer(
            dataSource, jdbc, template, json, config);
        EmbeddingClient embeddingClient = embeddingClients.getIfAvailable();
        if (embeddingClient == null) {
            throw new IllegalStateException(
                "agentx.knowledge.index.mode=pgvector requires the knowledge embedding client");
        }
        boolean iterativeScan = initializer.initialize(embeddingClient.dimensions());
        return new PgVectorKnowledgeSearchIndex(
            jdbc, template, json, config, iterativeScan);
    }

    @Bean
    KnowledgeService knowledgeService(
        KnowledgeStore store,
        KnowledgeSearchIndex searchIndex,
        RoleCatalog roleCatalog,
        Clock clock
    ) {
        return new KnowledgeService(
            store, roleCatalog, clock, KnowledgeService.MAX_DOCUMENT_BYTES, searchIndex);
    }

    @Bean
    @DependsOn("schemaMigrator")
    ApprovalCheckpointStore approvalCheckpointStore(
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions
    ) {
        return new JdbcApprovalCheckpointStore(jdbc, new TransactionTemplate(transactions));
    }

    @Bean
    ApprovalSuspensionService approvalSuspensionService(
        ApprovalCheckpointStore checkpoints,
        Clock clock
    ) {
        return new ApprovalSuspensionService(checkpoints, clock);
    }

    @Bean
    ApprovalResumeService approvalResumeService(
        ApprovalCheckpointStore checkpoints,
        ToolApprovalStore approvals,
        WriteExecutionLedger ledger,
        RunStore runs,
        SessionService sessions,
        AgentCatalog agentCatalog,
        AgentRuntime runtime,
        Clock clock
    ) {
        return new ApprovalResumeService(
            checkpoints, approvals, ledger, runs, sessions, agentCatalog, runtime, clock);
    }

    @Bean
    ApprovalAccessPolicy approvalAccessPolicy(
        @Value("${agentx.approval.require-independent-approver:false}") boolean requireIndependentApprover
    ) {
        return new ApprovalAccessPolicy(requireIndependentApprover);
    }

    @Bean
    WorkerSlots workerSlots(
        @Value("${agentx.worker.concurrency:4}") int concurrency,
        @Value("${agentx.worker.max-active-runs:0}") int maxActiveRuns
    ) {
        int ceiling = maxActiveRuns == 0 ? concurrency * 2 : maxActiveRuns;
        return new WorkerSlots(concurrency, ceiling);
    }

    @Bean
    ToolApprovalService toolApprovalService(
        RunStore runs,
        ToolApprovalStore approvals,
        ApprovalAccessPolicy accessPolicy,
        WorkerSlots workerSlots,
        Clock clock,
        @Value("${agentx.approval.ttl-ms:120000}") long ttlMs,
        @Value("${agentx.approval.poll-interval-ms:100}") long pollIntervalMs,
        @Value("${agentx.approval.required-approvals:1}") int requiredApprovals
    ) {
        return new ToolApprovalService(
            runs,
            approvals,
            clock,
            Duration.ofMillis(ttlMs),
            Duration.ofMillis(pollIntervalMs),
            accessPolicy,
            workerSlots,
            requiredApprovals
        );
    }

    @Bean
    RunService runService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        @Value("${agentx.history.max-runs:10}") int maxHistoryRuns,
        @Value("${agentx.history.max-chars:32000}") int maxHistoryChars,
        @Value("${agentx.run.max-total-tokens:0}") long maxTotalTokens,
        @Value("${agentx.run.timeout-ms:300000}") long timeoutMs,
        @Value("${agentx.run.cancel-check-interval-ms:250}") long cancelCheckIntervalMs,
        RunQuotaService quotaService,
        ModelCostEstimator costEstimator,
        AgentCatalog agentCatalog
    ) {
        return new RunService(
            sessions,
            runs,
            runtime,
            clock,
            Duration.ofMillis(timeoutMs),
            new ConversationHistoryPolicy(maxHistoryRuns, maxHistoryChars),
            maxTotalTokens,
            Duration.ofMillis(cancelCheckIntervalMs),
            quotaService,
            costEstimator,
            agentCatalog
        );
    }
}
