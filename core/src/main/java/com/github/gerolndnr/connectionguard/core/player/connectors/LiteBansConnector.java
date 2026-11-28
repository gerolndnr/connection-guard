package com.github.gerolndnr.connectionguard.core.player.connectors;

import com.github.gerolndnr.connectionguard.api.v1.PunishmentRecord;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.github.gerolndnr.connectionguard.core.player.PunishmentFeeds;

/**
 * LiteBans through its public API (litebans.api.Events, MIT): one listener, the same on Spigot, BungeeCord and
 * Velocity. Read-only; entries are read through their public getters and only type, times, IP-ban flag and the
 * category of the reason are kept.
 */
public final class LiteBansConnector {
    public static final String SOURCE = "litebans";
    private static final long[] RETRIES = {2, 10, 30, 120};
    private static Object listener;
    private static java.util.concurrent.ScheduledExecutorService retries;

    private LiteBansConnector() { }

    /** Starts listening; false while LiteBans is missing or its API is not ready yet (call again later). */
    public static synchronized boolean start(ClassLoader liteBans) {
        if (listener != null) return true;
        try { Class.forName("litebans.api.Events", false, liteBans); }
        catch (ClassNotFoundException | LinkageError absent) { return false; }
        try {
            listener = Hook.register();
            PlayerIntelUploads.connected(SOURCE);
            return true;
        } catch (RuntimeException | LinkageError notReady) { return false; }
    }

    /**
     * Starts now or, while LiteBans is still starting, a few more times within two minutes; the platform calls it once
     * the LiteBans plugin is known to be installed.
     */
    public static synchronized void startSoon(ClassLoader liteBans) {
        if (start(liteBans) || retries != null) return;
        retries = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "ConnectionGuard-litebans"); thread.setDaemon(true); return thread;
        });
        for (long seconds : RETRIES) retries.schedule(() -> {
            synchronized (LiteBansConnector.class) { if (start(liteBans) && retries != null) { retries.shutdown(); retries = null; } }
        }, seconds, java.util.concurrent.TimeUnit.SECONDS);
    }

    public static synchronized void stop() {
        if (retries != null) { retries.shutdownNow(); retries = null; }
        if (listener == null) return;
        try { Hook.unregister(listener); } catch (RuntimeException | LinkageError gone) { /* LiteBans already stopped */ }
        listener = null;
        PlayerIntelUploads.disconnected(SOURCE);
    }

    /** LiteBans table for each entry type, as in its web interface and database. */
    static String table(String type) {
        if (type == null) return null;
        switch (type) {
            case "ban": return "bans";
            case "mute": return "mutes";
            case "warn": return "warnings";
            case "kick": return "kicks";
            default: return null;
        }
    }

    /** Called by the listener for LiteBans#entryAdded; public for tests. */
    public static boolean added(Object entry) {
        if (!PunishmentFeeds.collecting()) return false;
        String type = Reflect.text(entry, "getType");
        String table = table(type);
        long id = Reflect.number(entry, "getId", -1);
        if (table == null || id < 0) return false;
        PunishmentRecord.Type kind = type.equals("ban") ? PunishmentRecord.Type.BAN : type.equals("mute") ? PunishmentRecord.Type.MUTE
                : type.equals("warn") ? PunishmentRecord.Type.WARN : PunishmentRecord.Type.KICK;
        long end = Reflect.number(entry, "getDateEnd", 0);
        boolean permanent = Reflect.flag(entry, "isPermanent") || end <= 0;
        return PunishmentFeeds.issued(SOURCE, table + ":" + id, PunishmentFeeds.uuid(Reflect.call(entry, "getUuid")), kind,
                Reflect.text(entry, "getReason"), Reflect.number(entry, "getDateStart", 0), permanent || kind == PunishmentRecord.Type.KICK ? 0 : end,
                Reflect.flag(entry, "isIpban"));
    }

    /** Called by the listener for LiteBans#entryRemoved; public for tests. */
    public static boolean removed(Object entry, long now) {
        String table = table(Reflect.text(entry, "getType"));
        long id = Reflect.number(entry, "getId", -1);
        long end = Reflect.number(entry, "getDateEnd", 0);
        // A punishment that simply ran out was not lifted early.
        if (table == null || id < 0 || !Reflect.flag(entry, "isPermanent") && end > 0 && end <= now) return false;
        return PunishmentFeeds.revoked(SOURCE, table + ":" + id, now);
    }

    /** Compiled against the API stand-ins; loaded only once LiteBans' classes are known to be there. */
    private static final class Hook extends litebans.api.Events.Listener {
        static Object register() { Hook hook = new Hook(); litebans.api.Events.get().register(hook); return hook; }
        static void unregister(Object hook) { litebans.api.Events.get().unregister((Hook) hook); }
        @Override public void entryAdded(litebans.api.Entry entry) {
            try { added(entry); } catch (RuntimeException | LinkageError ignored) { /* never disturb LiteBans */ }
        }
        @Override public void entryRemoved(litebans.api.Entry entry) {
            try { removed(entry, System.currentTimeMillis()); } catch (RuntimeException | LinkageError ignored) { /* never disturb LiteBans */ }
        }
    }
}
