package com.agentx.platform.server.web;

import com.agentx.platform.protocol.HttpConnectorCatalogView;
import com.agentx.platform.server.config.HttpConnectorProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * Admin-only read-only HTTP connector configured tool names.
 */
@RestController
@RequestMapping("/v1/admin/connectors/http")
public class HttpConnectorCatalogController {

    private final AdminKeyVerifier adminKeys;
    private final Environment environment;
    private final ObjectProvider<HttpConnectorProperties> properties;

    public HttpConnectorCatalogController(
        AdminKeyVerifier adminKeys,
        Environment environment,
        ObjectProvider<HttpConnectorProperties> properties
    ) {
        this.adminKeys = adminKeys;
        this.environment = environment;
        this.properties = properties;
    }

    @GetMapping("/catalog")
    public HttpConnectorCatalogView catalog(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean enabled = environment.getProperty(
            "agentx.connectors.http.enabled", Boolean.class, false);
        HttpConnectorProperties config = properties.getIfAvailable();
        if (!enabled || config == null) {
            return new HttpConnectorCatalogView(
                false, List.of(), List.of(), List.of(), List.of());
        }
        return new HttpConnectorCatalogView(
            true,
            config.getTools().stream()
                .filter(Objects::nonNull)
                .map(HttpConnectorProperties.Tool::getName)
                .toList(),
            config.getWriteTools().stream()
                .filter(Objects::nonNull)
                .map(HttpConnectorProperties.WriteTool::getName)
                .toList(),
            openApi(config.getOpenapi()),
            openApi(config.getOpenapiWrite())
        );
    }

    private static List<HttpConnectorCatalogView.OpenApiSource> openApi(
        List<? extends HttpConnectorProperties.OpenApi> sources
    ) {
        return sources.stream()
            .filter(Objects::nonNull)
            .map(source -> new HttpConnectorCatalogView.OpenApiSource(
                source.getName(), List.copyOf(source.getAllowedOperationIds())))
            .toList();
    }
}
