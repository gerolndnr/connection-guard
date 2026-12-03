package com.github.gerolndnr.connectionguard.core.notice;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/** One daemon thread for the notice package's delayed work: writing codes, summarising console bursts. */
final class Notices {
    static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(work -> {
        Thread thread = new Thread(work, "ConnectionGuard-notices");
        thread.setDaemon(true);
        return thread;
    });
    private Notices() { }
}
