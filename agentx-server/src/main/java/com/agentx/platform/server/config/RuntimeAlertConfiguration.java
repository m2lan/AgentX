package com.agentx.platform.server.config;

import com.agentx.platform.core.metrics.RuntimeMetricsStore;
import com.agentx.platform.server.observability.RuntimeAlertEvaluator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AlertThresholdsProperties.class)
public class RuntimeAlertConfiguration {

    @Bean
    RuntimeAlertEvaluator runtimeAlertEvaluator(
        RuntimeMetricsStore metrics,
        AlertThresholdsProperties properties
    ) {
        return new RuntimeAlertEvaluator(metrics, properties);
    }
}
