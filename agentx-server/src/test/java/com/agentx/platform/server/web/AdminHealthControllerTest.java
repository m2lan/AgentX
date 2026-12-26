package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AdminHealthView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminHealthControllerTest {

    private static final String ADMIN_KEY =
        "{{SECRET_2bydc0vq}}-admin-health-controller-test-key";
    private static final Instant NOW = Instant.parse("2026-12-26T12:00:00Z");

    @Test
    void combinesDatabaseReachabilityVersionAndCheckedAt() {
        JdbcDataSource up = new JdbcDataSource();
        up.setURL("jdbc:h2:mem:agentx_admin_health_test;DB_CLOSE_DELAY=-1");
        AdminHealthController healthy = new AdminHealthController(
            new AdminKeyVerifier(ADMIN_KEY), up, Clock.fixed(NOW, ZoneOffset.UTC));

        ResponseEntity<AdminHealthView> ok = healthy.health(ADMIN_KEY);
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        assertTrue(ok.getBody().databaseReachable());
        assertEquals(ApplicationBuildInfo.version(), ok.getBody().version());
        assertEquals(NOW, ok.getBody().checkedAt());

        DataSource down = (DataSource) Proxy.newProxyInstance(
            DataSource.class.getClassLoader(),
            new Class<?>[]{DataSource.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getConnection")) {
                    throw new SQLException("test database unavailable");
                }
                return null;
            });
        AdminHealthController unhealthy = new AdminHealthController(
            new AdminKeyVerifier(ADMIN_KEY), down, Clock.fixed(NOW, ZoneOffset.UTC));
        ResponseEntity<AdminHealthView> unavailable = unhealthy.health(ADMIN_KEY);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, unavailable.getStatusCode());
        assertFalse(unavailable.getBody().databaseReachable());
        assertEquals(ApplicationBuildInfo.version(), unavailable.getBody().version());
        assertEquals(NOW, unavailable.getBody().checkedAt());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> healthy.health(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> healthy.health(ADMIN_KEY + "-wrong")).code());
    }
}
