package com.agentx.platform.server.config;

import com.agentx.platform.server.web.AuditController;
import com.agentx.platform.server.web.ApprovalController;
import com.agentx.platform.server.web.SessionController;
import com.agentx.platform.server.web.RunController;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Adds CORS only for explicitly allowlisted embed origins. The administrator
 * key header is intentionally not an allowed request header: browser clients
 * must use short-lived embed tokens, never the long-lived admin credential.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CorsProperties.class)
public class WebCorsConfiguration {

    @Bean
    WebMvcConfigurer agentxCorsConfigurer(CorsProperties properties) {
        List<String> origins = properties.normalizedAllowedOrigins();
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                if (origins.isEmpty()) {
                    return;
                }
                registry.addMapping("/v1/**")
                    .allowedOrigins(origins.toArray(String[]::new))
                    .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                    .allowedHeaders(
                        "Authorization", "Content-Type", "Idempotency-Key", "Accept", "Last-Event-ID")
                    .exposedHeaders(
                        AuditController.NEXT_CURSOR_HEADER,
                        ApprovalController.NEXT_CURSOR_HEADER,
                        ApprovalController.NEXT_VOTE_CURSOR_HEADER,
                        SessionController.NEXT_CURSOR_HEADER,
                        RunController.NEXT_CURSOR_HEADER,
                        RunController.NEXT_EVENT_AFTER_HEADER)
                    .allowCredentials(false)
                    .maxAge(600);
            }
        };
    }
}
