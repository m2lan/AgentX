package com.agentx.platform.server.config;

import com.agentx.platform.server.oauth.OAuthClientConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OAuthClientsPropertiesTest {

    @Test
    void bindsExplicitClientsAndValidatesUniqueToolsAndUris() {
        OAuthClientsProperties properties = new Binder(
            new MapConfigurationPropertySource(Map.of(
                "agentx.oauth.enabled", "true",
                "agentx.oauth.clients[0].name", "crm",
                "agentx.oauth.clients[0].token-uri", "http://127.0.0.1:8080/token",
                "agentx.oauth.clients[0].revocation-uri", "http://127.0.0.1:8080/revoke",
                "agentx.oauth.clients[0].client-id", "client-id",
                "agentx.oauth.clients[0].client-secret", "client-secret",
                "agentx.oauth.clients[0].scopes", "crm.read,crm.write",
                "agentx.oauth.clients[0].allowed-tools", "lookup_customer,create_note",
                "agentx.oauth.clients[0].expiry-skew-seconds", "5",
                "agentx.oauth.clients[0].request-timeout-ms", "2000"
            )))
            .bind("agentx.oauth", OAuthClientsProperties.class)
            .get();

        List<OAuthClientConfig> clients = properties.toClients();

        assertEquals(1, clients.size());
        OAuthClientConfig client = clients.get(0);
        assertEquals("crm", client.name());
        assertEquals(List.of("crm.read", "crm.write"), client.scopes());
        assertEquals(2, client.allowedTools().size());
        assertEquals(5, client.expirySkew().toSeconds());
        assertEquals(2000, client.requestTimeout().toMillis());
        assertFalse(client.toString().contains("client-secret"));
        assertFalse(client.toString().contains("client-id"));
    }

    @Test
    void rejectsEmptyClientsDuplicateToolsAndUnsafeUris() {
        assertThrows(IllegalArgumentException.class,
            () -> new OAuthClientsProperties().toClients());

        OAuthClientsProperties duplicateTool = new OAuthClientsProperties();
        OAuthClientsProperties.Client first = client("first", "lookup_customer");
        OAuthClientsProperties.Client second = client("second", "lookup_customer");
        duplicateTool.setClients(List.of(first, second));
        assertThrows(IllegalArgumentException.class, duplicateTool::toClients);

        for (String invalidUri : List.of(
            "ftp://example.test/token",
            "https://user:password123@example.test/token",
            "https://example.test/token?x=1",
            "/relative"
        )) {
            OAuthClientsProperties invalid = new OAuthClientsProperties();
            OAuthClientsProperties.Client client = client("crm", "lookup_customer");
            client.setTokenUri(invalidUri);
            invalid.setClients(List.of(client));
            assertThrows(IllegalArgumentException.class, invalid::toClients, invalidUri);
        }
    }

    private static OAuthClientsProperties.Client client(String name, String tool) {
        OAuthClientsProperties.Client client = new OAuthClientsProperties.Client();
        client.setName(name);
        client.setTokenUri("https://example.test/token");
        client.setClientId("client-id");
        client.setClientSecret("client-secret");
        client.setAllowedTools(List.of(tool));
        return client;
    }
}
