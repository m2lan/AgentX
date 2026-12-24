package com.agentx.platform.connector.http;

import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenApiReadOnlyToolImporterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void importsOnlyExplicitlyAllowedGetOperationsWithScalarParameters() throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "info": {"title": "Orders", "version": "1"},
              "servers": [{"url": "https://api.example.test/v1"}],
              "paths": {
                "/orders/{orderId}": {
                  "parameters": [
                    {"name": "tenant", "in": "query", "required": false,
                     "schema": {"type": "string"}}
                  ],
                  "get": {
                    "operationId": "getOrder",
                    "summary": "Get order",
                    "parameters": [
                      {"name": "orderId", "in": "path", "required": true,
                       "schema": {"type": "string"}},
                      {"name": "expand", "in": "query", "required": false,
                       "schema": {"type": "boolean"}},
                      {"$ref": "#/components/parameters/status"}
                    ],
                    "responses": {"200": {"description": "ok"}}
                  },
                  "post": {
                    "operationId": "updateOrder",
                    "responses": {"200": {"description": "ok"}}
                  }
                },
                "/internal/secret": {
                  "get": {
                    "operationId": "secretOperation",
                    "responses": {"200": {"description": "ok"}}
                  }
                }
              },
              "components": {
                "parameters": {
                  "status": {
                    "name": "status", "in": "query", "required": true,
                    "schema": {"type": "string", "enum": ["open", "closed"]}
                  }
                }
              }
            }
            """);

        List<HttpReadOnlyToolConfig> configs = OpenApiReadOnlyToolImporter.importTools(
            document, options(Set.of("getOrder")));

        assertEquals(1, configs.size());
        HttpReadOnlyToolConfig config = configs.get(0);
        assertEquals("getOrder", config.name());
        assertEquals("Get order", config.description());
        assertEquals(URI.create("https://api.example.test/v1"), config.baseUri());
        assertEquals("/orders/{orderId}", config.pathTemplate());
        assertEquals(Map.of(
            "tenant", "tenant",
            "expand", "expand",
            "status", "status"), config.queryParameters());
        assertEquals(Map.of("X-Api-Key", "synthetic-import-key"), config.headers());
        assertEquals(Set.of("tenant-a"), config.allowedTenants());
        assertEquals(Set.of("finance"), config.allowedRoles());
        assertEquals(Duration.ofSeconds(2), config.connectTimeout());
        assertEquals(Duration.ofSeconds(3), config.requestTimeout());
        assertEquals(4_096, config.maxResponseBytes());

        Map<String, Object> schema = config.inputSchema();
        assertEquals("object", schema.get("type"));
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        assertEquals(Set.of("tenant", "orderId", "expand", "status"), properties.keySet());
        assertEquals("string", ((Map<?, ?>) properties.get("orderId")).get("type"));
        assertEquals("boolean", ((Map<?, ?>) properties.get("expand")).get("type"));
        assertEquals(List.of("open", "closed"),
            ((Map<?, ?>) properties.get("status")).get("enum"));
        assertEquals(List.of("orderId", "status"), schema.get("required"));
        assertEquals("getOrder", new HttpReadOnlyTool(config).descriptor().name());
    }

    @Test
    void rejectsNonGetAndUnknownAllowedOperations() throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "/orders": {
                  "get": {"operationId": "listOrders", "responses": {}},
                  "post": {"operationId": "createOrder", "responses": {}}
                }
              }
            }
            """);

        IllegalArgumentException write = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                document, options(Set.of("createOrder"))));
        assertTrue(write.getMessage().contains("only GET operations"), write.getMessage());
        assertTrue(write.getMessage().contains("createOrder"), write.getMessage());

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                document, options(Set.of("listOrders", "unknown"))));
        assertTrue(missing.getMessage().contains("not found: unknown"), missing.getMessage());

        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(document, options(Set.of())));
        assertTrue(empty.getMessage().contains("at least one operationId"), empty.getMessage());

        List<HttpReadOnlyToolConfig> configs = OpenApiReadOnlyToolImporter.importTools(
            document, options(Set.of("listOrders")));
        assertEquals(List.of("listOrders"), configs.stream().map(HttpReadOnlyToolConfig::name).toList());
    }

    @Test
    void rejectsUnsupportedParametersAndExternalOrCircularRefs() throws Exception {
        IllegalArgumentException header = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things", """
                {"name":"X-Trace","in":"header","required":false,"schema":{"type":"string"}}
                """));
        assertTrue(header.getMessage().contains("unsupported location 'header'"),
            header.getMessage());

        IllegalArgumentException array = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things", """
                {"name":"ids","in":"query","required":false,"schema":{"type":"array","items":{"type":"string"}}}
                """));
        assertTrue(array.getMessage().contains("scalar type"), array.getMessage());

        IllegalArgumentException content = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things", """
                {"name":"q","in":"query","content":{"application/json":{"schema":{"type":"string"}}}}
                """));
        assertTrue(content.getMessage().contains("uses content"), content.getMessage());

        IllegalArgumentException style = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things", """
                {"name":"q","in":"query","style":"spaceDelimited","schema":{"type":"string"}}
                """));
        assertTrue(style.getMessage().contains("unsupported style"), style.getMessage());

        IllegalArgumentException reserved = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things", """
                {"name":"q","in":"query","allowReserved":true,"schema":{"type":"string"}}
                """));
        assertTrue(reserved.getMessage().contains("allowReserved"), reserved.getMessage());

        IllegalArgumentException external = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things", """
                {"$ref":"https://evil.example.test/parameters.json#/q"}
                """));
        assertTrue(external.getMessage().contains("external or invalid $ref"),
            external.getMessage());

        Map<String, Object> circular = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "/things": {
                  "get": {
                    "operationId": "getThing",
                    "parameters": [{"$ref": "#/components/parameters/a"}],
                    "responses": {}
                  }
                }
              },
              "components": {
                "parameters": {
                  "a": {"$ref": "#/components/parameters/b"},
                  "b": {"$ref": "#/components/parameters/a"}
                }
              }
            }
            """);
        IllegalArgumentException cycle = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                circular, options(Set.of("getThing"))));
        assertTrue(cycle.getMessage().contains("circular $ref"), cycle.getMessage());
    }

    @Test
    void rejectsPathMismatchesServerOverridesAndRequestBody() throws Exception {
        IllegalArgumentException notRequired = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things/{id}", """
                {"name":"id","in":"path","required":false,"schema":{"type":"string"}}
                """));
        assertTrue(notRequired.getMessage().contains("must be required"),
            notRequired.getMessage());

        IllegalArgumentException mismatch = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things/{id}", """
                {"name":"other","in":"path","required":true,"schema":{"type":"string"}}
                """));
        assertTrue(mismatch.getMessage().contains("path placeholders"),
            mismatch.getMessage());

        IllegalArgumentException duplicateName = assertThrows(IllegalArgumentException.class,
            () -> importSingleGet("/things/{id}", """
                {"name":"id","in":"path","required":true,"schema":{"type":"string"}},
                {"name":"id","in":"query","required":false,"schema":{"type":"string"}}
                """));
        assertTrue(duplicateName.getMessage().contains("reuses parameter name"),
            duplicateName.getMessage());

        Map<String, Object> requestBody = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "/things": {
                  "get": {
                    "operationId": "getThing",
                    "requestBody": {"content": {"application/json": {"schema": {"type": "object"}}}},
                    "responses": {}
                  }
                }
              }
            }
            """);
        IllegalArgumentException body = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                requestBody, options(Set.of("getThing"))));
        assertTrue(body.getMessage().contains("requestBody"), body.getMessage());

        Map<String, Object> operationServers = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "/things": {
                  "get": {
                    "operationId": "getThing",
                    "servers": [{"url": "https://other.example.test"}],
                    "responses": {}
                  }
                }
              }
            }
            """);
        IllegalArgumentException servers = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                operationServers, options(Set.of("getThing"))));
        assertTrue(servers.getMessage().contains("operation/path-level servers"),
            servers.getMessage());
    }

    @Test
    void validatesDocumentVersionServerUrlAndAllowsBaseUrlOverride() throws Exception {
        Map<String, Object> noServer = document("""
            {"openapi":"3.0.3","paths":{"/things":{"get":{"operationId":"getThing","responses":{}}}}}
            """);
        IllegalArgumentException missingServer = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                noServer, options(Set.of("getThing"))));
        assertTrue(missingServer.getMessage().contains("no servers[0].url"),
            missingServer.getMessage());

        OpenApiReadOnlyImport override = new OpenApiReadOnlyImport(
            "orders", Set.of("getThing"), URI.create("https://gateway.example.test/api"),
            Map.of(), null, Set.of("tenant-a"), Set.of(), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096);
        HttpReadOnlyToolConfig overridden =
            OpenApiReadOnlyToolImporter.importTools(noServer, override).get(0);
        assertEquals(URI.create("https://gateway.example.test/api"), overridden.baseUri());

        Map<String, Object> variableServer = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://{region}.example.test"}],
              "paths": {"/things": {"get": {"operationId": "getThing", "responses": {}}}}
            }
            """);
        IllegalArgumentException variables = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                variableServer, options(Set.of("getThing"))));
        assertTrue(variables.getMessage().contains("variables"),
            variables.getMessage());

        Map<String, Object> oldVersion = document("""
            {"openapi":"2.0","servers":[{"url":"https://api.example.test"}],
             "paths":{"/things":{"get":{"operationId":"getThing","responses":{}}}}}
            """);
        IllegalArgumentException version = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                oldVersion, options(Set.of("getThing"))));
        assertTrue(version.getMessage().contains("version must be 3.0.x or 3.1.x"),
            version.getMessage());
    }

    @Test
    void operationParameterOverridesPathLevelParameterAndDescriptionFallsBack() throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "/things": {
                  "parameters": [
                    {"name": "status", "in": "query", "required": false,
                     "schema": {"type": "string"}}
                  ],
                  "get": {
                    "operationId": "getThing",
                    "parameters": [
                      {"name": "status", "in": "query", "required": true,
                       "schema": {"type": "string"}}
                    ],
                    "responses": {}
                  }
                }
              }
            }
            """);

        HttpReadOnlyToolConfig config = OpenApiReadOnlyToolImporter.importTools(
            document, options(Set.of("getThing"))).get(0);

        assertEquals("OpenAPI operation getThing", config.description());
        assertEquals(List.of("status"), config.inputSchema().get("required"));
        @SuppressWarnings("unchecked")
        Map<String, Object> properties =
            (Map<String, Object>) config.inputSchema().get("properties");
        assertEquals(1, properties.size());
        assertFalse(config.queryParameters().isEmpty());
    }

    @Test
    void rejectsInvalidImportedToolNamesAndMissingTenantScopes() throws Exception {
        Map<String, Object> badName = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"get": {"operationId": "get.order", "responses": {}}}}
            }
            """);
        IllegalArgumentException name = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(
                badName, options(Set.of("get.order"))));
        assertTrue(name.getMessage().contains("not a valid tool name"), name.getMessage());

        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"get": {"operationId": "getThing", "responses": {}}}}
            }
            """);
        OpenApiReadOnlyImport noTenant = new OpenApiReadOnlyImport(
            "orders", Set.of("getThing"), null, Map.of(), null,
            Set.of(), Set.of(), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(2), Duration.ofSeconds(3), 4_096);
        IllegalArgumentException tenant = assertThrows(IllegalArgumentException.class,
            () -> OpenApiReadOnlyToolImporter.importTools(document, noTenant));
        assertTrue(tenant.getMessage().contains("allowedTenants"),
            tenant.getMessage());
    }

    private static List<HttpReadOnlyToolConfig> importSingleGet(String path, String parameters)
        throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "%s": {
                  "get": {
                    "operationId": "getThing",
                    "parameters": [%s],
                    "responses": {}
                  }
                }
              }
            }
            """.formatted(path, parameters));
        return OpenApiReadOnlyToolImporter.importTools(
            document, options(Set.of("getThing")));
    }

    private static OpenApiReadOnlyImport options(Set<String> allowedOperationIds) {
        return new OpenApiReadOnlyImport(
            "orders",
            new LinkedHashSet<>(allowedOperationIds),
            null,
            Map.of("X-Api-Key", "synthetic-import-key"),
            null,
            Set.of("tenant-a"),
            Set.of(),
            Set.of(),
            Set.of(),
            Set.of("finance"),
            Duration.ofSeconds(2),
            Duration.ofSeconds(3),
            4_096
        );
    }

    private static Map<String, Object> document(String json) throws Exception {
        return JSON.readValue(json, new TypeReference<Map<String, Object>>() {
        });
    }
}
