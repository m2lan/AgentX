package com.agentx.platform.server.worker;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkerSlotsTest {

    @Test
    void waitingRunReleasesItsPermitAndReacquiresOnlyWhenAnotherRunFinishes() throws Exception {
        WorkerSlots slots = new WorkerSlots(1, 2);
        assertTrue(slots.tryReserve());
        slots.register("run-1");
        assertEquals(0, slots.claimCapacity());

        slots.approvalWaitStarted("run-1");
        assertEquals(1, slots.claimCapacity(), "the waiting run must free its execution slot");
        assertTrue(slots.tryReserve());
        slots.register("run-2");
        assertEquals(0, slots.claimCapacity());

        ExecutorService waiter = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        try {
            Future<?> resumed = waiter.submit(() -> {
                entered.countDown();
                slots.approvalWaitEnded("run-1");
            });
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> resumed.get(150, TimeUnit.MILLISECONDS),
                "resuming must wait until an execution permit is available");

            slots.finish("run-2");
            resumed.get(2, TimeUnit.SECONDS);
            slots.finish("run-1");
            assertEquals(1, slots.claimCapacity());
            assertEquals(0, slots.registeredRunCount());
        } finally {
            waiter.shutdownNow();
        }
    }

    @Test
    void activeCeilingIncludesWaitingRunsAndFinishingAWaitingRunIsIdempotent() {
        WorkerSlots slots = new WorkerSlots(1, 1);
        assertTrue(slots.tryReserve());
        slots.register("run-1");
        assertEquals(0, slots.claimCapacity());

        slots.approvalWaitStarted("run-1");
        assertEquals(0, slots.claimCapacity(),
            "releasing a permit cannot exceed the active-run ceiling on its own");
        slots.finish("run-1");
        slots.finish("run-1");
        assertEquals(1, slots.claimCapacity());
        assertEquals(0, slots.registeredRunCount());

        // The ceiling must not be double-released by a waiting run or a later
        // duplicate finish call: exactly one run can still be reserved.
        assertTrue(slots.tryReserve());
        slots.register("run-2");
        assertEquals(0, slots.claimCapacity());
        slots.finish("run-2");
        assertEquals(1, slots.claimCapacity());
    }

    @Test
    void interruptedResumeDoesNotLeakOrDoubleReleaseThePermit() throws Exception {
        WorkerSlots slots = new WorkerSlots(1, 2);
        assertTrue(slots.tryReserve());
        slots.register("run-1");
        slots.approvalWaitStarted("run-1");
        assertTrue(slots.tryReserve());
        slots.register("run-2");

        ExecutorService waiter = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        try {
            Future<?> resumed = waiter.submit(() -> {
                entered.countDown();
                try {
                    slots.approvalWaitEnded("run-1");
                } finally {
                    done.countDown();
                }
            });
            assertTrue(entered.await(1, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> resumed.get(150, TimeUnit.MILLISECONDS));
            resumed.cancel(true);
            assertTrue(done.await(1, TimeUnit.SECONDS), "interrupted wait must return promptly");

            slots.finish("run-2");
            slots.finish("run-1");
            assertEquals(1, slots.claimCapacity());
            assertEquals(0, slots.registeredRunCount());
        } finally {
            waiter.shutdownNow();
        }
    }
}
