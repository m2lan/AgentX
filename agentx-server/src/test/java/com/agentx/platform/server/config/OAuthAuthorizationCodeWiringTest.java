package com.agentx.platform.server.config;

import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.server.AgentxPlatformApplication;
import com.agentx.platform.server.oauth.OAuthAuthorizationCodeProviderConfig;
import com.agentx.platform.server.oauth.OAuthClientConfig;
import com.agentx.platform.server.oauth.OAuthUserAuthorizationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthAuthorizationCodeWiringTest {

    private static final String SIGNING_SECRET =
        "user-oauth-wiring-signing-secret-0123456789abcdef";
    private static final String ADMIN_KEY =
        "user-oauth-wiring-admin-key-0123456789abcdef";
    private static final String ENCRYPTION_KEY =
        "user-oauth-wiring-encryption-key-0123456789abcdef";

    @Test
    void springWiringCreatesThePerUserOAuthProviderAndConnectionTables() {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(
            AgentxPlatformApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.worker.enabled=false",
                "--agentx.oauth.authorization-code.enabled=true",
                "--agentx.oauth.authorization-code.encryption-key=" + ENCRYPTION_KEY,
                "--agentx.oauth.authorization-code.providers[0].name=crm-user",
                "--agentx.oauth.authorization-code.providers[0].authorization-uri="
                    + "http://127.0.0.1:1/authorize",
                "--agentx.oauth.authorization-code.providers[0].token-uri="
                    + "http://127.0.0.1:1/token",
                "--agentx.oauth.authorization-code.providers[0].revocation-uri="
                    + "http://127.0.0.1:1/revoke",
                "--agentx.oauth.authorization-code.providers[0].client-id=client-id",
                "--agentx.oauth.authorization-code.providers[0].client-secret=client-secret",
                "--agentx.oauth.authorization-code.providers[0].redirect-uri="
                    + "http://localhost/callback",
                "--agentx.oauth.authorization-code.providers[0].scopes=crm.read",
                "--agentx.oauth.authorization-code.providers[0].allowed-tools=lookup_customer",
                "--spring.datasource.url=jdbc:h2:mem:user_oauth_wiring;MODE=PostgreSQL;"
                    + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa",
                "--spring.datasource.password="
            )) {
            OAuthUserAuthorizationService service =
                context.getBean(OAuthUserAuthorizationService.class);
            assertNotNull(service);
            assertInstanceOf(OAuthUserAuthorizationService.class,
                context.getBean(DelegatedCredentialProvider.class));
            context.getBean(org.springframework.jdbc.core.JdbcTemplate.class).queryForObject(
                "SELECT COUNT(*) FROM agentx_oauth_authorization_state", Long.class);
            context.getBean(org.springframework.jdbc.core.JdbcTemplate.class).queryForObject(
                "SELECT COUNT(*) FROM agentx_oauth_user_connection", Long.class);
        }
    }

    @Test
    void sharedAndPerUserOAuthProvidersCannotClaimTheSameTool() {
        OAuthClientsProperties shared = new OAuthClientsProperties();
        OAuthClientsProperties.Client client = new OAuthClientsProperties.Client();
        client.setName("crm-shared");
        client.setTokenUri("http://127.0.0.1:1/token");
        client.setClientId("client-id");
        client.setClientSecret("client-secret");
        client.setAllowedTools(List.of("lookup_customer"));
        shared.setClients(List.of(client));

        OAuthAuthorizationCodeProviderConfig userProvider =
            new OAuthAuthorizationCodeProviderConfig(
                "crm-user",
                "http://127.0.0.1:1/authorize",
                "http://127.0.0.1:1/token",
                "http://127.0.0.1:1/revoke",
                "client-id",
                "client-secret",
                "http://localhost/callback",
                List.of("crm.read"),
                List.of("lookup_customer"),
                5,
                1_000
            );

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> OAuthAuthorizationCodeConfiguration.rejectSharedToolOverlap(
                List.of(userProvider), shared.toClients()));
        assertTrue(error.getMessage().contains("lookup_customer"));

        client.setAllowedTools(List.of("other_tool"));
        assertDoesNotThrow(() -> OAuthAuthorizationCodeConfiguration.rejectSharedToolOverlap(
            List.of(userProvider), shared.toClients()));
    }
}
