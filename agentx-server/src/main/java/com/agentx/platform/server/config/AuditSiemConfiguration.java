package com.agentx.platform.server.config;

import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.server.audit.AuditSiemDeliveryService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "agentx.audit.siem", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(AuditSiemProperties.class)
public class AuditSiemConfiguration {

    @Bean
    AuditSiemDeliveryService auditSiemDeliveryService(
        ToolCallAuditService audit,
        AuditSiemProperties properties,
        ObjectMapper json
    ) {
        return new AuditSiemDeliveryService(audit, properties.toSettings(), json);
    }
}
