package com.agentx.platform.core.quota;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunQuotaServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T04:00:30.500Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Principal ALICE = principal("alice");
    private static final Principal BOB = principal("bob");

    @Test
    void disabledPolicyDoesNotChargeStartsOrTokens() {
        RunQuotaService service = new RunQuotaService(
            new InMemoryQuotaStore(), RunLimitPolicy.disabled(), CLOCK);

        service.checkRunStart(ALICE);
        service.checkRunStart(ALICE);
        assertFalse(service.recordTokens(QuotaScope.of(ALICE), 1_000_000));
        assertFalse(service.recordCost(QuotaScope.of(ALICE), BigDecimal.ONE));
    }

    @Test
    void runStartLimitIsPerScopeAlignedAndConsumesOneStartPerAcceptedCheck() {
        InMemoryQuotaStore store = new InMemoryQuotaStore();
        RunQuotaService service = new RunQuotaService(
            store,
            new RunLimitPolicy(2, Duration.ofSeconds(60), 0, Duration.ofHours(1)),
            CLOCK
        );

        service.checkRunStart(ALICE);
        service.checkRunStart(ALICE);
        PlatformException limited = assertThrows(
            PlatformException.class, () -> service.checkRunStart(ALICE));
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, limited.code());
        assertEquals("Run rate limit exceeded", limited.getMessage());

        // A different server-resolved principal has its own counter.
        service.checkRunStart(BOB);

        // A new fixed window starts at the next aligned minute.
        RunQuotaService nextWindow = new RunQuotaService(
            store,
            new RunLimitPolicy(2, Duration.ofSeconds(60), 0, Duration.ofHours(1)),
            Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC)
        );
        nextWindow.checkRunStart(ALICE);
    }

    @Test
    void tokenQuotaCountsUsageInTheFixedWindowAndExcessFailsOnlyTheCurrentScope() {
        InMemoryQuotaStore store = new InMemoryQuotaStore();
        RunLimitPolicy policy = new RunLimitPolicy(
            0, Duration.ofMinutes(1), 25, Duration.ofHours(1));
        RunQuotaService service = new RunQuotaService(store, policy, CLOCK);
        QuotaScope alice = QuotaScope.of(ALICE);

        assertFalse(service.recordTokens(alice, 10));
        assertFalse(service.recordTokens(alice, 15));
        long windowStart = Math.floorDiv(NOW.toEpochMilli(), Duration.ofHours(1).toMillis())
            * Duration.ofHours(1).toMillis();
        assertEquals(25, store.tokensUsed(alice, windowStart));

        PlatformException exhausted = assertThrows(
            PlatformException.class, () -> service.checkRunStart(ALICE));
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, exhausted.code());
        assertEquals("Run token quota exceeded", exhausted.getMessage());
        service.checkRunStart(BOB);

        // The usage event that crosses the maximum is still counted; the
        // calling run is then failed by RunService (not silently allowed).
        assertTrue(service.recordTokens(alice, 1));
        assertEquals(26, store.tokensUsed(alice, windowStart));
        assertTrue(service.recordTokens(alice, 5));
        assertEquals(31, store.tokensUsed(alice, windowStart));

        // Zero or negative usage never changes a counter or crosses a limit.
        assertFalse(service.recordTokens(alice, 0));
        assertFalse(service.recordTokens(alice, -10));
        assertEquals(31, store.tokensUsed(alice, windowStart));

        // A new aligned window has its own quota.
        RunQuotaService nextWindow = new RunQuotaService(
            store, policy, Clock.fixed(NOW.plus(Duration.ofHours(1)), ZoneOffset.UTC));
        nextWindow.checkRunStart(ALICE);
    }

    @Test
    void costQuotaUsesItsOwnWindowCurrencyAndStrictExcessForTheCurrentRun() {
        InMemoryQuotaStore store = new InMemoryQuotaStore();
        RunLimitPolicy policy = new RunLimitPolicy(
            0, Duration.ofMinutes(1), 0, Duration.ofHours(1),
            new BigDecimal("1.50"), Duration.ofHours(1));
        RunQuotaService usd = new RunQuotaService(store, policy, CLOCK, "USD");
        QuotaScope alice = QuotaScope.of(ALICE);

        assertFalse(usd.recordCost(alice, new BigDecimal("0.75")));
        assertFalse(usd.recordCost(alice, new BigDecimal("0.75")));
        assertEquals(new BigDecimal("1.50"), store.costUsed(alice, windowStart(), "USD"));
        PlatformException exhausted = assertThrows(
            PlatformException.class, () -> usd.checkRunStart(ALICE));
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, exhausted.code());
        assertEquals("Run cost quota exceeded", exhausted.getMessage());
        usd.checkRunStart(BOB);

        assertTrue(usd.recordCost(alice, new BigDecimal("0.01")));
        assertEquals(new BigDecimal("1.51"), store.costUsed(alice, windowStart(), "USD"));
        assertFalse(usd.recordCost(alice, BigDecimal.ZERO));

        RunQuotaService cny = new RunQuotaService(store, policy, CLOCK, "CNY");
        cny.checkRunStart(ALICE);
        assertFalse(cny.recordCost(alice, new BigDecimal("0.10")));
        assertEquals(new BigDecimal("0.10"), store.costUsed(alice, windowStart(), "CNY"));

        RunQuotaService nextWindow = new RunQuotaService(
            store, policy, Clock.fixed(NOW.plus(Duration.ofHours(1)), ZoneOffset.UTC), "USD");
        nextWindow.checkRunStart(ALICE);
    }

    @Test
    void currentUsageReportsAllWindowsWithoutConsumingAndIsScopedToTheCaller() {
        InMemoryQuotaStore store = new InMemoryQuotaStore();
        RunLimitPolicy policy = new RunLimitPolicy(
            2, Duration.ofSeconds(60), 100, Duration.ofHours(1),
            new BigDecimal("1.50"), Duration.ofHours(1));
        RunQuotaService service = new RunQuotaService(store, policy, CLOCK, "USD");

        service.checkRunStart(ALICE);
        assertFalse(service.recordTokens(QuotaScope.of(ALICE), 10));
        assertFalse(service.recordCost(QuotaScope.of(ALICE), new BigDecimal("0.25")));

        RunLimitUsage alice = service.currentUsage(ALICE);
        assertEquals(2, alice.runStartLimit());
        assertEquals(1, alice.runStartUsed());
        assertEquals(Instant.parse("2026-12-23T04:00:00Z"), alice.runStartWindowStart());
        assertEquals(Instant.parse("2026-12-23T04:01:00Z"), alice.runStartWindowEnd());
        assertEquals(100, alice.tokenLimit());
        assertEquals(10, alice.tokenUsed());
        assertEquals(Instant.parse("2026-12-23T04:00:00Z"), alice.tokenWindowStart());
        assertEquals(Instant.parse("2026-12-23T05:00:00Z"), alice.tokenWindowEnd());
        assertEquals("USD", alice.costCurrency());
        assertEquals(new BigDecimal("1.50"), alice.costLimit());
        assertEquals(new BigDecimal("0.25"), alice.costUsed());
        assertEquals(Instant.parse("2026-12-23T04:00:00Z"), alice.costWindowStart());
        assertEquals(Instant.parse("2026-12-23T05:00:00Z"), alice.costWindowEnd());

        // Reading is side-effect free and never widens to another principal.
        assertEquals(1, service.currentUsage(ALICE).runStartUsed());
        RunLimitUsage bob = service.currentUsage(BOB);
        assertEquals(0, bob.runStartUsed());
        assertEquals(0, bob.tokenUsed());
        assertEquals(0, bob.costUsed().signum());
        assertEquals("USD", bob.costCurrency());

        RunQuotaService nextWindow = new RunQuotaService(
            store, policy, Clock.fixed(NOW.plus(Duration.ofMinutes(1)), ZoneOffset.UTC), "USD");
        assertEquals(0, nextWindow.currentUsage(ALICE).runStartUsed());
    }

    @Test
    void quotaOverridesUseTheMostSpecificMatchingScopeAndKeepBaseWindows() {
        InMemoryQuotaStore store = new InMemoryQuotaStore();
        RunLimitPolicy base = new RunLimitPolicy(
            5, Duration.ofSeconds(60), 100, Duration.ofHours(1),
            new BigDecimal("1.00"), Duration.ofHours(1));
        QuotaLimitOverride tenantOverride = new QuotaLimitOverride(
            "tenant-a", null, null, null,
            2L, 50L, new BigDecimal("0.50"));
        QuotaLimitOverride aliceOverride = new QuotaLimitOverride(
            "tenant-a", "workspace-1", "agent-1", "alice",
            1L, null, null);
        RunQuotaService service = new RunQuotaService(
            store, base, CLOCK, "USD", List.of(tenantOverride, aliceOverride));

        RunLimitUsage alice = service.currentUsage(ALICE);
        assertEquals(1, alice.runStartLimit(), "the four-dimension user override wins");
        assertEquals(100, alice.tokenLimit(), "unspecified override fields inherit the base limit");
        assertEquals(new BigDecimal("1.00"), alice.costLimit());
        assertEquals(Instant.parse("2026-12-23T05:00:00Z"), alice.tokenWindowEnd(),
            "overrides never change the base windows");
        service.checkRunStart(ALICE);
        PlatformException limited = assertThrows(
            PlatformException.class, () -> service.checkRunStart(ALICE));
        assertEquals("Run rate limit exceeded", limited.getMessage());

        RunLimitUsage bob = service.currentUsage(BOB);
        assertEquals(2, bob.runStartLimit());
        assertEquals(50, bob.tokenLimit());
        assertEquals(new BigDecimal("0.50"), bob.costLimit());
        service.checkRunStart(BOB);
        service.checkRunStart(BOB);
        assertEquals("Run rate limit exceeded", assertThrows(
            PlatformException.class, () -> service.checkRunStart(BOB)).getMessage());
        assertFalse(service.recordTokens(QuotaScope.of(BOB), 25));
        assertFalse(service.recordTokens(QuotaScope.of(BOB), 25));
        assertTrue(service.recordTokens(QuotaScope.of(BOB), 1));
        assertEquals("Run token quota exceeded", assertThrows(
            PlatformException.class, () -> service.checkRunStart(BOB)).getMessage());

        Principal dave = principal("dave");
        assertFalse(service.recordCost(QuotaScope.of(dave), new BigDecimal("0.50")));
        assertTrue(service.recordCost(QuotaScope.of(dave), new BigDecimal("0.01")));
        assertEquals("Run cost quota exceeded", assertThrows(
            PlatformException.class, () -> service.checkRunStart(dave)).getMessage());

        Principal otherTenant = new Principal(
            "tenant-b", "workspace-1", "alice", "agent-1", "embed",
            NOW.plusSeconds(60), Set.of());
        RunLimitUsage other = service.currentUsage(otherTenant);
        assertEquals(5, other.runStartLimit());
        assertEquals(100, other.tokenLimit());
        assertEquals(new BigDecimal("1.00"), other.costLimit());
    }

    private static long windowStart() {
        long window = Duration.ofHours(1).toMillis();
        return Math.floorDiv(NOW.toEpochMilli(), window) * window;
    }

    private static Principal principal(String user) {
        return new Principal(
            "tenant-a", "workspace-1", user, "agent-1", "embed",
            NOW.plusSeconds(60), Set.of());
    }
}
