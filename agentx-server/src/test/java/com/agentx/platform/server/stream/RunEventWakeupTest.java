package com.agentx.platform.server.stream;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunEventWakeupTest {

    @Test
    void signalWakesWaiterWellBeforeLongPollTimeout() throws Exception {
        RunEventWakeup wakeup = new RunEventWakeup();
        ExecutorService signaler = Executors.newSingleThreadExecutor();
        try (RunEventWakeup.Watch watch = wakeup.watch("run_wake")) {
            long observed = watch.version();
            Future<?> sent = signaler.submit(() -> {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                wakeup.signal("run_wake");
            });
            long started = System.nanoTime();
            boolean woken = watch.awaitChange(observed, 5_000L);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertTrue(woken, "signal must wake the waiter");
            assertTrue(elapsedMillis < 2_000L,
                "wake-up must not wait for the poll timeout: " + elapsedMillis + " ms");
            sent.get(2, TimeUnit.SECONDS);
        } finally {
            signaler.shutdownNow();
        }
    }

    @Test
    void awaitTimesOutWhenListenerIsUnavailable() throws Exception {
        RunEventWakeup wakeup = new RunEventWakeup();
        try (RunEventWakeup.Watch watch = wakeup.watch("run_timeout")) {
            long started = System.nanoTime();
            boolean woken = watch.awaitChange(watch.version(), 80L);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertFalse(woken, "no signal means the caller falls back to its poll interval");
            assertTrue(elapsedMillis >= 50L, "await must honour the timeout: " + elapsedMillis + " ms");
        }
    }

    @Test
    void notificationDuringReadChangesGenerationSoPumpCanRereadImmediately() {
        RunEventWakeup wakeup = new RunEventWakeup();
        try (RunEventWakeup.Watch watch = wakeup.watch("run_race")) {
            long observed = watch.version();
            // A signal that lands after the generation snapshot but before the
            // pump awaits must remain observable; otherwise the wake-up would be
            // delayed until the next poll timeout.
            wakeup.signal("run_race");
            assertNotEquals(observed, watch.version());
        }
    }

    @Test
    void signalForAnotherRunDoesNotWakeThisWaiter() throws Exception {
        RunEventWakeup wakeup = new RunEventWakeup();
        try (RunEventWakeup.Watch watch = wakeup.watch("run_a")) {
            long observed = watch.version();
            wakeup.signal("run_b");
            assertFalse(watch.awaitChange(observed, 60L));
        }
    }

    @Test
    void signalWithoutWatchersIsHarmlessAndWatchersAreCleanedUp() {
        RunEventWakeup wakeup = new RunEventWakeup();
        wakeup.signal("run_no_watchers");
        assertEquals(0, wakeup.activeWatches());

        RunEventWakeup.Watch first = wakeup.watch("run_cleanup");
        RunEventWakeup.Watch second = wakeup.watch("run_cleanup");
        assertEquals(2, wakeup.activeWatches());
        first.close();
        assertEquals(1, wakeup.activeWatches());
        second.close();
        assertEquals(0, wakeup.activeWatches());
        // Closing twice must be idempotent.
        second.close();
        assertEquals(0, wakeup.activeWatches());
    }
}
