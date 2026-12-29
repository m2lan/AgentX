package com.agentx.platform.server.config;

import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.audit.ToolCallAuditForwardService;
import com.agentx.platform.core.operations.DeliveryStatusStore;
import com.agentx.platform.server.audit.AuditSiemDeliveryService;
import com.agentx.platform.server.audit.AuditSiemSettings;
import com.agentx.platform.server.audit.AuditSiemScheduleSettings;
import com.agentx.platform.server.audit.AuditSiemScheduler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "agentx.audit.siem", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(AuditSiemProperties.class)
public class AuditSiemConfiguration {

    @Bean
    AuditSiemDeliveryService auditSiemDeliveryService(
        ToolCallAuditService audit,
        AuditSiemProperties properties,
        ObjectMapper json,
        DeliveryStatusStore deliveryStatusStore,
        Clock clock
    ) {
        return new AuditSiemDeliveryService(
            audit, properties.toSettings(), json, deliveryStatusStore, clock);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnProperty(
        prefix = "agentx.audit.siem.schedule", name = "enabled", havingValue = "true")
    AuditSiemScheduler auditSiemScheduler(
        ToolCallAuditForwardService forward,
        AuditSiemDeliveryService delivery,
        AuditSiemCursorStore cursors,
        AuditSiemProperties properties,
        Clock clock
    ) {
        AuditSiemSettings settings = properties.toSettings();
        AuditSiemScheduleSettings schedule =
            properties.toScheduleSettings(settings.requestTimeout());
        return new AuditSiemScheduler(forward, delivery, cursors, schedule, settings, clock);
    }
}
