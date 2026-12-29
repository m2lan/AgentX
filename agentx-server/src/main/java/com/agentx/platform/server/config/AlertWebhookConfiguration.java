package com.agentx.platform.server.config;

import com.agentx.platform.core.operations.DeliveryStatusStore;
import com.agentx.platform.server.observability.AlertWebhookDeliveryService;
import com.agentx.platform.server.observability.AlertWebhookScheduler;
import com.agentx.platform.server.observability.RuntimeAlertEvaluator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AlertWebhookProperties.class)
public class AlertWebhookConfiguration {

    @Bean
    @ConditionalOnProperty(
        prefix = "agentx.alerts.webhook", name = "enabled", havingValue = "true")
    AlertWebhookDeliveryService alertWebhookDeliveryService(
        RuntimeAlertEvaluator evaluator,
        AlertWebhookProperties properties,
        ObjectMapper json,
        Clock clock,
        DeliveryStatusStore deliveryStatusStore
    ) {
        return new AlertWebhookDeliveryService(
            evaluator, properties.toSettings(), json, clock, deliveryStatusStore);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnProperty(
        prefix = "agentx.alerts.webhook.schedule", name = "enabled", havingValue = "true")
    AlertWebhookScheduler alertWebhookScheduler(
        AlertWebhookDeliveryService delivery,
        AlertWebhookProperties properties
    ) {
        return new AlertWebhookScheduler(delivery, properties.scheduleInterval());
    }
}
