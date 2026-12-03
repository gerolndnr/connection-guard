package com.github.gerolndnr.connectionguard.core.notice;

import java.util.concurrent.atomic.AtomicLong;

/** Counts since start for /cg stats: logins checked and logins from hosting addresses that were let in. Nothing per player. */
public final class LoginTally {
    private static final AtomicLong CHECKED = new AtomicLong(), HOSTING = new AtomicLong();
    private static volatile long since = System.currentTimeMillis();
    private LoginTally() { }

    public static void checked() { CHECKED.incrementAndGet(); }
    /** Only hosting providers found something; nothing refuses on that by default. */
    public static void hosting() { HOSTING.incrementAndGet(); }
    public static long checkedCount() { return CHECKED.get(); }
    public static long hostingCount() { return HOSTING.get(); }
    public static long since() { return since; }

    /** Tests. */
    static void reset() { CHECKED.set(0); HOSTING.set(0); since = System.currentTimeMillis(); }
}
