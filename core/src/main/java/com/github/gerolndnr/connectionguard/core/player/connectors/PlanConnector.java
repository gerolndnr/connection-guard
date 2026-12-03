package com.github.gerolndnr.connectionguard.core.player.connectors;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Playtime from Plan Player Analytics (its Query API) for Player Intelligence: minutes per UTC day of the verified
 * players whose login Connection Guard recorded that day. Read-only, on its own thread, and only while Intel Cloud takes
 * {@code playtime}; nothing of Plan is compiled in or bundled.
 *
 * <p>Plan stores sessions only on game servers. On a proxy a day is the sum over every server in Plan's database, which
 * is the network's playtime; on a game server it is that server's own sessions. Plan stores a session when it ends, so
 * each day is reported three times (just after midnight UTC, at noon and the next midnight). Intel Cloud keeps the
 * highest value per player, network and day: reporting again only raises it, and a proxy and a game server that both
 * report never count a day twice.
 */
public final class PlanConnector {
    public static final String SOURCE = "plan";
    static final long DAY = TimeUnit.DAYS.toMillis(1);
    /** When a finished day is reported, counted from its end. */
    static final long[] REPORT_AFTER = {TimeUnit.MINUTES.toMillis(20), TimeUnit.HOURS.toMillis(12), DAY + TimeUnit.MINUTES.toMillis(20)};
    static final int PLAYERS_PER_DAY = 50_000;
    private static final long[] RETRIES = {5, 30, 120, 600};
    /** Public for tests, like the hooks below. */
    public static volatile LongSupplier clock = System::currentTimeMillis;
    /** Between two players, so a large day does not load Plan's database at once. */
    public static volatile long pauseMillis = 20;

    /** What Plan answers; the reflective one below, or a stand-in in tests. */
    public interface Playtime {
        /** The Plan servers this install reports for: every server on a proxy, this server elsewhere. */
        Collection<UUID> servers() throws Exception;
        /** Milliseconds the player played on the server between the two times. */
        long millis(UUID player, UUID server, long after, long before) throws Exception;
    }

    private static Playtime playtime;
    private static ScheduledExecutorService worker, retries;
    private static final Map<Long, LinkedHashSet<UUID>> SEEN = new TreeMap<>();
    private static final Map<Long, Integer> ROUNDS = new HashMap<>();
    private static long reported, failures;

    private PlanConnector() { }

