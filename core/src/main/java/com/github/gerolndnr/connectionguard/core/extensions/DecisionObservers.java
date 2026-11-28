package com.github.gerolndnr.connectionguard.core.extensions;

import com.github.gerolndnr.connectionguard.api.v1.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Trusted addons receive best-effort observations, outside the login/provider workers. */
public final class DecisionObservers {
    private static final Map<String, Entry> entries = new HashMap<>();
    private static volatile List<Entry> selected = Collections.emptyList();
    /** Built-in observer (the cloud link). Not an addon: no ID, no slot, not selected through config. */
    private static volatile Entry internal;
    /**
     * Built-in experiment (the observe-only connection probe), alongside the cloud link. It counts only while
     * {@code experimentActive} says so, and has its own worker and queue, so it never takes the cloud's place.
     */
    private static volatile Entry experiment;
    private static volatile java.util.function.BooleanSupplier experimentActive = () -> false;
    private static final ThreadPoolExecutor experimentWorker = experimentWorker();
    private static volatile long generation;
    private static volatile ThreadPoolExecutor workers;
    private static final AtomicLong dropped = new AtomicLong(), failed = new AtomicLong(), delivered = new AtomicLong();
    private static final AtomicLong pendingCaptures = new AtomicLong();
    private DecisionObservers() { }
    public static synchronized ObserverRegistration register(String id, DecisionObserver observer) {
        if (id == null || !id.matches("[a-z][a-z0-9-]{0,31}")) throw new IllegalArgumentException("Invalid observer ID (value redacted).");
        Objects.requireNonNull(observer);
        if (entries.containsKey(id)) throw new IllegalArgumentException("Observer ID already registered.");
        if (entries.size() >= 8) throw new IllegalStateException("At most eight observers may register.");
        Entry entry = new Entry(id, observer); entries.put(id, entry); return entry;
    }
    public static synchronized void configure(ObserverSettings settings) {
        validateActivation(settings);
        List<Entry> next = new ArrayList<>();
        for (String id : settings.ids) { Entry entry = entries.get(id); if (entry != null) next.add(entry); }
        if (!next.isEmpty() && (workers == null || workers.isTerminated())) workers = newWorkers();
        generation++; selected = Collections.unmodifiableList(next);
        if (workers != null) clearQueued(workers);
    }
    /** Installs or removes (null) the built-in observer. Shares the bounded best-effort workers. */
    public static synchronized void setInternal(DecisionObserver observer) {
        if (observer != null && workers != null && workers.isShutdown() && !workers.isTerminated())
            throw new IllegalStateException("Previous observer callbacks have not terminated; activation rejected.");
        if (internal != null) internal.close();
        internal = observer == null ? null : new Entry("internal", observer, false);
        if (internal != null && (workers == null || workers.isTerminated())) workers = newWorkers();
        if (workers != null) clearQueued(workers);
        generation++;
    }
    /** Installs or removes (null) the experiment observer; like {@link #setInternal}, outside the addon slots. */
    public static void setExperiment(DecisionObserver observer) { setExperiment(observer, () -> true); }
    /** @param active whether the experiment wants decisions now; while false it costs nothing, not even a capture */
    public static synchronized void setExperiment(DecisionObserver observer, java.util.function.BooleanSupplier active) {
        if (observer != null && workers != null && workers.isShutdown() && !workers.isTerminated())
            throw new IllegalStateException("Previous observer callbacks have not terminated; activation rejected.");
        if (experiment != null) experiment.close();
        experiment = observer == null ? null : new Entry("experiment", observer, false);
        experimentActive = observer == null ? () -> false : active;
        if (experiment != null && (workers == null || workers.isTerminated())) workers = newWorkers();
        if (workers != null) clearQueued(workers);
        generation++;
    }
    private static boolean experimenting() {
        Entry entry = experiment;
        try { return entry != null && experimentActive.getAsBoolean(); } catch (RuntimeException | LinkageError broken) { return false; }
    }
    private static ThreadPoolExecutor experimentWorker() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(256), work -> {
            Thread thread = new Thread(work, "ConnectionGuard-observer-experiment"); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }
    private static ThreadPoolExecutor newWorkers() {
        java.util.concurrent.atomic.AtomicInteger serial = new java.util.concurrent.atomic.AtomicInteger();
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), work -> {
            Thread thread = new Thread(work, "ConnectionGuard-observer-" + serial.incrementAndGet()); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }
    public static boolean isActive() { return !selected.isEmpty() || internal != null || experimenting(); }
    public static synchronized long captureGeneration() { return selected.isEmpty() && internal == null && !experimenting() ? -1 : generation; }
    public static void publish(DecisionObservation observation) {
        publish(observation, captureGeneration());
    }
    public static void publish(DecisionObservation observation, long expectedGeneration) {
        publish(observation, expectedGeneration, null);
    }
    /** The reported name reaches only the built-in observer, never an addon. */
    public static void publish(DecisionObservation observation, long expectedGeneration, String reportedName) {
        ThreadPoolExecutor pool;
        List<Entry> receivers;
        Entry trial;
        long capturedGeneration;
        Entry builtIn;
        synchronized (DecisionObservers.class) {
            pool = workers; capturedGeneration = generation; builtIn = internal;
            trial = experimenting() ? experiment : null;
            if (internal == null) receivers = selected;
            else { receivers = new ArrayList<>(selected); receivers.add(internal); }
        }
        if (expectedGeneration != capturedGeneration) return;
        if (trial != null) {
            try {
                experimentWorker.execute(() -> {
                    if (!trial.registered || capturedGeneration != generation) return;
                    try { trial.callback.onDecision(observation); delivered.incrementAndGet(); }
                    catch (Exception | LinkageError | AssertionError invalid) { failed.incrementAndGet(); }
                });
            } catch (RejectedExecutionException full) { dropped.incrementAndGet(); }
        }
        if (pool == null || receivers.isEmpty()) return;
        for (Entry entry : receivers) {
            try {
                pool.execute(() -> {
                    if (!entry.registered || capturedGeneration != generation) return;
                    try {
                        if (entry == builtIn && entry.callback instanceof NamedDecisionObserver)
                            ((NamedDecisionObserver) entry.callback).onDecision(observation, reportedName);
                        else entry.callback.onDecision(observation);
                        delivered.incrementAndGet();
                    }
                    catch (Exception | LinkageError | AssertionError invalid) { failed.incrementAndGet(); }
                });
            } catch (RejectedExecutionException full) { dropped.incrementAndGet(); }
        }
    }
    /** Build best-effort reports on the observer workers, after the admission result is fixed. */
    static void deferCapture(Runnable build) {
        ThreadPoolExecutor pool;
        synchronized(DecisionObservers.class){
            if(workers==null || workers.isTerminated())workers=newWorkers();
            pool=workers;pendingCaptures.incrementAndGet();
        }
        CaptureTask task=new CaptureTask(build);
        try{pool.execute(task);}
        catch(RejectedExecutionException pressure){task.discard();}
    }
    public static long pendingCaptures(){return pendingCaptures.get();}
    private static final class CaptureTask implements Runnable {
        final Runnable build;final java.util.concurrent.atomic.AtomicBoolean settled=new java.util.concurrent.atomic.AtomicBoolean();
        CaptureTask(Runnable build){this.build=build;}
        private void settle(){if(settled.compareAndSet(false,true))pendingCaptures.decrementAndGet();}
        void discard(){settle();dropped.incrementAndGet();}
        @Override public void run(){try{build.run();}catch(RuntimeException | LinkageError | AssertionError invalid){failed.incrementAndGet();}finally{settle();}}
    }
    private static void clearQueued(ThreadPoolExecutor pool){
        for(Runnable queued:new ArrayList<>(pool.getQueue()))if(pool.remove(queued) && queued instanceof CaptureTask)((CaptureTask)queued).discard();
    }
    public static long dropped() { return dropped.get(); }
    public static long failed() { return failed.get(); }
    static void recordFailure() { failed.incrementAndGet(); }
    public static long delivered() { return delivered.get(); }
    public static synchronized void validateActivation(ObserverSettings settings) {
        if (!settings.ids.isEmpty() && workers != null && workers.isShutdown() && !workers.isTerminated())
            throw new IllegalStateException("Previous observer callbacks have not terminated; activation rejected.");
    }
    public static synchronized void closeAll() {
        generation++; selected = Collections.emptyList(); internal = null; experiment = null; experimentActive = () -> false;
        for (Entry entry : new ArrayList<>(entries.values())) entry.close();
        if (workers != null) clearQueued(workers);
    }
    public static synchronized void shutdown() {
        closeAll();
        if (workers != null) for(Runnable queued:workers.shutdownNow())if(queued instanceof CaptureTask)((CaptureTask)queued).discard();
        // Retain the executor: config reload cannot create pools around callbacks ignoring interruption.
    }
    public static synchronized String describe() {
        return "observers selected=" + selected.size() + " registered=" + entries.size()
                + " queued=" + (workers == null ? 0 : workers.getQueue().size()) + " delivered=" + delivered()
                + " dropped=" + dropped() + " failed=" + failed();
    }
    private static final class Entry implements ObserverRegistration {
        private final String id;
        private final DecisionObserver callback;
        private volatile boolean registered = true;
        private final boolean counted;
        private Entry(String id, DecisionObserver callback) { this(id, callback, true); }
        private Entry(String id, DecisionObserver callback, boolean counted) { this.id = id; this.callback = callback; this.counted = counted; }
        @Override public String getId() { return id; }
        @Override public boolean isRegistered() { return registered; }
        @Override public void close() {
            synchronized (DecisionObservers.class) { registered = false; if (counted) entries.remove(id, this); }
        }
    }
}
