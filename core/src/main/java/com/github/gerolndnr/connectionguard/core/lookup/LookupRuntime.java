package com.github.gerolndnr.connectionguard.core.lookup;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** One bounded transport pool and timer per plugin, with retirement tied to real work. */
public final class LookupRuntime implements AutoCloseable {
    private final ThreadPoolExecutor executor;
    private final ScheduledThreadPoolExecutor timer;
    private final LookupSettings settings;
    private final Set<Job<?>> jobs = new HashSet<>();
    private final Set<Deadline> deadlines = new HashSet<>();
    /**
     * Work that found every worker busy and the queue full. A join wave reaches the plugin in clumps (Paper releases
     * its pre-login threads together after a stall), so a few hundred logins can submit within a millisecond although
     * the workers clear them in about a second. Their work waits here in order instead of failing at once, which used
     * to admit those players unchecked with most of their login deadline left. A job moves to the pool as soon as the
     * queue has room; one whose caller stopped waiting is dropped unsent. Bounded by twice lookup.max-inflight.
     */
    private final ArrayDeque<Job<?>> waiting = new ArrayDeque<>();
    private final int waitingCapacity;
    private boolean closed;
    public LookupRuntime(LookupSettings settings) {
        this.settings = settings;
        this.waitingCapacity = 2 * settings.maxInflight;
        AtomicInteger counter = new AtomicInteger();
        ThreadFactory workers = task -> {
            Thread thread = new Thread(task, "ConnectionGuard-lookup-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        executor = new ThreadPoolExecutor(settings.workers, settings.workers, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(settings.queueCapacity), workers, new ThreadPoolExecutor.AbortPolicy());
        timer = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "ConnectionGuard-deadlines");
            thread.setDaemon(true);
            return thread;
        });
        timer.setRemoveOnCancelPolicy(true);
    }
    public synchronized <T> CompletableFuture<T> submit(Supplier<T> supplier) {
        Job<T> job = new Job<>(supplier);
        if (closed) { job.result.completeExceptionally(new LookupException(FailureReason.CANCELLED)); return job.result; }
        jobs.add(job);
        drain();
        if (waiting.isEmpty() && offer(job)) return job.result;
        if (waiting.size() >= waitingCapacity) prune();
        if (waiting.size() >= waitingCapacity) {
            jobs.remove(job); job.result.completeExceptionally(new LookupException(FailureReason.OVERLOADED));
        } else waiting.addLast(job);
        return job.result;
    }
    private boolean offer(Job<?> job) {
        try { executor.execute(job); return true; }
        catch (RejectedExecutionException full) { return false; }
    }
    /** Moves waiting work to the pool, oldest first, while the queue has room. Caller holds this monitor. */
    private void drain() {
        for (Job<?> next; !closed && (next = waiting.peekFirst()) != null; ) {
            if (next.result.isDone()) { waiting.pollFirst(); jobs.remove(next); continue; }
            if (!offer(next)) return;
            waiting.pollFirst();
        }
    }
    /** Forgets waiting work whose caller stopped waiting. Caller holds this monitor. */
    private void prune() {
        for (Iterator<Job<?>> it = waiting.iterator(); it.hasNext(); ) {
            Job<?> next = it.next();
            if (next.result.isDone()) { it.remove(); jobs.remove(next); }
        }
    }
    /** Internal deadline callbacks only. Closing preserves their finite deadlines. */
    public synchronized ScheduledFuture<?> schedule(Runnable task, long delayMillis) {
        if (closed) throw new RejectedExecutionException("Lookup runtime is closed.");
        Deadline deadline = new Deadline(task); deadlines.add(deadline);
        try { deadline.future = timer.schedule(deadline, delayMillis, TimeUnit.MILLISECONDS); }
        catch (RejectedExecutionException rejected) { deadlines.remove(deadline); throw rejected; }
        return deadline;
    }
    public LookupSettings getSettings() { return settings; }
    /** Jobs waiting for a worker: the pool's queue and the overflow behind it. */
    public synchronized int getQueueSize() { return executor.getQueue().size() + waiting.size(); }
    public int getActiveWorkers() { return executor.getActiveCount(); }
    public synchronized boolean isOpen() { return !closed; }
    public synchronized boolean isIdle() {
        return jobs.isEmpty() && deadlines.isEmpty() && executor.getActiveCount() == 0 && timer.getActiveCount() == 0;
    }
    /** Atomically prevent late submissions before retiring; never replace a live old pool. */
    public synchronized boolean retireIfIdle() {
        if (closed) return executor.isTerminated() && timer.isTerminated();
        if (!isIdle()) return false;
        closed = true; executor.shutdown(); timer.shutdown(); return true;
    }
    @Override public void close() {
        List<Job<?>> unfinished;
        synchronized (this) {
            if (closed) return;
            closed = true; unfinished = new ArrayList<>(jobs); waiting.clear();
            for (Runnable queued : executor.shutdownNow()) jobs.remove(queued);
            // Delayed permission/lookup deadlines must still settle their owners after shutdown.
            timer.shutdown();
        }
        for (Job<?> job : unfinished) job.result.completeExceptionally(new LookupException(FailureReason.CANCELLED));
    }
    private final class Job<T> implements Runnable {
        private final Supplier<T> supplier;
        private final CompletableFuture<T> result = new CompletableFuture<>();
        private Job(Supplier<T> supplier) { this.supplier = Objects.requireNonNull(supplier); }
        @Override public void run() {
            // Taking this job freed a place in the queue: the oldest waiting job takes it.
            synchronized (LookupRuntime.this) { drain(); }
            try { if (!result.isDone()) result.complete(supplier.get()); }
            catch (RuntimeException | LinkageError | AssertionError failure) { result.completeExceptionally(failure); }
            finally { synchronized (LookupRuntime.this) { jobs.remove(this); drain(); } }
        }
    }
    private final class Deadline implements Runnable, ScheduledFuture<Object> {
        private final Runnable task;
        private ScheduledFuture<?> future;
        private boolean running;
        private Deadline(Runnable task) { this.task = Objects.requireNonNull(task); }
        @Override public void run() {
            synchronized (LookupRuntime.this) { if (!deadlines.contains(this)) return; running = true; }
            try { task.run(); }
            finally { synchronized (LookupRuntime.this) { running = false; deadlines.remove(this); } }
        }
        @Override public boolean cancel(boolean interrupt) {
            synchronized (LookupRuntime.this) {
                boolean cancelled = future.cancel(interrupt);
                if (cancelled && !running) deadlines.remove(this);
                return cancelled;
            }
        }
        @Override public long getDelay(TimeUnit unit) { return future.getDelay(unit); }
        @Override public int compareTo(Delayed other) { return future.compareTo(other); }
        @Override public boolean isCancelled() { return future.isCancelled(); }
        @Override public boolean isDone() { return future.isDone(); }
        @Override public Object get() throws InterruptedException, ExecutionException { return future.get(); }
        @Override public Object get(long timeout, TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException { return future.get(timeout, unit); }
    }
}
