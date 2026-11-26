package com.npctranslator.engine;

import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLHandshakeException;

/** Pure-JDK behavioral regression runner; also runnable without Fabric or a test framework. */
public final class TranslationEngineTest {
    private static TranslationEngine.Settings settings(int limit, TranslationEngine.BackoffMode mode, int retries) {
        return new TranslationEngine.Settings(TranslationEngine.ConcurrencyMode.FIXED, limit, mode, retries, 100);
    }

    public static void main(String[] args) throws Exception {
        fixedCapacityAndFifo();
        loweringCapacityDrainsExistingTasks();
        automaticGrowthAndTimeoutReduction();
        retryDelayAndSlotRelease(TranslationEngine.BackoffMode.FIXED);
        retryDelayAndSlotRelease(TranslationEngine.BackoffMode.LINEAR);
        certificateErrorsAreNotRetried();
        cancellationRetainsActiveCapacity();
        cancelDuringBackoff();
        queueCapacityAndClose();
        System.out.println("TranslationEngine behavioral checks passed (9 scenarios)");
    }

    private static void fixedCapacityAndFifo() throws Exception {
        try (var engine = new TranslationEngine()) {
            engine.configure(settings(1, TranslationEngine.BackoffMode.FIXED, 0));
            var release = new CountDownLatch(1);
            var entered = new CountDownLatch(1);
            List<Integer> order = new ArrayList<>();
            var first = engine.submit(() -> { entered.countDown(); await(release); return 0; });
            await(entered);
            List<CompletableFuture<Integer>> tasks = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                int id = i;
                tasks.add(engine.submit(() -> { order.add(id); return id; }));
            }
            release.countDown();
            get(first);
            for (var task : tasks) get(task);
            require(order.equals(List.of(1, 2, 3, 4, 5, 6)), "ready tasks must be consumed FIFO");
        }
    }

    private static void loweringCapacityDrainsExistingTasks() throws Exception {
        try (var engine = new TranslationEngine()) {
            engine.configure(settings(2, TranslationEngine.BackoffMode.FIXED, 0));
            var entered = new CountDownLatch(2);
            var firstRelease = new CountDownLatch(1);
            var secondRelease = new CountDownLatch(1);
            var a = engine.submit(() -> { entered.countDown(); await(firstRelease); return 1; });
            var b = engine.submit(() -> { entered.countDown(); await(secondRelease); return 2; });
            await(entered);
            engine.configure(settings(1, TranslationEngine.BackoffMode.FIXED, 0));
            var nextEntered = new CountDownLatch(1);
            var c = engine.submit(() -> { nextEntered.countDown(); return 3; });
            firstRelease.countDown();
            get(a);
            require(!nextEntered.await(150, TimeUnit.MILLISECONDS), "lowered limit must wait for active work to drain");
            secondRelease.countDown();
            get(b);
            require(get(c) == 3, "queued task must resume after draining");
        }
    }

    private static void automaticGrowthAndTimeoutReduction() throws Exception {
        try (var engine = new TranslationEngine()) {
            engine.configure(new TranslationEngine.Settings(TranslationEngine.ConcurrencyMode.AUTOMATIC,
                    2, TranslationEngine.BackoffMode.FIXED, 0, 100));
            TranslationEngine.Status initial = engine.status();
            require(initial.mode() == TranslationEngine.ConcurrencyMode.AUTOMATIC
                    && initial.concurrency() == 1 && initial.maximum() == 2,
                    "live display must distinguish initial probe limit from configured maximum");
            var begin = new CountDownLatch(1);
            var pairEntered = new CountDownLatch(2);
            var timeoutRelease = new CountDownLatch(1);
            var survivorRelease = new CountDownLatch(1);
            var a = engine.submit(() -> { await(begin); return 1; });
            var b = engine.submit(() -> 2);
            var timeout = engine.submit(() -> { pairEntered.countDown(); await(timeoutRelease); throw new HttpTimeoutException("test timeout"); });
            var survivor = engine.submit(() -> { pairEntered.countDown(); await(survivorRelease); return 4; });
            var nextEntered = new CountDownLatch(1);
            var next = engine.submit(() -> { nextEntered.countDown(); return 5; });
            begin.countDown();
            get(a); get(b);
            await(pairEntered); // Requires growth from one consumer to two.
            TranslationEngine.Status grown = engine.status();
            require(grown.concurrency() == 2 && grown.inFlight() == 2 && grown.queued() == 1,
                    "live display must expose automatic growth and actual running/queued counts");
            require(initial.concurrency() == 1, "published snapshots must remain immutable");
            timeoutRelease.countDown();
            expectFailure(timeout, HttpTimeoutException.class);
            TranslationEngine.Status reduced = engine.status();
            require(reduced.concurrency() == 1 && reduced.inFlight() == 1 && reduced.queued() == 1,
                    "live display must reflect timeout reduction without resetting probing");
            require(!nextEntered.await(150, TimeUnit.MILLISECONDS), "timeout must reduce two consumers to one");
            survivorRelease.countDown();
            get(survivor);
            require(get(next) == 5, "automatic mode must continue consuming after timeout");
        }
    }

    private static void retryDelayAndSlotRelease(TranslationEngine.BackoffMode mode) throws Exception {
        try (var engine = new TranslationEngine()) {
            engine.configure(settings(1, mode, 2));
            var attempts = new AtomicInteger();
            long[] started = new long[3];
            var firstAttempt = new CountDownLatch(1);
            var failing = engine.submit(() -> {
                int attempt = attempts.getAndIncrement();
                started[attempt] = System.nanoTime();
                firstAttempt.countDown();
                throw new HttpTimeoutException("test timeout");
            });
            await(firstAttempt);
            // This task must consume the freed slot before the timed-out task retries.
            require(get(engine.submit(() -> attempts.get())) == 1, "backoff must not occupy a consumer slot");
            expectFailure(failing, HttpTimeoutException.class);
            require(attempts.get() == 3, "two retries means three attempts total");
            long firstDelay = TimeUnit.NANOSECONDS.toMillis(started[1] - started[0]);
            long secondDelay = TimeUnit.NANOSECONDS.toMillis(started[2] - started[1]);
            require(firstDelay >= 90, "first retry must respect base delay");
            require(secondDelay >= (mode == TranslationEngine.BackoffMode.LINEAR ? 190 : 90), "retry must respect selected backoff");
        }
    }

    private static void certificateErrorsAreNotRetried() throws Exception {
        try (var engine = new TranslationEngine()) {
            engine.configure(settings(1, TranslationEngine.BackoffMode.FIXED, 5));
            var attempts = new AtomicInteger();
            expectFailure(engine.submit(() -> { attempts.incrementAndGet(); throw new SSLHandshakeException("certificate_unknown"); }), SSLHandshakeException.class);
            require(attempts.get() == 1, "certificate errors must fail without timeout retries");
        }
    }

    private static void cancellationRetainsActiveCapacity() throws Exception {
        try (var engine = new TranslationEngine()) {
            engine.configure(settings(1, TranslationEngine.BackoffMode.FIXED, 0));
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var active = engine.submit(() -> { entered.countDown(); awaitIgnoringInterrupts(release); return 1; });
            await(entered);
            var nextEntered = new CountDownLatch(1);
            var next = engine.submit(() -> { nextEntered.countDown(); return 2; });
            require(active.cancel(true), "active future must be cancellable");
            require(!nextEntered.await(150, TimeUnit.MILLISECONDS), "cancellation must not release a still-running slot");
            release.countDown();
            require(get(next) == 2, "capacity must be released when cancelled work actually stops");
        }
    }

    private static void cancelDuringBackoff() throws Exception {
        try (var engine = new TranslationEngine()) {
            engine.configure(new TranslationEngine.Settings(TranslationEngine.ConcurrencyMode.FIXED,
                    1, TranslationEngine.BackoffMode.FIXED, 2, 500));
            var attempts = new AtomicInteger();
            var failed = new CountDownLatch(1);
            var task = engine.submit(() -> { attempts.incrementAndGet(); failed.countDown(); throw new HttpTimeoutException("test timeout"); });
            await(failed);
            get(engine.submit(() -> 0)); // First attempt has left the consumer slot.
            engine.cancelAll();
            require(task.isCancelled(), "cancelAll must cancel a delayed retry");
            require(attempts.get() == 1, "no additional retry should run before cancellation");
            require(get(engine.submit(() -> 7)) == 7, "cancelAll must leave engine reusable");
        }
    }

    private static void queueCapacityAndClose() throws Exception {
        var engine = new TranslationEngine();
        engine.configure(settings(1, TranslationEngine.BackoffMode.FIXED, 0));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = engine.submit(() -> { entered.countDown(); await(release); return 0; });
        await(entered);
        List<CompletableFuture<Integer>> queued = new ArrayList<>();
        for (int i = 0; i < 511; i++) queued.add(engine.submit(() -> 1));
        expectFailure(engine.submit(() -> 2), RejectedExecutionException.class);
        engine.close();
        require(first.isCancelled(), "close must cancel active task");
        for (var task : queued) require(task.isCancelled(), "close must cancel every waiting task");
        expectFailure(engine.submit(() -> 3), RejectedExecutionException.class);
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        require(latch.await(10, TimeUnit.SECONDS), "timed out waiting for task transition");
    }
    private static void awaitIgnoringInterrupts(CountDownLatch latch) {
        boolean interrupted = false;
        for (;;) {
            try { await(latch); break; }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
    private static <T> T get(CompletableFuture<T> task) throws Exception {
        return task.get(10, TimeUnit.SECONDS);
    }
    private static void expectFailure(CompletableFuture<?> task, Class<? extends Throwable> type) throws Exception {
        try { get(task); throw new AssertionError("expected " + type.getName()); }
        catch (ExecutionException e) { require(type.isInstance(e.getCause()), "unexpected failure class: " + e.getCause().getClass()); }
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