    /** Starts now or, while Plan is still enabling, a few more times within ten minutes. */
    public static synchronized void startSoon(ClassLoader plan, boolean proxy) {
        if (start(plan, proxy) || retries != null) return;
        retries = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "ConnectionGuard-plan"); thread.setDaemon(true); return thread;
        });
        for (long seconds : RETRIES) retries.schedule(() -> {
            synchronized (PlanConnector.class) { if (start(plan, proxy) && retries != null) { retries.shutdown(); retries = null; } }
        }, seconds, TimeUnit.SECONDS);
    }

    /** False while Plan is missing, has no Query API or has not enabled yet. */
    public static synchronized boolean start(ClassLoader plan, boolean proxy) {
        if (playtime != null) return true;
        Playtime found;
        try { found = reflective(plan, proxy); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return false; }
        start(found);
        return true;
    }

    public static synchronized void start(Playtime source) {
        playtime = source;
        worker = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "ConnectionGuard-plan-playtime"); thread.setDaemon(true); return thread;
        });
        worker.scheduleWithFixedDelay(PlanConnector::tickSafely, 1, 15, TimeUnit.MINUTES);
        PlayerIntelUploads.connected(SOURCE);
    }

    public static synchronized void stop() {
        if (retries != null) { retries.shutdownNow(); retries = null; }
        if (worker != null) { worker.shutdownNow(); worker = null; }
        if (playtime != null) PlayerIntelUploads.disconnected(SOURCE);
        playtime = null;
        SEEN.clear(); ROUNDS.clear();
    }

    /** A verified player's login was recorded for Intel Cloud; their playtime that day is reported later. */
    public static void observed(UUID player, long at) {
        if (player == null || !PlayerIntelUploads.collecting("playtime")) return;
        synchronized (PlanConnector.class) {
            if (playtime == null) return;
            LinkedHashSet<UUID> day = SEEN.computeIfAbsent(Math.floorDiv(at, DAY) * DAY, d -> new LinkedHashSet<>());
            if (day.size() < PLAYERS_PER_DAY) day.add(player);
        }
    }

    private static void tickSafely() {
        try { tick(); } catch (RuntimeException | LinkageError failure) { synchronized (PlanConnector.class) { failures++; } }
    }

    /** Reports every finished day whose next report time has come; runs every 15 minutes. */
    public static void tick() {
        long now = clock.getAsLong();
        List<Map.Entry<Long, List<UUID>>> due = new ArrayList<>();
        Playtime source;
        synchronized (PlanConnector.class) {
            source = playtime;
            if (source == null) return;
            for (Iterator<Map.Entry<Long, LinkedHashSet<UUID>>> it = SEEN.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Long, LinkedHashSet<UUID>> day = it.next();
                long end = day.getKey() + DAY;
                int done = ROUNDS.getOrDefault(day.getKey(), 0), passed = 0;
                while (passed < REPORT_AFTER.length && now >= end + REPORT_AFTER[passed]) passed++;
                if (passed > done) { due.add(new AbstractMap.SimpleEntry<>(day.getKey(), new ArrayList<>(day.getValue()))); ROUNDS.put(day.getKey(), passed); }
                if (passed == REPORT_AFTER.length) { it.remove(); ROUNDS.remove(day.getKey()); }
            }
        }
        for (Map.Entry<Long, List<UUID>> day : due) report(source, day.getKey(), day.getValue());
    }

    private static void report(Playtime source, long day, List<UUID> players) {
        Collection<UUID> servers;
        try { servers = source.servers(); } catch (Exception unavailable) { synchronized (PlanConnector.class) { failures++; } return; }
        for (UUID player : players) {
            if (!PlayerIntelUploads.collecting("playtime")) return;
            long millis = 0;
            try { for (UUID server : servers) millis += Math.max(0, source.millis(player, server, day, day + DAY)); }
            catch (Exception unavailable) { synchronized (PlanConnector.class) { failures++; } continue; }
            int minutes = (int) Math.min(1440, millis / 60_000);
            if (minutes > 0 && PlayerIntelUploads.played(player, day, minutes)) synchronized (PlanConnector.class) { reported++; }
            if (pauseMillis > 0) {
                try { Thread.sleep(pauseMillis); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return; }
            }
        }
    }

    public static synchronized String describe() {
        if (playtime == null) return "Plan playtime: not connected";
        int players = 0;
        for (Set<UUID> day : SEEN.values()) players += day.size();
        return "Plan playtime: connected; " + players + " player-days waiting, " + reported + " reported, " + failures + " failed";
    }

    /** Plan's Query API through reflection: CapabilityService says whether it is there, QueryService answers. */
    @SuppressWarnings("unchecked")
    static Playtime reflective(ClassLoader plan, boolean proxy) throws ReflectiveOperationException {
        Class<?> capabilities = Class.forName("com.djrapitops.plan.capability.CapabilityService", true, plan);
        Object service = capabilities.getMethod("getInstance").invoke(null);
        if (!Boolean.TRUE.equals(capabilities.getMethod("hasCapability", String.class).invoke(service, "QUERY_API")))
            throw new ClassNotFoundException("Plan without the Query API");
        Class<?> queryService = Class.forName("com.djrapitops.plan.query.QueryService", true, plan);
        Class<?> common = Class.forName("com.djrapitops.plan.query.CommonQueries", true, plan);
        Method instance = queryService.getMethod("getInstance"), queries = queryService.getMethod("getCommonQueries"),
                self = queryService.getMethod("getServerUUID"), all = common.getMethod("fetchServerUUIDs"),
                fetch = common.getMethod("fetchPlaytime", UUID.class, UUID.class, long.class, long.class);
        // Throws until Plan has enabled; startSoon tries again.
        unwrap(() -> instance.invoke(null));
        return new Playtime() {
            @Override public Collection<UUID> servers() throws Exception {
                Object query = unwrap(() -> instance.invoke(null));
                if (proxy) return new ArrayList<>((Set<UUID>) unwrap(() -> all.invoke(unwrap(() -> queries.invoke(query)))));
                Optional<UUID> own = (Optional<UUID>) unwrap(() -> self.invoke(query));
                return own.map(Collections::singletonList).orElse(Collections.emptyList());
            }
            @Override public long millis(UUID player, UUID server, long after, long before) throws Exception {
                Object query = unwrap(() -> queries.invoke(unwrap(() -> instance.invoke(null))));
                return ((Number) unwrap(() -> fetch.invoke(query, player, server, after, before))).longValue();
            }
        };
    }

    private interface Call { Object call() throws ReflectiveOperationException; }

    private static Object unwrap(Call call) throws ReflectiveOperationException {
        try { return call.call(); }
        catch (InvocationTargetException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw failed;
        }
    }

    public static synchronized void resetForTest() { stop(); reported = 0; failures = 0; }
}
