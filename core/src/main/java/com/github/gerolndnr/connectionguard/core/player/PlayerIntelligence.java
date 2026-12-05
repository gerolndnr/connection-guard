package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.cloud.IntelCloudPlayerSource;
import com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Player Intelligence, the third module next to VPN and Geo detection. Once Connection Guard admitted a login whose
 * account this server verified, the player's report is asked from Intel Cloud right away (batched for 250 ms), so it is
 * usually there when the player has joined; staff are then told about flags such as a ban in force on other networks.
 * Sections still being fetched are asked again after the delay Intel Cloud names, and new flags are announced then.
 * <p>
 * It never denies, kicks, delays or changes a login decision, runs on its own workers, and nothing in a report feeds
 * rules. It works only for servers linked to Connection Guard Cloud: an unlinked server never sends a UUID.
 */
public final class PlayerIntelligence {
    public static final String NOTIFY_PERMISSION = "connectionguard.notify.player-intel";
    /** Identities whose UUID this server verified with Mojang, or got from a proxy it verified. */
    public static final Set<DecisionObservation.IdentityTrust> TRUSTED = Collections.unmodifiableSet(EnumSet.of(
            DecisionObservation.IdentityTrust.AUTHENTICATED, DecisionObservation.IdentityTrust.PLATFORM_ONLINE,
            DecisionObservation.IdentityTrust.VERIFIED_FORWARDING));
    static final long ADMISSION_WINDOW_MILLIS = TimeUnit.SECONDS.toMillis(60);
    static final long NOTIFY_INTERVAL_MILLIS = TimeUnit.MINUTES.toMillis(10);
    static final int BATCH_MAX = 100, FOLLOW_UPS = 2, SHOWN_FLAGS = 3;
    static volatile long batchDelayMillis = 250;
    private static final int QUEUE = 64, CACHE_MAX = 10000, NAMES_MAX = 2048, ADMITTED_MAX = 4096;

    /** Platform delivery to online players holding {@code permission}; must not block. Text uses '&' colour codes. */
    public interface Notifier { void staff(com.github.gerolndnr.connectionguard.core.notice.ChatLine line, String permission); }

