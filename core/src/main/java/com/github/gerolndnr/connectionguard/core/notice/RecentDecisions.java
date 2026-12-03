package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Reason;
import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

/**
 * Refusals of the last 24 hours under four-character codes, so a player can quote the code from the kick screen and
 * staff see the decision with /cg explain. Kept in plugins/ConnectionGuard/recent-decisions.json across restarts
 * (written at most every 30 seconds and at shutdown, readable only by the server's user); older entries are dropped.
 */
public final class RecentDecisions {
    public static final String FILE = "recent-decisions.json";
    static final long KEEP_MILLIS = TimeUnit.HOURS.toMillis(24);
    static final int MAX = 10_000;
    /** No 0/O, 1/I/L: the code is read off a screen and typed or said aloud. */
    static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final RecentDecisions MEMORY = new RecentDecisions(null);
    private static volatile RecentDecisions current = MEMORY;

    private final Path file;
    // Guarded by this. Insertion order is time order.
    private final LinkedHashMap<String, RecentDecision> byCode = new LinkedHashMap<>();
    private boolean dirty;
    private ScheduledFuture<?> flush;

    private RecentDecisions(Path file) { this.file = file; }

    /** Opens the store in the plugin folder (once per folder); keeps codes of the last day from the file. */
    public static synchronized void open(Path dataFolder) {
        if (dataFolder == null) return;
        Path next = dataFolder.resolve(FILE);
        if (next.equals(current.file)) return;
        RecentDecisions opened = new RecentDecisions(next);
        opened.load(System.currentTimeMillis());
        // Codes handed out before the folder was known stay valid.
        RecentDecisions previous = current;
        synchronized (previous) { for (RecentDecision decision : previous.byCode.values()) opened.put(decision); }
        previous.closeStore();
        if (previous == MEMORY) synchronized (MEMORY) { MEMORY.byCode.clear(); }
        current = opened;
    }

    /** Writes outstanding codes; later codes stay in memory until the next open. */
    public static synchronized void close() { current.closeStore(); }

    /** Gives a new decision its code and keeps it. */
    public static RecentDecision record(long at, String name, String ip, Reason reason, RecentDecision.Outcome outcome,
                                        RecentDecision.Kind kind, String operator, String country) {
        return current.add(at, name, ip, reason, outcome, kind, operator, country);
    }

    /** The decision behind a code, case-insensitive; empty when unknown or older than a day. */
    public static Optional<RecentDecision> byCode(String code) { return current.find(code, System.currentTimeMillis()); }

    /** The latest decision for a login name (case-insensitive) or a literal address within the last day. */
    public static Optional<RecentDecision> latest(String nameOrIp) { return current.latestFor(nameOrIp, System.currentTimeMillis()); }

    /** The decisions of the last day, oldest first. */
    public static List<RecentDecision> lastDay() { return current.all(System.currentTimeMillis()); }

    /** True for text that has the form of a code, so callers can tell it from a name. */
    public static boolean looksLikeCode(String text) {
        if (text == null || text.length() != 4) return false;
        for (char c : text.toUpperCase(Locale.ROOT).toCharArray()) if (ALPHABET.indexOf(c) < 0) return false;
        return true;
    }

