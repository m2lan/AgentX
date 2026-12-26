package com.agentx.platform.server.config;

import com.agentx.platform.core.metrics.ModelCostSummaryStore;
import com.agentx.platform.persistence.jdbc.JdbcModelCostSummaryStore;
import com.agentx.platform.server.observability.ModelCostReportingService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class ModelCostReportingConfiguration {

    @Bean
    ModelCostSummaryStore modelCostSummaryStore(JdbcTemplate jdbc, ObjectMapper json) {
        return new JdbcModelCostSummaryStore(jdbc, json);
    }

    @Bean
    ModelCostReportingService modelCostReportingService(ModelCostSummaryStore store) {
        return new ModelCostReportingService(store);
    }
}
