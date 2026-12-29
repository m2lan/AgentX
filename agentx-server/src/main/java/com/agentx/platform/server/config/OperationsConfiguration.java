package com.agentx.platform.server.config;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.metrics.ModelCostSummaryStore;
import com.agentx.platform.core.operations.DeliveryStatusStore;
import com.agentx.platform.core.operations.OperationsOverviewStore;
import com.agentx.platform.persistence.jdbc.JdbcDeliveryStatusStore;
import com.agentx.platform.persistence.jdbc.JdbcOperationsOverviewStore;
import com.agentx.platform.server.observability.RuntimeAlertEvaluator;
import com.agentx.platform.server.operations.OperationsOverviewService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class OperationsConfiguration {

    @Bean
    @DependsOn("schemaMigrator")
    DeliveryStatusStore deliveryStatusStore(JdbcTemplate jdbc) {
        return new JdbcDeliveryStatusStore(jdbc);
    }

    @Bean
    @DependsOn("schemaMigrator")
    OperationsOverviewStore operationsOverviewStore(JdbcTemplate jdbc) {
        return new JdbcOperationsOverviewStore(jdbc);
    }

    @Bean
    OperationsOverviewService operationsOverviewService(
        OperationsOverviewStore counters,
        DeliveryStatusStore deliveries,
        AuditSiemCursorStore siemCursors,
        RuntimeAlertEvaluator alerts,
        ModelCostSummaryStore costs,
        JdbcTemplate jdbc,
        @Value("${agentx.worker.concurrency:4}") int workerConcurrency,
        Clock clock
    ) {
        return new OperationsOverviewService(
            counters, deliveries, siemCursors, alerts, costs, jdbc,
            workerConcurrency, clock);
    }
}
