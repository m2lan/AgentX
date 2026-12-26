package com.agentx.platform.server.web;

import com.agentx.platform.protocol.DatabaseHealthView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;

/**
 * Admin-only read-only database connectivity probe.
 */
@RestController
@RequestMapping("/v1/admin/health")
public class AdminDatabaseHealthController {

    private final AdminKeyVerifier adminKeys;
    private final DataSource dataSource;
    private final Clock clock;

    public AdminDatabaseHealthController(
        AdminKeyVerifier adminKeys,
        DataSource dataSource,
        Clock clock
    ) {
        this.adminKeys = adminKeys;
        this.dataSource = dataSource;
        this.clock = clock;
    }

    @GetMapping("/database")
    public ResponseEntity<DatabaseHealthView> database(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean reachable = probe();
        Instant checkedAt = clock.instant();
        return ResponseEntity
            .status(reachable ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
            .body(new DatabaseHealthView(reachable, checkedAt));
    }

    private boolean probe() {
        return probe(dataSource);
    }

    static boolean probe(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT 1")) {
            return result.next() && result.getInt(1) == 1;
        } catch (RuntimeException | java.sql.SQLException failure) {
            return false;
        }
    }
}
