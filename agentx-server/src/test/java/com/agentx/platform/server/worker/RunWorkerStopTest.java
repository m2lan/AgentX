package com.agentx.platform.server.worker;

import com.agentx.platform.core.run.InMemoryRunStore;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.InMemorySessionRepository;
import com.agentx.platform.core.session.SessionService;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunWorkerStopTest {

    @Test
    void stopWaitsForInFlightDispatcherPollBeforeReturning() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RunStore stored = new InMemoryRunStore();
        RunStore blockingStore = (RunStore) Proxy.newProxyInstance(
            RunStore.class.getClassLoader(),
            new Class<?>[] { RunStore.class },
            (proxy, method, arguments) -> {
                if ("failExpiredRuns".equals(method.getName())) {
                    entered.countDown();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                    while (release.getCount() > 0 && System.nanoTime() < deadline) {
                        try {
                            release.await(50, TimeUnit.MILLISECONDS);
                        } catch (InterruptedException ignored) {
                            // Simulate a poll that cannot be interrupted while using SQLite.
                        }
                    }
                    return 0;
                }
                try {
                    return method.invoke(stored, arguments);
                } catch (InvocationTargetException failure) {
                    throw failure.getCause();
                }
            });
        Clock clock = Clock.systemUTC();
        RunService runs = new RunService(
            new SessionService(new InMemorySessionRepository(), clock),
            blockingStore,
            request -> Flux.empty(),
            clock);
        RunWorker worker = new RunWorker(
            runs, null, new WorkerSlots(1, 1), clock, 20, 1000);
        ExecutorService stopper = Executors.newSingleThreadExecutor();
        try {
            worker.onReady();
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            Future<?> stopped = stopper.submit(worker::stop);
            Thread.sleep(150);
            assertFalse(stopped.isDone(), "stop must wait for the in-flight dispatcher poll");
            release.countDown();
            stopped.get(6, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            stopper.shutdownNow();
        }
    }
}