    private synchronized RecentDecision add(long at, String name, String ip, Reason reason, RecentDecision.Outcome outcome,
                                            RecentDecision.Kind kind, String operator, String country) {
        prune(at);
        String code;
        do {
            char[] chars = new char[4];
            for (int i = 0; i < chars.length; i++) chars[i] = ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length()));
            code = new String(chars);
        } while (byCode.containsKey(code));
        RecentDecision decision = new RecentDecision(code, at, name, ip, reason, outcome, kind, operator, country);
        put(decision);
        changed();
        return decision;
    }

    private synchronized void put(RecentDecision decision) {
        byCode.put(decision.code, decision);
        while (byCode.size() > MAX) { Iterator<String> oldest = byCode.keySet().iterator(); oldest.next(); oldest.remove(); }
    }

    private synchronized Optional<RecentDecision> find(String code, long now) {
        if (code == null) return Optional.empty();
        prune(now);
        return Optional.ofNullable(byCode.get(code.toUpperCase(Locale.ROOT)));
    }

    private synchronized List<RecentDecision> all(long now) {
        prune(now);
        return new ArrayList<>(byCode.values());
    }

    private synchronized Optional<RecentDecision> latestFor(String nameOrIp, long now) {
        if (nameOrIp == null || nameOrIp.isEmpty()) return Optional.empty();
        prune(now);
        RecentDecision latest = null;
        for (RecentDecision decision : byCode.values())
            if (nameOrIp.equalsIgnoreCase(decision.name) || nameOrIp.equalsIgnoreCase(decision.ip)) latest = decision;
        return Optional.ofNullable(latest);
    }

    private void prune(long now) {
        Iterator<RecentDecision> oldest = byCode.values().iterator();
        while (oldest.hasNext()) {
            if (now - oldest.next().at <= KEEP_MILLIS) break;
            oldest.remove(); dirty = file != null;
        }
    }

    private void changed() {
        if (file == null) return;
        dirty = true;
        if (flush == null || flush.isDone()) flush = Notices.TIMER.schedule(this::write, 30, TimeUnit.SECONDS);
    }

    private synchronized void closeStore() {
        if (flush != null) flush.cancel(false);
        write();
    }

    private synchronized void write() {
        if (file == null || !dirty) return;
        prune(System.currentTimeMillis());
        JsonArray list = new JsonArray();
        for (RecentDecision d : byCode.values()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("code", d.code); entry.addProperty("at", d.at);
            if (d.name != null) entry.addProperty("name", d.name);
            entry.addProperty("ip", d.ip); entry.addProperty("reason", d.reason.name()); entry.addProperty("outcome", d.outcome.name());
            if (d.kind != null) entry.addProperty("kind", d.kind.name());
            if (d.operator != null) entry.addProperty("operator", d.operator);
            if (d.country != null) entry.addProperty("country", d.country);
            list.add(entry);
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", 1); root.add("decisions", list);
        try {
            if (Files.isSymbolicLink(file) || Files.isSymbolicLink(file.getParent())) return;
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(FILE + ".tmp");
            Files.write(temporary, root.toString().getBytes(StandardCharsets.UTF_8));
            try { Files.setPosixFilePermissions(temporary, PosixFilePermissions.fromString("rw-------")); } catch (UnsupportedOperationException ignored) { }
            try { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException notAtomic) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
            dirty = false;
        } catch (IOException | RuntimeException unwritable) {
            // Codes stay valid in memory; the next refusal tries again.
        }
    }

    private synchronized void load(long now) {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            if (Files.size(file) > 8L * 1024 * 1024) return;
            JsonElement root = JsonParser.parseString(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            for (JsonElement element : root.getAsJsonObject().getAsJsonArray("decisions")) {
                try {
                    JsonObject e = element.getAsJsonObject();
                    long at = e.get("at").getAsLong();
                    if (now - at > KEEP_MILLIS || at > now + 60_000) continue;
                    String code = e.get("code").getAsString();
                    if (!looksLikeCode(code)) continue;
                    put(new RecentDecision(code, at, text(e, "name"), e.get("ip").getAsString(), Reason.valueOf(e.get("reason").getAsString()),
                            RecentDecision.Outcome.valueOf(e.get("outcome").getAsString()),
                            e.has("kind") ? RecentDecision.Kind.valueOf(e.get("kind").getAsString()) : null, text(e, "operator"), text(e, "country")));
                } catch (RuntimeException skipped) { /* one unreadable entry does not cost the others */ }
            }
        } catch (IOException | RuntimeException unreadable) {
            // A damaged file starts an empty day; it is replaced at the next write.
        }
    }

    private static String text(JsonObject entry, String key) { return entry.has(key) && !entry.get(key).isJsonNull() ? entry.get(key).getAsString() : null; }

    /** Tests: forget every code and the folder. */
    static synchronized void reset() { current.closeStore(); synchronized (MEMORY) { MEMORY.byCode.clear(); } current = MEMORY; }
}
