package com.npctranslator.engine;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class TranslationEngine implements AutoCloseable {
    public static final Settings DEFAULT_SETTINGS =
            new Settings(ConcurrencyMode.FIXED, 3, BackoffMode.FIXED, 2, 2_000);
    public static final TranslationEngine INSTANCE = new TranslationEngine();

    private static final int MAX_OUTSTANDING = 512;
    private static final System.Logger FALLBACK_LOGGER = System.getLogger("NPCTranslator");
    private static volatile LogSink logSink;

    // 队列、尝试次数与调度策略共用同一把锁；任务执行、日志写出和 future 回调不持锁。
    private final Object lock = new Object();
    private final ArrayDeque<Job<?>> ready = new ArrayDeque<>();
    private final Set<Job<?>> outstanding = new HashSet<>();
    private final ScheduledThreadPoolExecutor dispatcher;
    private final ExecutorService ioExecutor;
    private Settings settings = DEFAULT_SETTINGS;
    private ConcurrencyStrategy concurrency = new FixedConcurrency(DEFAULT_SETTINGS.maxConcurrency());
    private BackoffStrategy backoff = new FixedBackoff();
    private int runningAttempts;
    private long nextJobId;
    private boolean dispatchQueued;
    private boolean closed;
    private Status cachedStatus;

    public TranslationEngine() {
        dispatcher = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon().name("translation-dispatcher").factory());
        dispatcher.setRemoveOnCancelPolicy(true);
        dispatcher.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        dispatcher.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        ioExecutor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("translation-task-", 0).factory());
    }

    @Override
    public void close() {
        List<Job<?>> cancelled;
        Snapshot state;
        synchronized (lock) {
            if (closed) return;
            closed = true;
            cancelled = cancelAllLocked();
            state = snapshotLocked(null);
        }
        dispatcher.shutdownNow();
        ioExecutor.shutdownNow();
        log(System.Logger.Level.INFO, "close", state, "cancelled=" + cancelled.size());
        completeCancellations(cancelled);
    }

    public Status status() {
        synchronized (lock) {
            int limit = concurrency.limit();
            if (cachedStatus == null || cachedStatus.mode() != settings.concurrencyMode()
                    || cachedStatus.concurrency() != limit || cachedStatus.maximum() != settings.maxConcurrency()
                    || cachedStatus.inFlight() != runningAttempts || cachedStatus.queued() != ready.size()) {
                cachedStatus = new Status(settings.concurrencyMode(), limit, settings.maxConcurrency(),
                        runningAttempts, ready.size());
            }
            return cachedStatus;
        }
    }

    public <T> T execute(Callable<T> task) throws Exception {
        CompletableFuture<T> future = submit(task);
        try {
            return future.get();
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw interrupted;
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            if (cause instanceof Exception exception) throw exception;
            if (cause instanceof Error error) throw error;
            throw new IllegalStateException("Translation task failed", cause);
        }
    }

    public <T> CompletableFuture<T> submit(Callable<T> task) {
        Objects.requireNonNull(task, "task");
        Job<T> job = null;
        String rejection = null;
        Snapshot state;
        synchronized (lock) {
            if (closed) rejection = "engine-closed";
            else if (outstanding.size() >= MAX_OUTSTANDING) rejection = "queue-full";
            else {
                job = new Job<>(++nextJobId, task);
                outstanding.add(job);
                ready.addLast(job);
                requestDispatchLocked();
            }
            state = snapshotLocked(job);
        }
        if (rejection != null) {
            log(System.Logger.Level.WARNING, rejection, state, "capacity=" + MAX_OUTSTANDING);
            return CompletableFuture.failedFuture(new RejectedExecutionException(
                    rejection.equals("queue-full") ? "Translation task queue is full" : "Translation engine is closed"));
        }
        log(System.Logger.Level.DEBUG, "enqueue", state, "");
        return job.future;
    }

    /** 注入外部日志回调，使宿主环境可将调度日志统一接入 SLF4J 等日志框架；传 null 则回退为 JDK 默认日志。 */
    public static void setLogSink(LogSink sink) {
        logSink = sink;
    }

    public void configure(Settings newSettings) {
        Objects.requireNonNull(newSettings, "settings");
        Snapshot state;
        int previousLimit;
        synchronized (lock) {
            if (closed || settings.equals(newSettings)) return;
            previousLimit = concurrency.limit();
            if (settings.concurrencyMode() != newSettings.concurrencyMode()) {
                concurrency = switch (newSettings.concurrencyMode()) {
                    case FIXED -> new FixedConcurrency(newSettings.maxConcurrency());
                    case AUTOMATIC -> new AutomaticConcurrency(newSettings.maxConcurrency());
                };
            } else concurrency.setMaximum(newSettings.maxConcurrency());
            if (settings.backoffMode() != newSettings.backoffMode()) {
                backoff = switch (newSettings.backoffMode()) {
                    case FIXED -> new FixedBackoff();
                    case LINEAR -> new LinearBackoff();
                };
            }
            settings = newSettings;
            state = snapshotLocked(null);
            requestDispatchLocked();
        }
        log(System.Logger.Level.INFO, "configure", state,
                "mode=" + newSettings.concurrencyMode() + " maximum=" + newSettings.maxConcurrency()
                        + " backoff=" + newSettings.backoffMode() + " timeoutRetries=" + newSettings.timeoutRetries()
                        + " backoffMillis=" + newSettings.backoffMillis());
        logLimitChange(previousLimit, state);
    }

    public void cancelAll() {
        List<Job<?>> cancelled;
        Snapshot state;
        synchronized (lock) {
            cancelled = cancelAllLocked();
            state = snapshotLocked(null);
        }
        log(System.Logger.Level.INFO, "cancel-all", state, "cancelled=" + cancelled.size());
        completeCancellations(cancelled);
    }

    private List<Job<?>> cancelAllLocked() {
        List<Job<?>> cancelled = new ArrayList<>(outstanding.size());
        var iterator = outstanding.iterator();
        while (iterator.hasNext()) {
            Job<?> job = iterator.next();
            if (!job.terminal) {
                job.cancelled = true;
                job.terminal = true;
                cancelled.add(job);
            }
            if (job.retry != null) {
                job.retry.cancel(false);
                job.retry = null;
            }
            if (job.attempt == null) iterator.remove();
            else if (job.attempt.thread != null) job.attempt.thread.interrupt();
        }
        ready.clear();
        return cancelled;
    }

    private boolean cancel(Job<?> job, boolean interrupt) {
        Thread thread;
        Snapshot state;
        synchronized (lock) {
            if (job.terminal && !job.cancelled) return false;
            job.cancelled = true;
            job.terminal = true;
            ready.remove(job);
            if (job.retry != null) {
                job.retry.cancel(false);
                job.retry = null;
            }
            if (job.attempt == null) outstanding.remove(job);
            thread = interrupt && job.attempt != null ? job.attempt.thread : null;
            state = snapshotLocked(job);
            requestDispatchLocked();
        }
        if (thread != null) thread.interrupt();
        log(System.Logger.Level.DEBUG, "cancel", state, "interrupt=" + interrupt);
        return job.future.cancelDirect(interrupt);
    }

    private void completeCancellations(List<Job<?>> cancelled) {
        for (Job<?> job : cancelled) job.future.cancelDirect(true);
    }

    private void dispatch() {
        synchronized (lock) {
            dispatchQueued = false;
        }
        while (true) {
            Attempt<?> attempt;
            synchronized (lock) {
                if (closed || runningAttempts >= concurrency.limit() || ready.isEmpty()) return;
                Job<?> job = ready.removeFirst();
                if (job.terminal) continue;
                attempt = reserveLocked(job);
            }
            try {
                ioExecutor.execute(() -> perform(attempt));
            } catch (RejectedExecutionException rejected) {
                finish(attempt, null, rejected);
            }
        }
    }

    private <T> Attempt<T> reserveLocked(Job<T> job) {
        Attempt<T> attempt = new Attempt<>(job);
        job.attempt = attempt;
        job.attempts++;
        runningAttempts++;
        return attempt;
    }

    private <T> void perform(Attempt<T> attempt) {
        boolean shouldRun;
        Snapshot state;
        synchronized (lock) {
            shouldRun = !attempt.job.terminal && !closed;
            if (shouldRun) attempt.thread = Thread.currentThread();
            attempt.startedNanos = System.nanoTime();
            state = snapshotLocked(attempt.job);
        }
        T result = null;
        Throwable failure = null;
        try {
            if (shouldRun) {
                log(System.Logger.Level.DEBUG, "start", state, "");
                result = attempt.job.task.call();
            }
        } catch (Throwable failed) {
            failure = failed;
            if (failed instanceof InterruptedException) Thread.currentThread().interrupt();
        } finally {
            finish(attempt, result, failure);
        }
    }

    private <T> void finish(Attempt<T> attempt, T result, Throwable failure) {
        Job<T> job = attempt.job;
        boolean complete = false;
        boolean cancelled;
        boolean timeout = isTimeout(failure);
        long retryDelay = -1;
        int retryNumber = 0;
        int previousLimit;
        Snapshot state;
        synchronized (lock) {
            if (job.attempt != attempt) return;
            job.attempt = null;
            attempt.thread = null;
            // 取消操作不释放活跃槽位，只有实际工作完成才会释放。
            runningAttempts--;
            previousLimit = concurrency.limit();
            cancelled = job.terminal;
            if (cancelled) outstanding.remove(job);
            else if (timeout) {
                concurrency.onTimeout();
                if (job.retries < settings.timeoutRetries()) {
                    retryNumber = ++job.retries;
                    retryDelay = backoff.delayMillis(settings.backoffMillis(), retryNumber);
                    job.retry = dispatcher.schedule(() -> retryReady(job), retryDelay, TimeUnit.MILLISECONDS);
                } else {
                    job.terminal = true;
                    outstanding.remove(job);
                    complete = true;
                }
            } else {
                if (failure == null) concurrency.onSuccess(!ready.isEmpty());
                else concurrency.onFailure();
                job.terminal = true;
                outstanding.remove(job);
                complete = true;
            }
            state = snapshotLocked(job);
            requestDispatchLocked();
        }
        long durationMillis = attempt.startedNanos == 0 ? 0
                : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - attempt.startedNanos);
        String duration = "durationMillis=" + durationMillis;
        if (cancelled) log(System.Logger.Level.DEBUG, "cancelled-finished", state, duration);
        else if (timeout) {
            log(System.Logger.Level.WARNING, "timeout", state, duration + " errorClass=" + failure.getClass().getName());
            if (retryDelay >= 0) log(System.Logger.Level.DEBUG, "retry", state,
                    "retryNumber=" + retryNumber + " delayMillis=" + retryDelay);
        } else if (failure != null) {
            log(System.Logger.Level.WARNING, "failed", state, duration + " errorClass=" + failure.getClass().getName());
        } else log(System.Logger.Level.DEBUG, "completed", state, duration);
        logLimitChange(previousLimit, state);
        if (complete) {
            if (failure == null) job.future.complete(result);
            else job.future.completeExceptionally(failure);
        }
    }

    private static void logLimitChange(int previousLimit, Snapshot state) {
        if (previousLimit != state.limit()) log(System.Logger.Level.INFO,
                previousLimit < state.limit() ? "concurrency-increase" : "concurrency-decrease",
                state, "previousLimit=" + previousLimit);
    }

    private static boolean isTimeout(Throwable failure) {
        Throwable current = failure;
        Throwable fast = failure;
        while (current != null) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) return true;
            current = current.getCause();
            fast = fast == null ? null : fast.getCause();
            fast = fast == null ? null : fast.getCause();
            if (current != null && current == fast) {
                Throwable cycle = current;
                do {
                    if (cycle instanceof HttpTimeoutException || cycle instanceof SocketTimeoutException) return true;
                    cycle = cycle.getCause();
                } while (cycle != current);
                return false;
            }
        }
        return false;
    }

    private void retryReady(Job<?> job) {
        Snapshot state;
        synchronized (lock) {
            job.retry = null;
            if (closed || job.terminal) return;
            // 重试任务排到队尾，在已等待容量的任务之后执行。
            ready.addLast(job);
            state = snapshotLocked(job);
            requestDispatchLocked();
        }
        log(System.Logger.Level.DEBUG, "retry-ready", state, "");
    }

    private Snapshot snapshotLocked(Job<?> job) {
        return new Snapshot(job == null ? 0 : job.id, job == null ? 0 : job.attempts,
                runningAttempts, concurrency.limit(), ready.size(), outstanding.size());
    }

    private void requestDispatchLocked() {
        if (closed || dispatchQueued || ready.isEmpty()) return;
        dispatchQueued = true;
        dispatcher.execute(this::dispatch);
    }

    private static void log(System.Logger.Level level, String event, Snapshot state, String details) {
        String body = event + " jobId=" + state.jobId()
                + " attempt=" + state.attempt() + " inFlight=" + state.inFlight() + "/" + state.limit()
                + " queued=" + state.queued() + " outstanding=" + state.outstanding()
                + (details.isEmpty() ? "" : " " + details);
        LogSink sink = logSink;
        if (sink != null) {
            sink.log(level, body);
        } else {
            FALLBACK_LOGGER.log(level, "[Engine] " + body);
        }
    }

    /** 纯 JDK 调度日志回调接口，供宿主将事件转发至 SLF4J 等日志框架。 */
    @FunctionalInterface
    public interface LogSink {
        void log(System.Logger.Level level, String message);
    }

    public enum ConcurrencyMode { FIXED, AUTOMATIC }

    public enum BackoffMode { FIXED, LINEAR }

    public record Settings(ConcurrencyMode concurrencyMode, int maxConcurrency,
                           BackoffMode backoffMode, int timeoutRetries, long backoffMillis) {
        public Settings {
            concurrencyMode = concurrencyMode == null ? ConcurrencyMode.FIXED : concurrencyMode;
            maxConcurrency = Math.clamp(maxConcurrency, 1, 32);
            backoffMode = backoffMode == null ? BackoffMode.FIXED : backoffMode;
            timeoutRetries = Math.clamp(timeoutRetries, 0, 5);
            backoffMillis = Math.clamp(backoffMillis, 100L, 60_000L);
        }
    }

    /** 已应用的运行时状态，非未保存的设置；读取不会重置自动探测进度。 */
    public record Status(ConcurrencyMode mode, int concurrency, int maximum, int inFlight, int queued) { }

    private record Snapshot(long jobId, int attempt, int inFlight, int limit, int queued, int outstanding) { }

    private final class Job<T> {
        final long id;
        final Callable<T> task;
        final JobFuture<T> future = new JobFuture<>(this);
        Attempt<T> attempt;
        ScheduledFuture<?> retry;
        int attempts;
        int retries;
        boolean terminal;
        boolean cancelled;

        Job(long id, Callable<T> task) {
            this.id = id;
            this.task = task;
        }
    }

    private final class Attempt<T> {
        final Job<T> job;
        Thread thread;
        long startedNanos;

        Attempt(Job<T> job) {
            this.job = job;
        }
    }

    private final class JobFuture<T> extends CompletableFuture<T> {
        private final Job<T> job;

        JobFuture(Job<T> job) {
            this.job = job;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            return TranslationEngine.this.cancel(job, mayInterruptIfRunning);
        }

        boolean cancelDirect(boolean mayInterruptIfRunning) {
            return super.cancel(mayInterruptIfRunning);
        }
    }

    private interface ConcurrencyStrategy {
        int limit();
        void setMaximum(int maximum);
        void onSuccess(boolean demand);
        void onTimeout();
        void onFailure();
    }

    private static final class FixedConcurrency implements ConcurrencyStrategy {
        private int maximum;

        FixedConcurrency(int maximum) {
            this.maximum = maximum;
        }

        @Override public int limit() { return maximum; }
        @Override public void setMaximum(int maximum) { this.maximum = maximum; }
        @Override public void onSuccess(boolean demand) { }
        @Override public void onTimeout() { }
        @Override public void onFailure() { }
    }

    private static final class AutomaticConcurrency implements ConcurrencyStrategy {
        private int maximum;
        private int current = 1;
        private int successes;

        AutomaticConcurrency(int maximum) {
            this.maximum = maximum;
        }

        @Override public int limit() { return current; }

        @Override
        public void setMaximum(int maximum) {
            this.maximum = maximum;
            if (current > maximum) {
                current = maximum;
                successes = 0;
            }
        }

        @Override
        public void onSuccess(boolean demand) {
            if (!demand || current >= maximum) successes = 0;
            else if (++successes >= 2 * current) {
                current++;
                successes = 0;
            }
        }

        @Override
        public void onTimeout() {
            current = Math.max(1, current / 2);
            successes = 0;
        }

        @Override
        public void onFailure() {
            successes = 0;
        }
    }

    private interface BackoffStrategy {
        long delayMillis(long baseMillis, int retryNumber);
    }

    private static final class FixedBackoff implements BackoffStrategy {
        @Override
        public long delayMillis(long baseMillis, int retryNumber) {
            return baseMillis;
        }
    }

    private static final class LinearBackoff implements BackoffStrategy {
        @Override
        public long delayMillis(long baseMillis, int retryNumber) {
            return Math.min(60_000L, baseMillis * retryNumber);
        }
    }
}
