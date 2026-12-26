package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.DatabaseHealthView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.sql.Connection;
import java.sql.SQLException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminDatabaseHealthControllerTest {

    private static final String ADMIN_KEY = "test-admin-key-alert-config-0001";
    private static final Instant NOW = Instant.parse("2026-12-26T12:00:00Z");

    @Test
    void probesDatabaseAndMapsFailureToServiceUnavailable() throws Exception {
        JdbcDataSource up = new JdbcDataSource();
        up.setURL("jdbc:h2:mem:agentx_health_test;DB_CLOSE_DELAY=-1");
        AdminDatabaseHealthController healthy = new AdminDatabaseHealthController(
            new AdminKeyVerifier(ADMIN_KEY), up, Clock.fixed(NOW, ZoneOffset.UTC));
        ResponseEntity<DatabaseHealthView> ok = healthy.database(ADMIN_KEY);
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        assertTrue(ok.getBody().reachable());
        assertEquals(NOW, ok.getBody().checkedAt());

        javax.sql.DataSource down = (javax.sql.DataSource) Proxy.newProxyInstance(
            javax.sql.DataSource.class.getClassLoader(),
            new Class<?>[]{javax.sql.DataSource.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    throw new SQLException("test database unavailable");
                }
                return null;
            });
        AdminDatabaseHealthController unhealthy = new AdminDatabaseHealthController(
            new AdminKeyVerifier(ADMIN_KEY), down, Clock.fixed(NOW, ZoneOffset.UTC));
        ResponseEntity<DatabaseHealthView> unavailable = unhealthy.database(ADMIN_KEY);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, unavailable.getStatusCode());
        assertFalse(unavailable.getBody().reachable());
        assertNotNull(unavailable.getBody().checkedAt());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> healthy.database(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> healthy.database(ADMIN_KEY + "-wrong")).code());
    }
}