    private static volatile Runtime runtime;
    private static volatile Notifier notifier;
    private static final Map<String, UUID> RECENT = Collections.synchronizedMap(new LinkedHashMap<String, UUID>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, UUID> eldest) { return size() > NAMES_MAX; }
    });

    private PlayerIntelligence() { }

    public static void setNotifier(Notifier next) { notifier = next; }

    public static synchronized void configure(PlayerIntelSettings settings) {
        Runtime current = runtime;
        if (settings.enabled && current != null && current.signature.equals(settings.signature())) { current.settings = settings; return; }
        configure(settings, settings.enabled ? new IntelCloudPlayerSource() : null);
    }
    static synchronized void configure(PlayerIntelSettings settings, PlayerIntelSource source) {
        Runtime current = runtime;
        if (!settings.enabled || source == null) { runtime = null; if (current != null) current.close(); if (source != null) source.close(); return; }
        runtime = new Runtime(settings, source);
        if (current != null) current.close();
    }
    public static synchronized void shutdown() {
        Runtime current = runtime; runtime = null;
        if (current != null) current.close();
        RECENT.clear();
    }

    public static boolean enabled() { return runtime != null; }

    /** Enabled and this server is linked, so a lookup can be sent. */
    public static boolean ready() { Runtime current = runtime; return current != null && current.source.ready(); }

    /** A premium Java account this server verified: a trusted identity and a version-4 UUID. */
    public static boolean checkable(DecisionObservation.IdentityTrust trust, UUID uuid) {
        return trust != null && TRUSTED.contains(trust) && uuid != null && uuid.version() == 4;
    }

    /**
     * From the built-in cloud observer after a login decision (never on a login thread). An admitted, verified login is
     * remembered for the join and its report fetched at once.
     */
    public static void decided(DecisionObservation observation) {
        Runtime current = runtime;
        if (current == null || observation == null || observation.getOutcome() == DecisionObservation.Outcome.DENY) return;
        UUID uuid = observation.getTrustedUuid().orElse(null);
        if (!checkable(observation.getIdentityTrust(), uuid)) return;
        current.admitted(uuid);
    }

    /** Called by the platform once the player has joined. Returns at once; any warning arrives later. */
    public static void joined(UUID uuid, String name) {
        if (uuid == null) return;
        if (validName(name)) RECENT.put(name.toLowerCase(Locale.ROOT), uuid);
        Runtime current = runtime;
        if (current != null) current.joined(uuid, name);
    }

    /** For /cg player: the full report with lists. Fails with a {@link PlayerIntelUnavailable} kind. */
    public static CompletableFuture<PlayerReport> lookupFull(UUID uuid) {
        Runtime current = runtime;
        if (current == null) return failed(PlayerIntelUnavailable.Kind.UNAVAILABLE);
        return current.full(uuid);
    }

    /** UUID of a player who joined since the last restart, by name. */
    public static Optional<UUID> recent(String name) { return name == null ? Optional.empty() : Optional.ofNullable(RECENT.get(name.toLowerCase(Locale.ROOT))); }

    public static PlayerIntelSettings settings() { Runtime current = runtime; return current == null ? null : current.settings; }

    public static String describe() {
        Runtime current = runtime;
        if (current == null) return "Player Intelligence: off (behavior.player-intelligence.enabled: false)";
        PlayerIntelSettings s = current.settings;
        long now = System.currentTimeMillis();
        PlayerIntelUnavailable.Kind paused = current.pausedKind;
        return "Player Intelligence: Intel Cloud, " + (current.source.ready() ? "linked" : "waiting for the cloud link (nothing is sent before)")
                + " notify=" + (s.notifyStaff ? "staff+console" : "console") + " from=" + s.notifySeverity.id() + " cache=" + s.cacheMinutes + "min"
                + " lookups=" + current.lookups.get() + " players=" + current.players.get() + " cacheHits=" + current.cacheHits.get()
                + " warnings=" + current.warnings.get() + " followUps=" + current.followUps.get() + " unverified=" + current.unverified.get()
                + " skipped=" + current.skipped.get() + " failures=" + current.failures.get()
                + (current.lastFailure == null ? "" : " lastFailure=" + current.lastFailure.id())
                + (paused != null && now < current.pausedUntil ? " paused=" + paused.id() + " for " + ((current.pausedUntil - now + 999) / 1000) + "s" : "");
    }

    /** The staff line for these flags, or null when there are none. */
    /** The whole warning in section signs, for the console: who and every shown flag. */
    static String message(String name, UUID uuid, List<PlayerFlag> flags) {
        if (flags.isEmpty()) return null;
        return template(ConnectionGuard.getMessages(), name, uuid, flags, SHOWN_FLAGS, Integer.MAX_VALUE);
    }

    /**
     * The staff line: the shield, who and as many flags as fit the chat ("(+2)" for the rest, the first shortened with
     * "…" if it alone is too long), and the Details button. The hover lists every flag.
     */
    static ChatLine line(String name, UUID uuid, List<PlayerFlag> flags) { return line(ConnectionGuard.getMessages(), name, uuid, flags); }

    static ChatLine line(MessageCatalog messages, String name, UUID uuid, List<PlayerFlag> flags) {
        if (flags.isEmpty()) return null;
        String player = validName(name) ? name : uuid.toString(), command = "cg player " + player;
        StringBuilder hover = new StringBuilder();
        for (PlayerFlag flag : flags) hover.append(Lines.clean(flag.text)).append('\n');
        hover.append(messages.text("notify.details-hover", player));
        ChatLine.Builder probe = ChatLine.builder().mark().text("").run(messages.getString("notify.details"), null, command);
        int room = ChatWidth.CHAT - probe.width();
        String text = null;
        for (int shown = Math.min(SHOWN_FLAGS, flags.size()); shown >= 1; shown--) {
            text = template(messages, name, uuid, flags, shown, Integer.MAX_VALUE);
            if (ChatWidth.width(text) <= room) break;
            if (shown == 1) {
                int over = ChatWidth.width(text) - room;
                text = template(messages, name, uuid, flags, 1, Math.max(0, ChatWidth.width(Lines.clean(flags.get(0).text)) - over));
            }
        }
        return ChatLine.builder().mark().text(text, hover.toString(), command)
                .run(messages.getString("notify.details"), messages.text("notify.details-hover", player), command).build();
    }

    /** The operator's template with the first {@code shown} flags, the first at most {@code firstWidth} pixels wide. */
    private static String template(MessageCatalog messages, String name, UUID uuid, List<PlayerFlag> flags, int shown, int firstWidth) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(shown, flags.size()); i++) {
            if (i > 0) out.append("&7; ");
            String text = Lines.clean(flags.get(i).text);
            out.append(flags.get(i).severity == PlayerFlag.Severity.WARNING ? "&c" : "&e").append(i == 0 ? ChatWidth.fit(text, firstWidth) : text);
        }
        if (flags.size() > shown) out.append(" &7(+").append(flags.size() - shown).append(')');
        String player = validName(name) ? name : uuid.toString();
        return Lines.legacy(messages.getString("messages.player-intel-notify").replace("%NAME%", player).replace("%FLAGS%", out.toString()));
    }

    static boolean validName(String name) { return name != null && name.matches("[A-Za-z0-9_]{1,16}"); }

    private static <T> CompletableFuture<T> failed(PlayerIntelUnavailable.Kind kind) {
        CompletableFuture<T> off = new CompletableFuture<>();
        off.completeExceptionally(new PlayerIntelUnavailable(kind, 0));
        return off;
    }

    static Runtime runtimeForTest() { return runtime; }

    static final class Runtime {
        final String signature;
        final PlayerIntelSource source;
        volatile PlayerIntelSettings settings;
        final ThreadPoolExecutor workers;
        final ScheduledThreadPoolExecutor timer;
        final ConcurrentHashMap<UUID, PlayerReport> cache = new ConcurrentHashMap<>();
        final ConcurrentHashMap<UUID, CompletableFuture<PlayerReport>> inflight = new ConcurrentHashMap<>();
        /** Verified admissions waiting for their join, with the decision time. */
        final ConcurrentHashMap<UUID, Long> admitted = new ConcurrentHashMap<>();
        /** Flag codes already announced per player in the last ten minutes, so a follow-up only adds what is new. */
        final Map<UUID, Shown> notified = new HashMap<>();
        final AtomicLong lookups = new AtomicLong(), players = new AtomicLong(), cacheHits = new AtomicLong(), warnings = new AtomicLong(),
                followUps = new AtomicLong(), unverified = new AtomicLong(), skipped = new AtomicLong(), failures = new AtomicLong();
        volatile PlayerIntelUnavailable.Kind lastFailure, pausedKind;
        volatile long pausedUntil;
        private final Object batchLock = new Object();
        private Map<UUID, CompletableFuture<PlayerReport>> batch = new LinkedHashMap<>();
        private ScheduledFuture<?> flush;
        private volatile boolean closed;

        Runtime(PlayerIntelSettings settings, PlayerIntelSource source) {
            this.settings = settings; this.source = source; this.signature = settings.signature();
            workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(QUEUE), task -> {
                Thread thread = new Thread(task, "ConnectionGuard Player Intelligence"); thread.setDaemon(true); return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
            timer = new ScheduledThreadPoolExecutor(1, task -> {
                Thread thread = new Thread(task, "ConnectionGuard Player Intelligence timer"); thread.setDaemon(true); return thread;
            });
            timer.setRemoveOnCancelPolicy(true);
        }

        void admitted(UUID uuid) {
            long now = System.currentTimeMillis();
            if (admitted.size() >= ADMITTED_MAX) admitted.values().removeIf(at -> now - at > ADMISSION_WINDOW_MILLIS);
            if (admitted.size() >= ADMITTED_MAX) { skipped.incrementAndGet(); return; }
            admitted.put(uuid, now);
            // Unlinked: nothing leaves the server. The admission is still remembered in case the link arrives meanwhile.
            if (linked()) report(uuid);
        }

        /** The server is linked; when it is not (any more), reports from the link are dropped. */
        boolean linked() {
            if (source.ready()) return true;
            if (!cache.isEmpty()) cache.clear();
            return false;
        }

        void joined(UUID uuid, String name) {
            Long at = admitted.remove(uuid);
            if (at == null || System.currentTimeMillis() - at > ADMISSION_WINDOW_MILLIS) { unverified.incrementAndGet(); return; }
            if (!linked()) return;
            report(uuid).whenComplete((report, error) -> { if (report != null) announce(name, report, 0); });
        }

        private void announce(String name, PlayerReport report, int round) {
            notify(name, report);
            if (!report.pending() || report.retryIn < 1 || round >= FOLLOW_UPS || closed) return;
            try {
                timer.schedule(() -> {
                    followUps.incrementAndGet();
                    report(report.uuid).whenComplete((next, error) -> { if (next != null) announce(name, next, round + 1); });
                }, report.retryIn, TimeUnit.SECONDS);
            } catch (RejectedExecutionException stopped) { /* reloaded or shut down */ }
        }

        CompletableFuture<PlayerReport> report(UUID uuid) {
            PlayerReport cached = cache.get(uuid);
            if (cached != null && fresh(cached, System.currentTimeMillis())) { cacheHits.incrementAndGet(); return CompletableFuture.completedFuture(cached); }
            CompletableFuture<PlayerReport> created = new CompletableFuture<>();
            CompletableFuture<PlayerReport> running = inflight.putIfAbsent(uuid, created);
            if (running != null) return running;
            created.whenComplete((value, error) -> inflight.remove(uuid, created));
            synchronized (batchLock) {
                batch.put(uuid, created);
                if (batch.size() >= BATCH_MAX) flushLocked();
                else if (flush == null) {
                    try { flush = timer.schedule(() -> { synchronized (batchLock) { flushLocked(); } }, batchDelayMillis, TimeUnit.MILLISECONDS); }
                    catch (RejectedExecutionException stopped) { flushLocked(); }
                }
            }
            return created;
        }

        /** A report with pending sections is only reused until Intel Cloud said it is worth asking again. */
        boolean fresh(PlayerReport report, long now) {
            long life = TimeUnit.MINUTES.toMillis(settings.cacheMinutes);
            if (report.pending() && report.retryIn > 0) life = Math.min(life, TimeUnit.SECONDS.toMillis(report.retryIn));
            return now - report.receivedAt < life;
        }

        private void flushLocked() {
            if (flush != null) { flush.cancel(false); flush = null; }
            if (batch.isEmpty()) return;
            Map<UUID, CompletableFuture<PlayerReport>> taken = batch;
            batch = new LinkedHashMap<>();
            try { workers.execute(() -> fetch(taken)); }
            catch (RejectedExecutionException full) {
                skipped.addAndGet(taken.size());
                fail(taken, new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.OVERLOADED, 0));
            }
        }

        private void fetch(Map<UUID, CompletableFuture<PlayerReport>> taken) {
            long now = System.currentTimeMillis();
            PlayerIntelUnavailable.Kind paused = pausedKind;
            if (paused != null && now < pausedUntil) { fail(taken, new PlayerIntelUnavailable(paused, pausedUntil - now)); return; }
            lookups.incrementAndGet(); players.addAndGet(taken.size());
            try {
                PlayerIntelSource.Result result = source.lookup(new ArrayList<>(taken.keySet()), false);
                pausedKind = null;
                Map<UUID, PlayerReport> byId = new HashMap<>();
                for (PlayerReport report : result.players) byId.put(report.uuid, report);
                if (cache.size() + byId.size() > CACHE_MAX) prune();
                for (Map.Entry<UUID, CompletableFuture<PlayerReport>> entry : taken.entrySet()) {
                    PlayerReport report = byId.get(entry.getKey());
                    if (report == null) { entry.getValue().completeExceptionally(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.FAILED, 0)); continue; }
                    cache.put(report.uuid, report);
                    entry.getValue().complete(report);
                }
            } catch (PlayerIntelUnavailable unavailable) {
                recordFailure(unavailable);
                fail(taken, unavailable);
            } catch (RuntimeException failure) {
                recordFailure(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.FAILED, 0));
                fail(taken, new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.FAILED, 0));
            }
        }

        CompletableFuture<PlayerReport> full(UUID uuid) {
            if (!linked()) return failed(PlayerIntelUnavailable.Kind.NOT_LINKED);
            long now = System.currentTimeMillis();
            // Staff asking on purpose skips a pause for a missing agreement or link (it may have just been fixed), not a rate limit.
            if (pausedKind == PlayerIntelUnavailable.Kind.RATE_LIMITED && now < pausedUntil) return failed(PlayerIntelUnavailable.Kind.RATE_LIMITED);
            CompletableFuture<PlayerReport> done = new CompletableFuture<>();
            try {
                workers.execute(() -> {
                    try {
                        lookups.incrementAndGet(); players.incrementAndGet();
                        PlayerIntelSource.Result result = source.lookup(Collections.singletonList(uuid), true);
                        pausedKind = null;
                        for (PlayerReport report : result.players)
                            if (report.uuid.equals(uuid)) { cache.put(uuid, report); done.complete(report); return; }
                        done.completeExceptionally(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.FAILED, 0));
                    } catch (PlayerIntelUnavailable unavailable) { recordFailure(unavailable); done.completeExceptionally(unavailable); }
                    catch (RuntimeException failure) { recordFailure(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.FAILED, 0)); done.completeExceptionally(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.FAILED, 0)); }
                });
            } catch (RejectedExecutionException full) { return failed(PlayerIntelUnavailable.Kind.OVERLOADED); }
            return done;
        }

        private void recordFailure(PlayerIntelUnavailable unavailable) {
            failures.incrementAndGet(); lastFailure = unavailable.kind;
            if (unavailable.kind == PlayerIntelUnavailable.Kind.NOT_LINKED) { cache.clear(); admitted.clear(); }
            long pause = unavailable.retryAfterMillis;
            if (unavailable.kind == PlayerIntelUnavailable.Kind.FAILED) pause = Math.max(pause, 5000);
            if (pause > 0) { pausedUntil = System.currentTimeMillis() + Math.min(pause, TimeUnit.DAYS.toMillis(1)); pausedKind = unavailable.kind; }
        }

        private static void fail(Map<UUID, CompletableFuture<PlayerReport>> taken, PlayerIntelUnavailable error) {
            for (CompletableFuture<PlayerReport> future : taken.values()) future.completeExceptionally(error);
        }

        private void prune() {
            long now = System.currentTimeMillis();
            cache.values().removeIf(report -> !fresh(report, now));
            if (cache.size() >= CACHE_MAX) cache.clear();
        }

        void notify(String name, PlayerReport report) {
            PlayerIntelSettings current = settings;
            List<PlayerFlag> due = report.flagsAtLeast(current.notifySeverity);
            if (due.isEmpty()) return;
            long now = System.currentTimeMillis();
            synchronized (notified) {
                if (notified.size() > CACHE_MAX) notified.values().removeIf(shown -> now - shown.at >= NOTIFY_INTERVAL_MILLIS);
                Shown last = notified.get(report.uuid);
                Set<String> codes = new HashSet<>();
                if (last != null && now - last.at < NOTIFY_INTERVAL_MILLIS) {
                    codes.addAll(last.codes);
                    due.removeIf(flag -> last.codes.contains(flag.code));
                    if (due.isEmpty()) return;
                }
                for (PlayerFlag flag : due) codes.add(flag.code);
                notified.put(report.uuid, new Shown(last != null && now - last.at < NOTIFY_INTERVAL_MILLIS ? last.at : now, codes));
            }
            String text = message(name, report.uuid, due);
            warnings.incrementAndGet();
            Logger logger = ConnectionGuard.getLogger();
            if (logger != null) logger.info(Lines.plain(text));
            Notifier target = notifier;
            if (current.notifyStaff && target != null) {
                try { target.staff(line(name, report.uuid, due), NOTIFY_PERMISSION); }
                catch (RuntimeException failure) { PluginErrorReports.record(failure, PluginErrorReports.Context.OTHER); }
            }
        }

        void close() {
            closed = true;
            timer.shutdownNow(); workers.shutdownNow();
            synchronized (batchLock) { fail(batch, new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.UNAVAILABLE, 0)); batch = new LinkedHashMap<>(); }
            for (CompletableFuture<PlayerReport> running : inflight.values()) running.completeExceptionally(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.UNAVAILABLE, 0));
            source.close();
        }
    }

    private static final class Shown {
        final long at;
        final Set<String> codes;
        Shown(long at, Set<String> codes) { this.at = at; this.codes = codes; }
    }
}
