package com.agentx.platform.server.config;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpConnectorConfigurationTest {

    @Test
    void bindsExplicitHttpToolConfigurationAndFiltersByScope() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.tools[0].name", "lookup_customer");
        source.put("agentx.connectors.http.tools[0].description", "Read-only lookup");
        source.put("agentx.connectors.http.tools[0].base-url", "http://127.0.0.1:1");
        source.put("agentx.connectors.http.tools[0].path", "/customers/{customerId}");
        source.put("agentx.connectors.http.tools[0].input-schema.type", "object");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.customerId.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.status.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.updatedSince.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.required[0]", "customerId");
        source.put("agentx.connectors.http.tools[0].query.status", "status");
        source.put("agentx.connectors.http.tools[0].query.updatedSince", "updatedSince");
        source.put("agentx.connectors.http.tools[0].headers.Authorization", "Bearer synthetic-not-real");
        source.put("agentx.connectors.http.tools[0].headers.X-Custom-Header", "trace-value");
        source.put("agentx.connectors.http.tools[0].allowed-tenants[0]", "tenant-a");
        source.put("agentx.connectors.http.tools[0].allowed-agents[0]", "agent-1");
        source.put("agentx.connectors.http.tools[0].max-response-bytes", "1024");

        HttpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();
        ReadOnlyToolProvider provider =
            configuration.buildReadOnlyToolProvider(properties, null);

        assertEquals(1, provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-1")).size());
        assertTrue(provider.toolsFor(request("tenant-b", "workspace-1", "alice", "agent-1")).isEmpty());
        assertTrue(provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-2")).isEmpty());
        assertFalse(properties.getTools().get(0).getHeaders().isEmpty());
        assertEquals("lookup_customer", provider.toolsFor(
            request("tenant-a", "workspace-1", "alice", "agent-1")).get(0).descriptor().name());
        assertTrue(properties.getTools().get(0).getQuery().containsKey("updatedSince"));
        assertTrue(properties.getTools().get(0).getHeaders().containsKey("X-Custom-Header"));
    }

    @Test
    void bindsWriteToolsSeparatelyAndScopesThemByTenant() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.write-tools[0].name", "create_refund");
        source.put("agentx.connectors.http.write-tools[0].description", "Create a refund");
        source.put("agentx.connectors.http.write-tools[0].method", "POST");
        source.put("agentx.connectors.http.write-tools[0].base-url", "http://127.0.0.1:1");
        source.put("agentx.connectors.http.write-tools[0].path", "/refunds/{orderId}");
        source.put("agentx.connectors.http.write-tools[0].input-schema.type", "object");
        source.put("agentx.connectors.http.write-tools[0].input-schema.properties.orderId.type", "string");
        source.put("agentx.connectors.http.write-tools[0].input-schema.properties.amount.type", "integer");
        source.put("agentx.connectors.http.write-tools[0].input-schema.required[0]", "orderId");
        source.put("agentx.connectors.http.write-tools[0].input-schema.required[1]", "amount");
        source.put("agentx.connectors.http.write-tools[0].body.amount", "amount");
        source.put("agentx.connectors.http.write-tools[0].idempotency-header", "X-Idempotency-Key");
        source.put("agentx.connectors.http.write-tools[0].allowed-tenants[0]", "tenant-a");
        source.put("agentx.connectors.http.write-tools[0].allowed-users[0]", "alice");

        HttpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();
        WriteToolProvider writeProvider = configuration.buildWriteToolProvider(properties, null);
        ReadOnlyToolProvider readProvider = configuration.buildReadOnlyToolProvider(properties, null);

        assertEquals(1, writeProvider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-1")).size());
        assertEquals(0, writeProvider.toolsFor(request("tenant-a", "workspace-1", "bob", "agent-1")).size());
        assertEquals(0, writeProvider.toolsFor(request("tenant-b", "workspace-1", "alice", "agent-1")).size());
        assertEquals(0, readProvider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-1")).size());
        assertEquals("create_refund", writeProvider.toolsFor(
            request("tenant-a", "workspace-1", "alice", "agent-1")).get(0).descriptor().name());
    }

    @Test
    void bindsAllowedRolesAsAnAdditionalRunRoleGate() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.tools[0].name", "lookup_customer");
        source.put("agentx.connectors.http.tools[0].description", "Roles lookup");
        source.put("agentx.connectors.http.tools[0].base-url", "http://127.0.0.1:1");
        source.put("agentx.connectors.http.tools[0].path", "/customers/{customerId}");
        source.put("agentx.connectors.http.tools[0].input-schema.type", "object");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.customerId.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.required[0]", "customerId");
        source.put("agentx.connectors.http.tools[0].allowed-tenants[0]", "tenant-a");
        source.put("agentx.connectors.http.tools[0].allowed-roles[0]", "finance");

        HttpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        ReadOnlyToolProvider provider =
            new HttpConnectorConfiguration().buildReadOnlyToolProvider(properties, null);

        assertEquals(List.of("finance"), properties.getTools().get(0).getAllowedRoles());
        assertEquals(1, provider.toolsFor(requestWithRoles(Set.of("finance", "approver"))).size());
        assertTrue(provider.toolsFor(request("tenant-a", "workspace-1", "alice", "agent-1")).isEmpty());
        assertTrue(provider.toolsFor(requestWithRoles(Set.of("ops"))).isEmpty());
        assertTrue(provider.toolsFor(requestWithRoles(Set.of())).isEmpty());
    }

    @Test
    void writeToolConfigRejectsGetMethodDuplicateNamesAndMissingTenantScope() {
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        HttpConnectorProperties wrongMethod = new HttpConnectorProperties();
        wrongMethod.setEnabled(true);
        HttpConnectorProperties.WriteTool w1 = new HttpConnectorProperties.WriteTool();
        w1.setName("bad_write");
        w1.setDescription("desc");
        w1.setMethod("GET");
        w1.setBaseUrl("http://127.0.0.1:1");
        w1.setPath("/x");
        w1.setBody(Map.of("a", "a"));
        w1.setAllowedTenants(new java.util.ArrayList<>(java.util.List.of("tenant-a")));
        wrongMethod.getWriteTools().add(w1);
        assertThrows(IllegalArgumentException.class,
            () -> configuration.buildWriteToolProvider(wrongMethod, null));

        HttpConnectorProperties noTenant = new HttpConnectorProperties();
        noTenant.setEnabled(true);
        HttpConnectorProperties.WriteTool w2 = new HttpConnectorProperties.WriteTool();
        w2.setName("no_tenant");
        w2.setDescription("desc");
        w2.setMethod("POST");
        w2.setBaseUrl("http://127.0.0.1:1");
        w2.setPath("/x");
        w2.setBody(Map.of("a", "a"));
        w2.setInputSchema(Map.of("type", "object", "properties", Map.of("a", Map.of("type", "string"))));
        noTenant.getWriteTools().add(w2);
        assertThrows(IllegalArgumentException.class,
            () -> configuration.buildWriteToolProvider(noTenant, null));

        HttpConnectorProperties duplicate = new HttpConnectorProperties();
        duplicate.setEnabled(true);
        HttpConnectorProperties.Tool r = new HttpConnectorProperties.Tool();
        r.setName("same_name");
        r.setDescription("read");
        r.setBaseUrl("http://127.0.0.1:1");
        r.setPath("/r");
        r.setAllowedTenants(new java.util.ArrayList<>(java.util.List.of("tenant-a")));
        HttpConnectorProperties.WriteTool w3 = new HttpConnectorProperties.WriteTool();
        w3.setName("SAME_name");
        w3.setDescription("write");
        w3.setMethod("POST");
        w3.setBaseUrl("http://127.0.0.1:1");
        w3.setPath("/w");
        w3.setBody(Map.of("a", "a"));
        w3.setAllowedTenants(new java.util.ArrayList<>(java.util.List.of("tenant-a")));
        duplicate.getTools().add(r);
        duplicate.getWriteTools().add(w3);
        assertThrows(IllegalArgumentException.class,
            () -> configuration.buildReadOnlyToolProvider(duplicate, null));
        assertThrows(IllegalArgumentException.class,
            () -> configuration.buildWriteToolProvider(duplicate, null));
    }

    @Test
    void enablingTheConnectorWithoutToolsFailsFast() {
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        assertThrows(IllegalStateException.class,
            () -> configuration.buildReadOnlyToolProvider(new HttpConnectorProperties(), null));
    }

    @Test
    void bindsCredentialHeaderAndRequiresADelegatedCredentialProviderBean() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.tools[0].name", "lookup_customer");
        source.put("agentx.connectors.http.tools[0].description", "Delegated lookup");
        source.put("agentx.connectors.http.tools[0].base-url", "http://127.0.0.1:1");
        source.put("agentx.connectors.http.tools[0].path", "/customers/{customerId}");
        source.put("agentx.connectors.http.tools[0].input-schema.type", "object");
        source.put("agentx.connectors.http.tools[0].input-schema.properties.customerId.type", "string");
        source.put("agentx.connectors.http.tools[0].input-schema.required[0]", "customerId");
        source.put("agentx.connectors.http.tools[0].credential-header", "Authorization");
        source.put("agentx.connectors.http.tools[0].headers.X-Trace-Source", "trace-value");
        source.put("agentx.connectors.http.tools[0].allowed-tenants[0]", "tenant-a");

        HttpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        assertEquals("Authorization", properties.getTools().get(0).getCredentialHeader());
        assertThrows(IllegalStateException.class,
            () -> configuration.buildReadOnlyToolProvider(properties, null));

        DelegatedCredentialProvider provider = (context, toolName) -> Optional.of(
            new DelegatedCredential("Bearer synthetic-config-test-token"));
        ReadOnlyToolProvider readProvider =
            configuration.buildReadOnlyToolProvider(properties, provider);
        assertEquals(1, readProvider.toolsFor(
            request("tenant-a", "workspace-1", "alice", "agent-1")).size());
        assertTrue(readProvider.toolsFor(
            request("tenant-b", "workspace-1", "alice", "agent-1")).isEmpty());

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("http-connector-delegation-test", source));
            context.registerBean(DelegatedCredentialProvider.class, () -> provider);
            context.register(HttpConnectorConfiguration.class);
            context.refresh();

            ReadOnlyToolProvider wired = context.getBean(ReadOnlyToolProvider.class);
            assertEquals(1, wired.toolsFor(
                request("tenant-a", "workspace-1", "alice", "agent-1")).size());
            assertEquals(1, context.getBeansOfType(DelegatedCredentialProvider.class).size());
        }
    }

    @Test
    void writeToolBindsCredentialHeaderAndRequiresProvider() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.write-tools[0].name", "update_customer");
        source.put("agentx.connectors.http.write-tools[0].description", "Delegated write");
        source.put("agentx.connectors.http.write-tools[0].method", "POST");
        source.put("agentx.connectors.http.write-tools[0].base-url", "http://127.0.0.1:1");
        source.put("agentx.connectors.http.write-tools[0].path", "/customers/{customerId}");
        source.put("agentx.connectors.http.write-tools[0].input-schema.type", "object");
        source.put("agentx.connectors.http.write-tools[0].input-schema.properties.customerId.type", "string");
        source.put("agentx.connectors.http.write-tools[0].input-schema.properties.name.type", "string");
        source.put("agentx.connectors.http.write-tools[0].input-schema.required[0]", "customerId");
        source.put("agentx.connectors.http.write-tools[0].input-schema.required[1]", "name");
        source.put("agentx.connectors.http.write-tools[0].body.name", "name");
        source.put("agentx.connectors.http.write-tools[0].credential-header", "Authorization");
        source.put("agentx.connectors.http.write-tools[0].allowed-tenants[0]", "tenant-a");

        HttpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        assertEquals("Authorization", properties.getWriteTools().get(0).getCredentialHeader());
        assertThrows(IllegalStateException.class,
            () -> configuration.buildWriteToolProvider(properties, null));
        WriteToolProvider writeProvider = configuration.buildWriteToolProvider(properties,
            (context, toolName) -> Optional.of(
                new DelegatedCredential("Bearer synthetic-write-test-token")));
        assertEquals(1, writeProvider.toolsFor(
            request("tenant-a", "workspace-1", "alice", "agent-1")).size());
    }

    @Test
    void importsOnlyAllowedOpenApiGetOperationsWithExplicitScopes() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.openapi[0].name", "orders");
        source.put("agentx.connectors.http.openapi[0].location", "classpath:openapi/orders.json");
        source.put("agentx.connectors.http.openapi[0].allowed-operation-ids[0]", "getOrder");
        source.put("agentx.connectors.http.openapi[0].allowed-tenants[0]", "tenant-a");
        source.put("agentx.connectors.http.openapi[0].allowed-roles[0]", "finance");
        source.put("agentx.connectors.http.openapi[0].headers.X-Api-Key",
            "synthetic-import-config-key");
        HttpConnectorProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        ReadOnlyToolProvider provider =
            configuration.buildReadOnlyToolProvider(properties, null);
        var tools = provider.toolsFor(requestWithRoles(Set.of("finance")));

        assertEquals(1, tools.size());
        assertEquals("getOrder", tools.get(0).descriptor().name());
        assertEquals("Get order", tools.get(0).descriptor().description());
        assertTrue(tools.get(0).descriptor().inputSchema().toString().contains("orderId"));
        assertTrue(provider.toolsFor(request("tenant-b", "workspace-1", "alice", "agent-1")).isEmpty());
        assertTrue(provider.toolsFor(requestWithRoles(Set.of("ops"))).isEmpty());
        assertTrue(configuration.buildWriteToolProvider(properties, null)
            .toolsFor(requestWithRoles(Set.of("finance"))).isEmpty());
    }

    @Test
    void openApiImportFailsFastForDuplicateNamesEmptyAllowlistAndMissingOperations() {
        Map<String, Object> duplicateSource = new LinkedHashMap<>();
        duplicateSource.put("agentx.connectors.http.enabled", "true");
        duplicateSource.put("agentx.connectors.http.tools[0].name", "getOrder");
        duplicateSource.put("agentx.connectors.http.openapi[0].name", "orders");
        duplicateSource.put("agentx.connectors.http.openapi[0].location",
            "classpath:openapi/orders.json");
        duplicateSource.put("agentx.connectors.http.openapi[0].allowed-operation-ids[0]",
            "getOrder");
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();
        HttpConnectorProperties duplicate = new Binder(
            new MapConfigurationPropertySource(duplicateSource))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        IllegalArgumentException duplicateError = assertThrows(IllegalArgumentException.class,
            () -> configuration.buildReadOnlyToolProvider(duplicate, null));
        assertTrue(duplicateError.getMessage().contains("Duplicate HTTP tool name"),
            duplicateError.getMessage());

        Map<String, Object> emptySource = new LinkedHashMap<>();
        emptySource.put("agentx.connectors.http.enabled", "true");
        emptySource.put("agentx.connectors.http.openapi[0].name", "orders");
        emptySource.put("agentx.connectors.http.openapi[0].location",
            "classpath:openapi/orders.json");
        HttpConnectorProperties empty = new Binder(new MapConfigurationPropertySource(emptySource))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        IllegalArgumentException emptyError = assertThrows(IllegalArgumentException.class,
            () -> configuration.buildReadOnlyToolProvider(empty, null));
        assertTrue(emptyError.getMessage().contains("allowed-operation-id"),
            emptyError.getMessage());

        Map<String, Object> missingSource = new LinkedHashMap<>();
        missingSource.put("agentx.connectors.http.enabled", "true");
        missingSource.put("agentx.connectors.http.openapi[0].name", "orders");
        missingSource.put("agentx.connectors.http.openapi[0].location",
            "classpath:openapi/orders.json");
        missingSource.put("agentx.connectors.http.openapi[0].allowed-operation-ids[0]",
            "notThere");
        missingSource.put("agentx.connectors.http.openapi[0].allowed-tenants[0]", "tenant-a");
        HttpConnectorProperties missing = new Binder(
            new MapConfigurationPropertySource(missingSource))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        IllegalArgumentException missingError = assertThrows(IllegalArgumentException.class,
            () -> configuration.buildReadOnlyToolProvider(missing, null));
        assertTrue(missingError.getMessage().contains(
            "Invalid agentx.connectors.http openapi 'orders'"), missingError.getMessage());
        assertTrue(missingError.getMessage().contains("not found: notThere"),
            missingError.getMessage());
    }

    @Test
    void importsAllowedOpenApiWriteOperationsOnlyThroughTheWriteProvider() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.connectors.http.enabled", "true");
        source.put("agentx.connectors.http.openapi-write[0].name", "orders-write");
        source.put("agentx.connectors.http.openapi-write[0].location",
            "classpath:openapi/orders-write.json");
        source.put("agentx.connectors.http.openapi-write[0].allowed-operation-ids[0]",
            "createOrderNote");
        source.put("agentx.connectors.http.openapi-write[0].allowed-operation-ids[1]",
            "deleteOrderNote");
        source.put("agentx.connectors.http.openapi-write[0].allowed-tenants[0]", "tenant-a");
        source.put("agentx.connectors.http.openapi-write[0].allowed-roles[0]", "finance");
        source.put("agentx.connectors.http.openapi-write[0].headers.X-Api-Key",
            "synthetic-write-import-key");
        source.put("agentx.connectors.http.openapi-write[0].idempotency-header",
            "X-Idempotency-Key");
        HttpConnectorProperties properties = new Binder(
            new MapConfigurationPropertySource(source))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        WriteToolProvider writeProvider = configuration.buildWriteToolProvider(properties, null);
        ReadOnlyToolProvider readProvider =
            configuration.buildReadOnlyToolProvider(properties, null);
        var tools = writeProvider.toolsFor(requestWithRoles(Set.of("finance")));

        assertEquals(List.of("createOrderNote", "deleteOrderNote"),
            tools.stream().map(tool -> tool.descriptor().name()).toList());
        assertEquals("X-Idempotency-Key",
            properties.getOpenapiWrite().get(0).getIdempotencyHeader());
        assertTrue(writeProvider.toolsFor(request("tenant-b", "workspace-1", "alice", "agent-1"))
            .isEmpty());
        assertTrue(writeProvider.toolsFor(requestWithRoles(Set.of("ops"))).isEmpty());
        assertTrue(writeProvider.toolsFor(
            request("tenant-a", "workspace-1", "alice", "agent-1")).isEmpty());
        assertTrue(readProvider.toolsFor(requestWithRoles(Set.of("finance"))).isEmpty());
    }

    @Test
    void openApiWriteImportFailsFastForDuplicatesEmptyAllowlistsAndNonWriteOperations() {
        HttpConnectorConfiguration configuration = new HttpConnectorConfiguration();

        Map<String, Object> duplicateSource = new LinkedHashMap<>();
        duplicateSource.put("agentx.connectors.http.enabled", "true");
        duplicateSource.put("agentx.connectors.http.write-tools[0].name", "createOrderNote");
        duplicateSource.put("agentx.connectors.http.write-tools[0].method", "POST");
        duplicateSource.put("agentx.connectors.http.write-tools[0].base-url",
            "http://127.0.0.1:1");
        duplicateSource.put("agentx.connectors.http.write-tools[0].path", "/notes");
        duplicateSource.put("agentx.connectors.http.write-tools[0].body.text", "text");
        duplicateSource.put("agentx.connectors.http.write-tools[0].allowed-tenants[0]", "tenant-a");
        duplicateSource.put("agentx.connectors.http.openapi-write[0].name", "orders-write");
        duplicateSource.put("agentx.connectors.http.openapi-write[0].location",
            "classpath:openapi/orders-write.json");
        duplicateSource.put("agentx.connectors.http.openapi-write[0].allowed-operation-ids[0]",
            "createOrderNote");
        HttpConnectorProperties duplicate = new Binder(
            new MapConfigurationPropertySource(duplicateSource))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        IllegalArgumentException duplicateError = assertThrows(IllegalArgumentException.class,
            () -> configuration.buildWriteToolProvider(duplicate, null));
        assertTrue(duplicateError.getMessage().contains("Duplicate HTTP tool name"),
            duplicateError.getMessage());

        Map<String, Object> emptySource = new LinkedHashMap<>();
        emptySource.put("agentx.connectors.http.enabled", "true");
        emptySource.put("agentx.connectors.http.openapi-write[0].name", "orders-write");
        emptySource.put("agentx.connectors.http.openapi-write[0].location",
            "classpath:openapi/orders-write.json");
        HttpConnectorProperties empty = new Binder(new MapConfigurationPropertySource(emptySource))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        IllegalArgumentException emptyError = assertThrows(IllegalArgumentException.class,
            () -> configuration.buildWriteToolProvider(empty, null));
        assertTrue(emptyError.getMessage().contains("allowed-operation-id"),
            emptyError.getMessage());

        Map<String, Object> readOperationSource = new LinkedHashMap<>();
        readOperationSource.put("agentx.connectors.http.enabled", "true");
        readOperationSource.put("agentx.connectors.http.openapi-write[0].name", "orders-write");
        readOperationSource.put("agentx.connectors.http.openapi-write[0].location",
            "classpath:openapi/orders-write.json");
        readOperationSource.put("agentx.connectors.http.openapi-write[0].allowed-operation-ids[0]",
            "listOrderNotes");
        readOperationSource.put("agentx.connectors.http.openapi-write[0].allowed-tenants[0]",
            "tenant-a");
        HttpConnectorProperties readOperation = new Binder(
            new MapConfigurationPropertySource(readOperationSource))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        IllegalArgumentException readOperationError = assertThrows(IllegalArgumentException.class,
            () -> configuration.buildWriteToolProvider(readOperation, null));
        assertTrue(readOperationError.getMessage().contains("only POST, PUT, PATCH and DELETE"),
            readOperationError.getMessage());

        Map<String, Object> missingSource = new LinkedHashMap<>();
        missingSource.put("agentx.connectors.http.enabled", "true");
        missingSource.put("agentx.connectors.http.openapi-write[0].name", "orders-write");
        missingSource.put("agentx.connectors.http.openapi-write[0].location",
            "classpath:openapi/orders-write.json");
        missingSource.put("agentx.connectors.http.openapi-write[0].allowed-operation-ids[0]",
            "notThere");
        missingSource.put("agentx.connectors.http.openapi-write[0].allowed-tenants[0]", "tenant-a");
        HttpConnectorProperties missing = new Binder(
            new MapConfigurationPropertySource(missingSource))
            .bind("agentx.connectors.http", HttpConnectorProperties.class)
            .get();
        IllegalArgumentException missingError = assertThrows(IllegalArgumentException.class,
            () -> configuration.buildWriteToolProvider(missing, null));
        assertTrue(missingError.getMessage().contains(
            "Invalid agentx.connectors.http openapi-write 'orders-write'"),
            missingError.getMessage());
        assertTrue(missingError.getMessage().contains("not found: notThere"),
            missingError.getMessage());
    }

    private static RuntimeRequest request(
        String tenantId,
        String workspaceId,
        String user,
        String agentId
    ) {
        return new RuntimeRequest(
            "run_http_config", "sess_http_config",
            tenantId, workspaceId, user, agentId, "hello", Map.of());
    }

    private static RuntimeRequest requestWithRoles(Set<String> roles) {
        return new RuntimeRequest(
            "run_roles", "sess_roles", "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", Map.of(), List.of(), roles);
    }
}
