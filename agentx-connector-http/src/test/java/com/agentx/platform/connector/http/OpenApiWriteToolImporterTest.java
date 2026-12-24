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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenApiWriteToolImporterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void importsExplicitlyAllowedWriteOperationsAndMapsJsonBody() throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.1.0",
              "servers": [{"url": "https://api.example.test/v1"}],
              "paths": {
                "/orders/{orderId}/notes": {
                  "parameters": [
                    {"name": "tenant", "in": "query", "required": false,
                     "schema": {"type": "string"}},
                    {"name": "orderId", "in": "path", "required": true,
                     "schema": {"type": "string"}}
                  ],
                  "post": {
                    "operationId": "createOrderNote",
                    "summary": "Create order note",
                    "parameters": [
                      {"name": "notify", "in": "query", "required": true,
                       "schema": {"type": "boolean"}}
                    ],
                    "requestBody": {"$ref": "#/components/requestBodies/NoteBody"},
                    "responses": {"201": {"description": "created"}}
                  },
                  "get": {
                    "operationId": "listOrderNotes",
                    "responses": {}
                  }
                },
                "/orders/{orderId}/notes/{noteId}": {
                  "delete": {
                    "operationId": "deleteOrderNote",
                    "parameters": [
                      {"name": "orderId", "in": "path", "required": true,
                       "schema": {"type": "string"}},
                      {"name": "noteId", "in": "path", "required": true,
                       "schema": {"type": "string"}}
                    ],
                    "responses": {"204": {"description": "deleted"}}
                  }
                },
                "/orders/{orderId}/cancel": {
                  "put": {
                    "operationId": "cancelOrder",
                    "parameters": [
                      {"name": "orderId", "in": "path", "required": true,
                       "schema": {"type": "string"}}
                    ],
                    "requestBody": {
                      "content": {
                        "application/json": {
                          "schema": {"$ref": "#/components/schemas/CancelInput"}
                        }
                      }
                    },
                    "responses": {"200": {"description": "cancelled"}}
                  }
                }
              },
              "components": {
                "requestBodies": {
                  "NoteBody": {
                    "required": true,
                    "content": {
                      "application/json": {
                        "schema": {"$ref": "#/components/schemas/NoteInput"}
                      }
                    }
                  }
                },
                "schemas": {
                  "NoteInput": {
                    "type": "object",
                    "required": ["text"],
                    "properties": {
                      "text": {"type": "string"},
                      "pinned": {"type": "boolean"}
                    }
                  },
                  "CancelInput": {
                    "type": "object",
                    "properties": {
                      "reason": {"$ref": "#/components/schemas/Reason"},
                      "force": {"type": "integer"}
                    }
                  },
                  "Reason": {"type": "string", "enum": ["customer", "fraud"]}
                }
              }
            }
            """);

        List<HttpWriteToolConfig> configs = OpenApiWriteToolImporter.importTools(
            document, options("createOrderNote", "deleteOrderNote", "cancelOrder"));

        assertEquals(List.of("createOrderNote", "deleteOrderNote", "cancelOrder"),
            configs.stream().map(HttpWriteToolConfig::name).toList());
        HttpWriteToolConfig create = configs.get(0);
        assertEquals("POST", create.method());
        assertEquals("Create order note", create.description());
        assertEquals(URI.create("https://api.example.test/v1"), create.baseUri());
        assertEquals("/orders/{orderId}/notes", create.pathTemplate());
        assertEquals(Map.of("tenant", "tenant", "notify", "notify"),
            create.queryParameters());
        assertEquals(Map.of("text", "text", "pinned", "pinned"), create.bodyParameters());
        assertEquals(Map.of("X-Api-Key", "synthetic-write-import-key"), create.headers());
        assertEquals("X-Idempotency-Key", create.idempotencyHeader());
        assertEquals(Set.of("tenant-a"), create.allowedTenants());
        assertEquals(Set.of("finance"), create.allowedRoles());
        assertEquals(Duration.ofSeconds(2), create.connectTimeout());
        assertEquals(Duration.ofSeconds(3), create.requestTimeout());
        assertEquals(4_096, create.maxResponseBytes());

        @SuppressWarnings("unchecked")
        Map<String, Object> properties =
            (Map<String, Object>) create.inputSchema().get("properties");
        assertEquals(Set.of("tenant", "orderId", "notify", "text", "pinned"),
            properties.keySet());
        assertEquals("string", ((Map<?, ?>) properties.get("orderId")).get("type"));
        assertEquals("boolean", ((Map<?, ?>) properties.get("notify")).get("type"));
        assertEquals("string", ((Map<?, ?>) properties.get("text")).get("type"));
        assertEquals(List.of("orderId", "notify", "text"), create.inputSchema().get("required"));

        HttpWriteToolConfig delete = configs.get(1);
        assertEquals("DELETE", delete.method());
        assertTrue(delete.bodyParameters().isEmpty());
        assertTrue(delete.queryParameters().isEmpty());
        @SuppressWarnings("unchecked")
        Map<String, Object> deleteProperties =
            (Map<String, Object>) delete.inputSchema().get("properties");
        assertEquals(Set.of("orderId", "noteId"), deleteProperties.keySet());
        assertEquals(List.of("orderId", "noteId"), delete.inputSchema().get("required"));

        HttpWriteToolConfig cancel = configs.get(2);
        assertEquals("PUT", cancel.method());
        assertEquals(Map.of("reason", "reason", "force", "force"), cancel.bodyParameters());
        @SuppressWarnings("unchecked")
        Map<String, Object> cancelProperties =
            (Map<String, Object>) cancel.inputSchema().get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> resolvedReason =
            (Map<String, Object>) cancelProperties.get("reason");
        assertEquals("string", resolvedReason.get("type"));
        assertEquals(List.of("customer", "fraud"), resolvedReason.get("enum"));
        assertEquals(List.of("orderId"), cancel.inputSchema().get("required"));

        for (HttpWriteToolConfig config : configs) {
            assertEquals(config.name(), new HttpWriteTool(config).descriptor().name());
        }
    }

    @Test
    void rejectsNonWriteUnknownDuplicateAndEmptyAllowedOperations() throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "/things": {
                  "get": {"operationId": "listThings", "responses": {}},
                  "head": {"operationId": "headThings", "responses": {}},
                  "post": {
                    "operationId": "createThing",
                    "requestBody": {
                      "content": {
                        "application/json": {
                          "schema": {"type": "object",
                            "properties": {"name": {"type": "string"}}}
                        }
                      }
                    },
                    "responses": {}
                  }
                },
                "/other": {
                  "post": {
                    "operationId": "createThing",
                    "requestBody": {
                      "content": {
                        "application/json": {
                          "schema": {"type": "object",
                            "properties": {"name": {"type": "string"}}}
                        }
                      }
                    },
                    "responses": {}
                  }
                }
              }
            }
            """);

        IllegalArgumentException get = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(document, options("listThings")));
        assertTrue(get.getMessage().contains("only POST, PUT, PATCH and DELETE"),
            get.getMessage());
        assertTrue(get.getMessage().contains("listThings (GET)"), get.getMessage());

        IllegalArgumentException head = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(document, options("headThings")));
        assertTrue(head.getMessage().contains("only POST, PUT, PATCH and DELETE"),
            head.getMessage());

        IllegalArgumentException duplicate = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(document, options("createThing")));
        assertTrue(duplicate.getMessage().contains("not unique in paths: createThing"),
            duplicate.getMessage());

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(document, options("unknown")));
        assertTrue(missing.getMessage().contains("not found: unknown"), missing.getMessage());

        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(document, options()));
        assertTrue(empty.getMessage().contains("at least one operationId"), empty.getMessage());

        HttpWriteToolConfig config = importSingleWrite("post", """
            {
              "operationId": "writeThing",
              "requestBody": {
                "content": {
                  "application/json": {
                    "schema": {"type": "object",
                      "properties": {"name": {"type": "string"}}}
                  }
                }
              },
              "responses": {}
            }
            """);
        assertEquals("writeThing", config.name());
    }

    @Test
    void rejectsUnsupportedRequestBodiesAndSchemaShapes() throws Exception {
        Map<String, Object> missingBody = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing", "responses": {}
              }}}
            }
            """);
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(missingBody, options("writeThing")));
        assertTrue(missing.getMessage().contains(
            "must declare an application/json requestBody"), missing.getMessage());

        assertRejectedWrite("only supports the application/json media type", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"text/plain": {"schema": {
                "type": "object", "properties": {"name": {"type": "string"}}
              }}}},
              "responses": {}
            }
            """);
        assertRejectedWrite("only supports the application/json media type", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {
                "application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }},
                "application/xml": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}
              }},
              "responses": {}
            }
            """);
        assertRejectedWrite("must use scalar type", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object",
                "properties": {"nested": {"type": "object",
                  "properties": {"a": {"type": "string"}}}}
              }}}},
              "responses": {}
            }
            """);
        assertRejectedWrite("must use scalar type", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object",
                "properties": {"ids": {"type": "array", "items": {"type": "string"}}}
              }}}},
              "responses": {}
            }
            """);
        assertRejectedWrite("additionalProperties is not supported", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object", "additionalProperties": true,
                "properties": {"name": {"type": "string"}}
              }}}},
              "responses": {}
            }
            """);
        assertRejectedWrite("unsupported schema keyword 'allOf'", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object", "allOf": [{"type": "object"}],
                "properties": {"name": {"type": "string"}}
              }}}},
              "responses": {}
            }
            """);
        assertRejectedWrite("required property is not declared: ghost", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object", "required": ["ghost"],
                "properties": {"name": {"type": "string"}}
              }}}},
              "responses": {}
            }
            """);
        assertRejectedWrite("declare at least one scalar property", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object"
              }}}},
              "responses": {}
            }
            """);
        assertRejectedWrite("must be an object with scalar properties", """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "array", "items": {"type": "string"}
              }}}},
              "responses": {}
            }
            """);

        IllegalArgumentException deleteBody = assertThrows(IllegalArgumentException.class,
            () -> importSingleWrite("delete", """
                {
                  "operationId": "writeThing",
                  "requestBody": {"content": {"application/json": {"schema": {
                    "type": "object", "properties": {"name": {"type": "string"}}
                  }}}},
                  "responses": {}
                }
                """));
        assertTrue(deleteBody.getMessage().contains("must not declare requestBody"),
            deleteBody.getMessage());
    }

    @Test
    void rejectsUnsupportedParametersStylesReservedValuesAndServerOverrides() throws Exception {
        assertRejectedWriteWithDocument("unsupported location 'header'", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "parameters": [{"name": "X-Trace", "in": "header", "required": false,
                  "schema": {"type": "string"}}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("unsupported location 'cookie'", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "parameters": [{"name": "session", "in": "cookie", "required": false,
                  "schema": {"type": "string"}}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("uses content", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "parameters": [{"name": "q", "in": "query",
                  "content": {"application/json": {"schema": {"type": "string"}}}}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("uses unsupported style", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "parameters": [{"name": "q", "in": "query", "style": "spaceDelimited",
                  "schema": {"type": "string"}}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("uses allowReserved", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "parameters": [{"name": "q", "in": "query", "allowReserved": true,
                  "schema": {"type": "string"}}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("operation/path-level servers", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "servers": [{"url": "https://evil.example.test"}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("operation/path-level servers", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {
                "servers": [{"url": "https://evil.example.test"}],
                "post": {
                  "operationId": "writeThing",
                  "requestBody": {"content": {"application/json": {"schema": {
                    "type": "object", "properties": {"name": {"type": "string"}}
                  }}}},
                  "responses": {}
                }
              }}
            }
            """);
        assertRejectedWriteWithDocument("must be required", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things/{id}": {"post": {
                "operationId": "writeThing",
                "parameters": [{"name": "id", "in": "path", "required": false,
                  "schema": {"type": "string"}}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("path placeholders must exactly match", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things/{id}": {"post": {
                "operationId": "writeThing",
                "parameters": [{"name": "other", "in": "path", "required": true,
                  "schema": {"type": "string"}}],
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
    }

    @Test
    void rejectsExternalCircularAndUnresolvedRefs() throws Exception {
        assertRejectedWriteWithDocument("external or invalid $ref", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "requestBody": {"content": {"application/json": {
                  "schema": {"$ref": "https://evil.example.test/schema.json#/Thing"}
                }}},
                "responses": {}
              }}}
            }
            """);
        assertRejectedWriteWithDocument("circular $ref", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "requestBody": {"content": {"application/json": {
                  "schema": {"$ref": "#/components/schemas/A"}
                }}},
                "responses": {}
              }}},
              "components": {"schemas": {
                "A": {"$ref": "#/components/schemas/B"},
                "B": {"$ref": "#/components/schemas/A"}
              }}
            }
            """);
        assertRejectedWriteWithDocument("unresolved $ref", """
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "writeThing",
                "requestBody": {"content": {"application/json": {
                  "schema": {"$ref": "#/components/schemas/Missing"}
                }}},
                "responses": {}
              }}}
            }
            """);
    }

    @Test
    void operationParameterOverridesPathLevelAndDescriptionFallsBack() throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {
                "/things/{thingId}": {
                  "parameters": [
                    {"name": "thingId", "in": "path", "required": true,
                     "schema": {"type": "string"}},
                    {"name": "status", "in": "query", "required": false,
                     "schema": {"type": "string"}}
                  ],
                  "post": {
                    "operationId": "createThing",
                    "parameters": [
                      {"name": "status", "in": "query", "required": true,
                       "schema": {"type": "string"}}
                    ],
                    "requestBody": {"content": {"application/json": {"schema": {
                      "type": "object", "properties": {"name": {"type": "string"}}
                    }}}},
                    "responses": {}
                  }
                }
              }
            }
            """);

        HttpWriteToolConfig config = OpenApiWriteToolImporter.importTools(
            document, options("createThing")).get(0);

        assertEquals("OpenAPI operation createThing", config.description());
        assertEquals(List.of("thingId", "status"), config.inputSchema().get("required"));
        @SuppressWarnings("unchecked")
        Map<String, Object> properties =
            (Map<String, Object>) config.inputSchema().get("properties");
        assertEquals(Set.of("thingId", "status", "name"), properties.keySet());

        assertRejectedWrite("reuses parameter name 'status' across path/query/body", """
            {
              "operationId": "writeThing",
              "parameters": [
                {"name": "status", "in": "query", "required": false,
                 "schema": {"type": "string"}}
              ],
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object", "properties": {"status": {"type": "string"}}
              }}}},
              "responses": {}
            }
            """);
    }

    @Test
    void rejectsInvalidNamesMissingTenantsAndBadIdempotencyHeaders() throws Exception {
        Map<String, Object> badName = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": {
                "operationId": "write.thing",
                "requestBody": {"content": {"application/json": {"schema": {
                  "type": "object", "properties": {"name": {"type": "string"}}
                }}}},
                "responses": {}
              }}}
            }
            """);
        IllegalArgumentException name = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(badName, options("write.thing")));
        assertTrue(name.getMessage().contains("not a valid tool name"), name.getMessage());

        String operation = """
            {
              "operationId": "writeThing",
              "requestBody": {"content": {"application/json": {"schema": {
                "type": "object", "properties": {"name": {"type": "string"}}
              }}}},
              "responses": {}
            }
            """;
        IllegalArgumentException tenant = assertThrows(IllegalArgumentException.class,
            () -> importOperation(operation, optionsWith(Set.of(), "X-Idempotency-Key",
                Map.of("X-Api-Key", "synthetic-write-import-key"), "writeThing")));
        assertTrue(tenant.getMessage().contains("allowedTenants"), tenant.getMessage());

        IllegalArgumentException header = assertThrows(IllegalArgumentException.class,
            () -> importOperation(operation, optionsWith(Set.of("tenant-a"), "Bad Header",
                Map.of("X-Api-Key", "synthetic-write-import-key"), "writeThing")));
        assertTrue(header.getMessage().contains("Idempotency header name is not allowed"),
            header.getMessage());

        IllegalArgumentException collision = assertThrows(IllegalArgumentException.class,
            () -> importOperation(operation, optionsWith(Set.of("tenant-a"),
                "X-Idempotency-Key", Map.of("X-Idempotency-Key", "static-value"),
                "writeThing")));
        assertTrue(collision.getMessage().contains(
            "idempotencyHeader must not also be configured as a static header"),
            collision.getMessage());

        Map<String, Object> oldVersion = document("""
            {"openapi":"2.0","servers":[{"url":"https://api.example.test"}],
             "paths":{"/things":{"post":{"operationId":"writeThing","responses":{}}}}}
            """);
        IllegalArgumentException version = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(oldVersion, options("writeThing")));
        assertTrue(version.getMessage().contains("version must be 3.0.x or 3.1.x"),
            version.getMessage());
    }

    private static void assertRejectedWrite(String expected, String operation)
        throws Exception {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> importSingleWrite("post", operation));
        assertTrue(error.getMessage().contains(expected), error.getMessage());
    }

    private static void assertRejectedWriteWithDocument(String expected, String json)
        throws Exception {
        Map<String, Object> document = document(json);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> OpenApiWriteToolImporter.importTools(document, options("writeThing")));
        assertTrue(error.getMessage().contains(expected), error.getMessage());
    }

    private static HttpWriteToolConfig importSingleWrite(String method, String operation)
        throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"%s": %s}}
            }
            """.formatted(method, operation));
        return OpenApiWriteToolImporter.importTools(document, options("writeThing")).get(0);
    }

    private static HttpWriteToolConfig importOperation(
        String operation,
        OpenApiWriteImport options
    ) throws Exception {
        Map<String, Object> document = document("""
            {
              "openapi": "3.0.3",
              "servers": [{"url": "https://api.example.test"}],
              "paths": {"/things": {"post": %s}}
            }
            """.formatted(operation));
        return OpenApiWriteToolImporter.importTools(document, options).get(0);
    }

    private static OpenApiWriteImport options(String... allowedOperationIds) {
        return optionsWith(Set.of("tenant-a"), "X-Idempotency-Key",
            Map.of("X-Api-Key", "synthetic-write-import-key"), allowedOperationIds);
    }

    private static OpenApiWriteImport optionsWith(
        Set<String> tenants,
        String idempotencyHeader,
        Map<String, String> headers,
        String... allowedOperationIds
    ) {
        return new OpenApiWriteImport(
            "orders-write",
            new LinkedHashSet<>(List.of(allowedOperationIds)),
            null,
            headers,
            idempotencyHeader,
            null,
            tenants,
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
