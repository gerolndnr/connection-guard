package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.IdentityTrust;
import com.github.gerolndnr.connectionguard.api.v1.DetectionMetadata;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Crowd contributions for Player Intelligence (POST /v1/intel/contributions): logins of verified accounts and the
 * punishments the server's ban plugin issued. Background only: nothing here waits on the network, denies or kicks.
 *
 * <p>What leaves the server is decided in three places. Locally, {@code cloud.contribute-player-intel: false} stops
 * everything. The network decides in the dashboard (opt-out, and an owner or admin must have accepted the agreement
 * that covers Player Intelligence). Intel Cloud decides which kinds it takes ({@code accept_kinds}). Until an answer
 * says what is taken, only a probe without player data is sent ({@link #probe}); items of a kind not taken are not
 * collected, and an opted-out or not yet agreed network sends nothing but that probe, at most every ten minutes.
 * An unlinked server sends nothing at all, and unlinking drops whatever was collected.
 */
public final class PlayerIntelUploads {
    public static final String NOTICE_MARKER = "player-intel-notice-v1";
    static final int QUEUE_MAX = 5000, BATCH_ITEMS = 500, PENDING_MAX = 4096, RECENT_MAX = 8192;
    /** apps/api refuses bodies over 512 KiB after decompression; logins with textures are about 1.6 KB each. */
    static final int BATCH_BYTES = 384 * 1024;
    static final long PENDING_MILLIS = TimeUnit.SECONDS.toMillis(60), STATE_MAX_AGE = TimeUnit.HOURS.toMillis(1);
    static final long AGREEMENT_PAUSE = TimeUnit.MINUTES.toMillis(10), NOT_LINKED_PAUSE = TimeUnit.MINUTES.toMillis(1);
    static final long MAX_BACKOFF = TimeUnit.MINUTES.toMillis(15), MAX_BATCH_AGE = TimeUnit.DAYS.toMillis(2);
    static final int MAX_ATTEMPTS = 48;
    static volatile long flushMillis = TimeUnit.SECONDS.toMillis(30);
    /** Delay of the next send when more is queued (a full batch, or the rest after an answer). */
    static volatile long followUpMillis = TimeUnit.SECONDS.toMillis(1);
    static volatile LongSupplier clock = System::currentTimeMillis;

    /** Sources the protocol knows (ContributionSource); anything else is sent as "other". */
    public static final Set<String> SOURCES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "connectionguard", "litebans", "advancedban", "libertybans", "banmanager", "plan", "other")));
    static final Set<String> TYPES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("ban", "mute", "warn", "kick")));
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern REF = Pattern.compile("[A-Za-z0-9:_.-]{1,96}");
    private static final Pattern BASE64 = Pattern.compile("[A-Za-z0-9+/]+={0,2}");
    private static final Gson GSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static volatile Runtime runtime;

    private PlayerIntelUploads() { }

    /** Where batches go; the cloud package implements it for this install's own cloud endpoint. */
    public interface Sink {
        /** True once the cloud API confirmed this server is linked. */
        boolean ready();
        Reply send(JsonObject request) throws IOException;
        default void close() { }
    }

    public static final class Reply {
        public final int status;
        public final JsonObject body;
        public final long retryAfterMillis;
        public Reply(int status, JsonObject body, long retryAfterMillis) { this.status = status; this.body = body; this.retryAfterMillis = retryAfterMillis; }
    }

    /** The Mojang-signed {@code textures} property as the server received it at login. */
    public static final class Textures {
        final String value, signature;
        private Textures(String value, String signature) { this.value = value; this.signature = signature; }
        /** Null unless both parts are plain base64 within the protocol's limits. */
        public static Textures of(String value, String signature) {
            if (value == null || signature == null || value.length() < 4 || value.length() > 8192 || signature.length() < 4 || signature.length() > 1024) return null;
            if (!BASE64.matcher(value).matches() || !BASE64.matcher(signature).matches()) return null;
            return new Textures(value, signature);
        }
    }

    // ---- lifecycle (CloudSync) ----------------------------------------------------------------

    public static synchronized void start(Sink sink, boolean contribute, Path noticeDirectory, Logger log) {
        stop();
        runtime = new Runtime(sink, contribute, noticeDirectory, log);
    }

    /** cloud.contribute-player-intel after a reload; turning it off drops everything collected. */
    public static synchronized void configure(boolean contribute) {
        Runtime current = runtime;
        if (current != null) current.contribute(contribute);
    }

    public static synchronized void stop() {
        Runtime current = runtime;
        runtime = null;
        if (current != null) current.close();
    }

    /** The server was unlinked: nothing collected so far may still be sent. */
    public static void unlinked() {
        Runtime current = runtime;
        if (current != null) current.dropAll();
    }

    static Runtime runtimeForTest() { return runtime; }

    // ---- inputs ---------------------------------------------------------------------------------

    /** An admitted login decision; kept for at most a minute until the player has joined. */
    public static void decided(DecisionObservation o, String reportedName) {
        Runtime current = runtime;
        if (current == null || o.getOutcome() != DecisionObservation.Outcome.ALLOW) return;
        UUID uuid = o.getTrustedUuid().orElse(null);
        if (uuid == null || uuid.version() != 4 || !PlayerIntelligence.TRUSTED.contains(o.getIdentityTrust())) return;
        if (!current.collecting("login_observation")) return;
        String name = reportedName != null && NAME.matcher(reportedName).matches() ? reportedName : null;
        String addressClass = addressClass(o);
        // The address only helps where Intel Cloud links accounts by it; for every other class it is not sent at all.
        String address = addressClass.equals("UNKNOWN") && publicAddress(o.getIp()) ? o.getIp() : null;
        current.pending(uuid, new Pending(name, o.getIdentityTrust(), address, addressClass, clock.getAsLong()));
    }

    /** The player is in (PostLogin on a proxy, join on a server): the login is recorded with its textures. */
    public static void joined(UUID uuid, String name, Textures textures) {
        Runtime current = runtime;
        if (current == null || uuid == null || name == null) return;
        current.joined(uuid, name, textures);
    }

    /** A punishment a ban plugin issued; the category comes from {@link PunishmentReasons}. expiresAt 0 means permanent. */
    public static boolean punished(String source, String ref, UUID uuid, String type, String category, long issuedAt, long expiresAt, boolean ipBan) {
        Runtime current = runtime;
        if (current == null || !current.collecting("punishment")) return false;
        String src = SOURCES.contains(source) ? source : "other";
        long now = clock.getAsLong();
        if (ref == null || !REF.matcher(ref).matches() || uuid == null || uuid.version() != 4 || !TYPES.contains(type)
                || !PunishmentReasons.CATEGORIES.contains(category)) return false;
        // Minecraft accounts did not exist before 2009; a punishment from the future is a clock or plugin error.
        if (issuedAt < 1_230_768_000_000L || issuedAt > now + 600_000 || expiresAt < 0 || expiresAt > 0 && expiresAt <= issuedAt) return false;
        JsonObject item = new JsonObject();
        item.addProperty("kind", "punishment");
        item.addProperty("ref", ref);
        item.addProperty("source", src);
        item.addProperty("uuid", uuid.toString());
        item.addProperty("type", type);
        item.addProperty("category", category);
        item.addProperty("issued_at", issuedAt);
        if (expiresAt == 0) item.add("expires_at", null); else item.addProperty("expires_at", Math.min(expiresAt, 9_999_999_999_999L));
        item.addProperty("ip_ban", ipBan);
        return current.offer("punishment", src + "|" + ref, item);
    }

    /** A punishment was lifted before it ran out (unban, unmute, pardon). */
    public static boolean revoked(String source, String ref, long revokedAt) {
        Runtime current = runtime;
        if (current == null || !current.collecting("punishment_revoked")) return false;
        String src = SOURCES.contains(source) ? source : "other";
        if (ref == null || !REF.matcher(ref).matches() || revokedAt <= 0) return false;
        JsonObject item = new JsonObject();
        item.addProperty("kind", "punishment_revoked");
        item.addProperty("ref", ref);
        item.addProperty("source", src);
        item.addProperty("revoked_at", Math.min(revokedAt, clock.getAsLong()));
        return current.offer("punishment_revoked", "revoked|" + src + "|" + ref, item);
    }

    /**
     * Minutes a verified player played on one UTC day, from Plan ({@code PlanConnector}). Only for finished days of the
     * last week; Intel Cloud keeps the highest value per day, so reporting a day again is harmless.
     */
    public static boolean played(UUID uuid, long day, int minutes) {
        Runtime current = runtime;
        if (current == null || !current.collecting("playtime")) return false;
        long now = clock.getAsLong(), dayMillis = TimeUnit.DAYS.toMillis(1);
        if (uuid == null || uuid.version() != 4 || minutes < 1 || minutes > 1440 || day % dayMillis != 0 || day + dayMillis > now
                || now - day > TimeUnit.DAYS.toMillis(6)) return false;
        JsonObject item = new JsonObject();
        item.addProperty("kind", "playtime");
        item.addProperty("source", "plan");
        item.addProperty("uuid", uuid.toString());
        item.addProperty("day", day);
        item.addProperty("minutes", minutes);
        return current.offer("playtime", "playtime|" + uuid + "|" + day + "|" + minutes, item);
    }

    /** Whether an item of this kind would be collected now. */
    public static boolean collecting(String kind) {
        Runtime current = runtime;
        return current != null && current.collecting(kind);
    }

    /** A connector is listening to this plugin (diagnostics only). */
    public static void connected(String source) { synchronized (CONNECTED) { CONNECTED.merge(source, 1, Integer::sum); } }
    public static void disconnected(String source) { synchronized (CONNECTED) { CONNECTED.computeIfPresent(source, (k, n) -> n > 1 ? n - 1 : null); } }
    private static final Map<String, Integer> CONNECTED = new TreeMap<>();

    public static String describe() {
        Runtime current = runtime;
        String connectors;
        synchronized (CONNECTED) { connectors = CONNECTED.isEmpty() ? "none" : String.join(",", CONNECTED.keySet()); }
        if (current == null) return "Player Intelligence contributions: off (Connection Guard Cloud is off); ban plugins: " + connectors;
        String plan = connectors.contains("plan") ? "; " + com.github.gerolndnr.connectionguard.core.player.connectors.PlanConnector.describe() : "";
        return current.describe(connectors) + plan;
    }

    // ---- address class ----------------------------------------------------------------------------

    /** What Connection Guard decided about the address; RESIDENTIAL is never claimed, nothing here proves it. */
    static String addressClass(DecisionObservation o) {
        if (o.getVpnCheck() == DecisionObservation.Check.POSITIVE) return "VPN";
        boolean hosting = false, relay = false;
        for (DecisionObservation.Source s : o.getSources()) {
            DetectionMetadata m = s.getObservation().getMetadata();
            if (m == null) continue;
            Map<DetectionMetadata.Type, Boolean> types = m.getTypes();
            if (Boolean.TRUE.equals(types.get(DetectionMetadata.Type.VPN)) || Boolean.TRUE.equals(types.get(DetectionMetadata.Type.PROXY))
                    || Boolean.TRUE.equals(types.get(DetectionMetadata.Type.TOR))) return "VPN";
            hosting |= Boolean.TRUE.equals(types.get(DetectionMetadata.Type.HOSTING));
            relay |= Boolean.TRUE.equals(types.get(DetectionMetadata.Type.RELAY));
        }
        return relay ? "RELAY" : hosting ? "HOSTING" : "UNKNOWN";
    }

    /** A public unicast IP literal; private, loopback, link-local and CGNAT addresses say nothing about an account. */
    static boolean publicAddress(String ip) {
        if (ip == null || ip.length() < 2 || ip.length() > 45 || !ip.matches("[0-9a-fA-F:.]+")) return false;
        try {
            InetAddress a = InetAddress.getByName(ip);
            if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
            byte[] b = a.getAddress();
            if (b.length == 4) {
                int x = b[0] & 0xff, y = b[1] & 0xff;
                return !(x == 0 || x == 100 && (y & 0xc0) == 64 || x >= 240);
            }
            return (b[0] & 0xfe) != 0xfc && (b[0] & 0xe0) == 0x20; // global unicast 2000::/3, never ULA fc00::/7
        } catch (IOException | RuntimeException invalid) { return false; }
    }

    // ---- runtime --------------------------------------------------------------------------------

    private static final class Pending {
        final String name; final IdentityTrust trust; final String address, addressClass; final long at;
        Pending(String name, IdentityTrust trust, String address, String addressClass, long at) {
            this.name = name; this.trust = trust; this.address = address; this.addressClass = addressClass; this.at = at;
        }
    }

    private static final class Item {
        final String kind; final JsonObject json; final int bytes; final long at;
        Item(String kind, JsonObject json, long at) { this.kind = kind; this.json = json; this.bytes = GSON.toJson(json).getBytes(StandardCharsets.UTF_8).length + 1; this.at = at; }
    }

    private static final class Batch {
        final String id; final List<Item> items; final boolean probe; final long createdAt;
        int attempts;
        Batch(List<Item> items, boolean probe, long createdAt) { this.id = batchId(); this.items = items; this.probe = probe; this.createdAt = createdAt; }
    }

    static String batchId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return "b_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A probe carries no player data: a revocation of a reference that never existed, which Intel Cloud ignores. */
    static JsonObject probe(long now) {
        JsonObject item = new JsonObject();
        item.addProperty("kind", "punishment_revoked");
        item.addProperty("ref", "probe");
        item.addProperty("source", "connectionguard");
        item.addProperty("revoked_at", now);
        return item;
    }

    static final class Runtime {
        private final Sink sink;
        private final Path noticeDirectory;
        private final Logger log;
        private final ScheduledThreadPoolExecutor worker;
        private final Object lock = new Object();
        private boolean contribute;
        private final LinkedHashMap<UUID, Pending> pending = new LinkedHashMap<>();
        private final ArrayDeque<Item> queue = new ArrayDeque<>();
        private final LinkedHashMap<String, Boolean> recent = new LinkedHashMap<String, Boolean>(64, 0.75f, false) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) { return size() > RECENT_MAX; }
        };
        private Batch inflight;
        /** Kinds Intel Cloud takes; null until the first answer. */
        private Set<String> kinds;
        /** Why nothing is collected right now (opted_out, agreement_required, not_linked, unavailable, outdated) or null. */
        private String paused;
        private long pausedUntil, retryAt, stateAt;
        private int batchBytes = BATCH_BYTES;
        private boolean kicked;
        private long accepted, rejected, dropped, batches, failures;
        private String lastFailure;

        Runtime(Sink sink, boolean contribute, Path noticeDirectory, Logger log) {
            this.sink = sink; this.contribute = contribute; this.noticeDirectory = noticeDirectory; this.log = log;
            worker = new ScheduledThreadPoolExecutor(1, task -> {
                Thread thread = new Thread(task, "ConnectionGuard-intel-uploads"); thread.setDaemon(true); return thread;
            });
            worker.setRemoveOnCancelPolicy(true);
            long delay = flushMillis;
            worker.scheduleWithFixedDelay(this::tickSafely, delay, delay, TimeUnit.MILLISECONDS);
        }

        void close() {
            synchronized (lock) { clear(); }
            worker.shutdownNow();
            sink.close();
        }

        void contribute(boolean on) {
            synchronized (lock) { contribute = on; if (!on) clear(); }
        }

        void dropAll() {
            synchronized (lock) { clear(); kinds = null; stateAt = 0; paused = null; pausedUntil = 0; retryAt = 0; }
        }

        private void clear() {
            dropped += queue.size() + (inflight == null || inflight.probe ? 0 : inflight.items.size());
            queue.clear(); pending.clear(); recent.clear(); inflight = null;
        }

        /** Whether an item of this kind may be collected now. Before the first answer everything is kept in memory. */
        boolean collecting(String kind) {
            synchronized (lock) { return contribute && paused == null && (kinds == null || kinds.contains(kind)) && sink.ready(); }
        }

        void pending(UUID uuid, Pending p) {
            synchronized (lock) {
                pending.remove(uuid);
                if (pending.size() >= PENDING_MAX) { Iterator<UUID> it = pending.keySet().iterator(); it.next(); it.remove(); }
                pending.put(uuid, p);
            }
        }

        void joined(UUID uuid, String name, Textures textures) {
            long now = clock.getAsLong();
            Pending p;
            synchronized (lock) { p = pending.remove(uuid); }
            if (p == null || now - p.at > PENDING_MILLIS || !NAME.matcher(name).matches()) return;
            // The name the platform admitted must be the one reported at login; a mismatch is not recorded.
            if (p.name != null && !p.name.equalsIgnoreCase(name)) return;
            JsonObject item = new JsonObject();
            item.addProperty("kind", "login_observation");
            item.addProperty("uuid", uuid.toString());
            item.addProperty("name", name);
            item.addProperty("at", now);
            item.addProperty("trust", p.trust.name());
            if (p.address != null) item.addProperty("address", p.address);
            item.addProperty("address_class", p.addressClass);
            if (textures != null) {
                JsonObject t = new JsonObject();
                t.addProperty("value", textures.value);
                t.addProperty("signature", textures.signature);
                item.add("textures", t);
            }
            if (offer("login_observation", null, item))
                com.github.gerolndnr.connectionguard.core.player.connectors.PlanConnector.observed(uuid, now);
        }

        boolean offer(String kind, String dedupe, JsonObject json) {
            Item item = new Item(kind, json, clock.getAsLong());
            boolean full;
            synchronized (lock) {
                if (!contribute || paused != null || kinds != null && !kinds.contains(kind)) return false;
                if (dedupe != null && recent.put(dedupe, Boolean.TRUE) != null) return false;
                if (queue.size() >= QUEUE_MAX) { queue.pollFirst(); dropped++; }
                queue.addLast(item);
                full = queue.size() >= BATCH_ITEMS && !kicked && inflight == null;
                if (full) kicked = true;
            }
            if (full) followUp();
            return true;
        }

        private void tickSafely() {
            try { tick(); }
            catch (RuntimeException | LinkageError failure) {
                synchronized (lock) { failures++; lastFailure = failure.getClass().getSimpleName(); inflight = null; }
            }
        }

        /** One send at most: the batch in flight again (same id), a probe, or the next batch from the queue. */
        void tick() {
            long now = clock.getAsLong();
            Batch batch;
            synchronized (lock) {
                kicked = false;
                pending.values().removeIf(p -> now - p.at > PENDING_MILLIS);
                if (!contribute || "outdated".equals(paused)) return;
                if (!sink.ready()) { if (kinds != null || !queue.isEmpty() || inflight != null) dropAll(); return; }
                if (now < retryAt) return;
                if (paused != null && now < pausedUntil) return;
                if (inflight != null) batch = inflight;
                else if (kinds == null || paused != null || queue.isEmpty() && now - stateAt > STATE_MAX_AGE) {
                    batch = new Batch(Collections.singletonList(new Item("punishment_revoked", probe(now), now)), true, now);
                } else {
                    List<Item> items = new ArrayList<>();
                    int bytes = 64;
                    for (Iterator<Item> it = queue.iterator(); it.hasNext() && items.size() < BATCH_ITEMS; ) {
                        Item item = it.next();
                        if (!kinds.contains(item.kind)) { it.remove(); dropped++; continue; }
                        if (!items.isEmpty() && bytes + item.bytes > batchBytes) break;
                        it.remove(); items.add(item); bytes += item.bytes;
                    }
                    if (items.isEmpty()) return;
                    batch = new Batch(items, false, now);
                }
                inflight = batch;
                batch.attempts++;
            }
            JsonObject request = new JsonObject();
            request.addProperty("protocol", 1);
            request.addProperty("batch_id", batch.id);
            JsonArray items = new JsonArray();
            for (Item item : batch.items) items.add(item.json);
            request.add("items", items);
            Reply reply;
            try { reply = sink.send(request); }
            catch (IOException unreachable) { retryLater(batch, now, 0, "unreachable"); return; }
            answer(batch, reply, now);
        }

        private void answer(Batch batch, Reply reply, long now) {
            JsonObject body = reply.body;
            int status = reply.status;
            String error = body != null && body.has("error") && body.get("error").isJsonPrimitive() ? body.get("error").getAsString() : "";
            long retry = retryIn(body, reply.retryAfterMillis);
            if (status == 200 && (body == null || !body.has("enabled") || !body.get("enabled").isJsonPrimitive())) { retryLater(batch, now, retry, "invalid_answer"); return; }
            // apps/api answers intel_unavailable with a short retry_in when Intel Cloud failed, a day when there is none.
            boolean unavailable = status == 404 || error.equals("intel_unavailable") && retry >= TimeUnit.HOURS.toMillis(1);
            if (status == 429 || status >= 500 && !unavailable) { retryLater(batch, now, retry, status == 429 ? "rate_limited" : "http_" + status); return; }
            boolean more = false, active = false;
            synchronized (lock) {
                if (inflight != batch) return; // dropped meanwhile (unlink, switched off)
                inflight = null;
                if (status == 200) {
                    Set<String> taken = new HashSet<>();
                    JsonElement list = body.get("accept_kinds");
                    if (list != null && list.isJsonArray()) for (JsonElement k : list.getAsJsonArray()) if (k.isJsonPrimitive()) taken.add(k.getAsString());
                    batches++; stateAt = now; retryAt = 0;
                    if (!batch.probe) { accepted += number(body, "accepted"); rejected += number(body, "rejected"); }
                    if (!body.get("enabled").getAsBoolean()) {
                        clear(); kinds = Collections.emptySet(); pause("opted_out", now, retry > 0 ? retry : TimeUnit.HOURS.toMillis(1));
                        return;
                    }
                    active = (kinds == null || paused != null) && !taken.isEmpty();
                    kinds = Collections.unmodifiableSet(taken);
                    paused = null; pausedUntil = 0;
                    queue.removeIf(i -> { if (kinds.contains(i.kind)) return false; dropped++; return true; });
                    if (!kinds.contains("login_observation")) pending.clear();
                    more = !queue.isEmpty();
                } else if (status == 401 || error.equals("not_linked") || error.equals("forbidden")) {
                    clear(); kinds = null; pause("not_linked", now, NOT_LINKED_PAUSE);
                } else if (error.equals("agreement_required")) {
                    clear(); kinds = null; pause("agreement_required", now, Math.min(retry > 0 ? retry : AGREEMENT_PAUSE, AGREEMENT_PAUSE));
                } else if (status == 426 || error.equals("unsupported_protocol")) {
                    clear(); kinds = null; paused = "outdated";
                    log.warning("Connection Guard: Intel Cloud no longer accepts this plugin's contributions; update Connection Guard to contribute again.");
                } else if (unavailable) {
                    clear(); kinds = null; pause("unavailable", now, Math.min(retry > 0 ? retry : TimeUnit.HOURS.toMillis(1), TimeUnit.DAYS.toMillis(1)));
                } else if (status == 413 && !batch.probe) {
                    // Refused unread, so the items go back and leave again in smaller batches with new ids.
                    if (batch.items.size() == 1) dropped++;
                    else { List<Item> back = new ArrayList<>(batch.items); Collections.reverse(back); for (Item i : back) queue.addFirst(i); }
                    batchBytes = Math.max(16 * 1024, batchBytes / 2);
                    more = true;
                } else {
                    // 400 and anything else: the same batch would fail again.
                    failures++; lastFailure = error.isEmpty() ? "http_" + status : error;
                    if (!batch.probe) dropped += batch.items.size();
                }
            }
            if (active) notice();
            if (more) followUp();
        }

        private void followUp() {
            try { worker.schedule(this::tickSafely, followUpMillis, TimeUnit.MILLISECONDS); } catch (RejectedExecutionException stopped) { /* shutting down */ }
        }

        private void pause(String why, long now, long millis) { paused = why; pausedUntil = now + millis; retryAt = 0; }

        private void retryLater(Batch batch, long now, long retry, String why) {
            synchronized (lock) {
                if (inflight != batch) return;
                failures++; lastFailure = why;
                if (batch.attempts >= MAX_ATTEMPTS || now - batch.createdAt > MAX_BATCH_AGE) {
                    inflight = null;
                    if (!batch.probe) dropped += batch.items.size();
                    return;
                }
                long backoff = Math.min(MAX_BACKOFF, TimeUnit.SECONDS.toMillis(30) << Math.min(10, batch.attempts - 1));
                retryAt = now + Math.max(retry, backoff);
            }
        }

        private static long number(JsonObject body, String key) {
            JsonElement e = body.get(key);
            return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? Math.max(0, e.getAsLong()) : 0;
        }

        private static long retryIn(JsonObject body, long header) {
            JsonElement value = body == null ? null : body.get("retry_in");
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                long seconds = value.getAsLong();
                if (seconds > 0 && seconds <= 86_400) return TimeUnit.SECONDS.toMillis(seconds);
            }
            return header > 0 ? header : 0;
        }

        private void notice() {
            if (noticeDirectory == null) return;
            Path marker = noticeDirectory.resolve(NOTICE_MARKER);
            if (Files.exists(marker)) return;
            log.info("Connection Guard contributes to Player Intelligence for your network: for verified accounts, the login (name,"
                    + " skin and, for alt-account counts, the address, which Intel Cloud hashes at once) and the bans, mutes, warnings"
                    + " and kicks of a supported ban plugin as type, duration and category, never the reason text or staff names."
                    + " Set cloud.contribute-player-intel: false to turn it off here, or turn contributions off for the network"
                    + " in the dashboard. Privacy: https://connectionguard.net/privacy#player-intelligence");
            try { Files.createDirectories(noticeDirectory); Files.write(marker, new byte[0]); }
            catch (IOException unwritable) { /* shown again next time */ }
        }

        String describe(String connectors) {
            synchronized (lock) {
                long now = clock.getAsLong();
                String state;
                if (!contribute) state = "off (cloud.contribute-player-intel: false)";
                else if (!sink.ready()) state = "waiting for the cloud link (nothing is collected before)";
                else if ("outdated".equals(paused)) state = "stopped (update Connection Guard)";
                else if (paused != null && now < pausedUntil) state = "paused=" + paused + " for " + ((pausedUntil - now + 999) / 1000) + "s";
                else if (paused != null) state = "paused=" + paused + ", checking again";
                else if (kinds == null) state = "asking Intel Cloud what it takes";
                else state = "on kinds=" + (kinds.isEmpty() ? "none" : String.join(",", new TreeSet<>(kinds)));
                return "Player Intelligence contributions: " + state + " ban plugins: " + connectors
                        + " queued=" + queue.size() + (inflight != null && !inflight.probe ? "+" + inflight.items.size() : "")
                        + " accepted=" + accepted + " rejected=" + rejected + " dropped=" + dropped + " batches=" + batches
                        + " failures=" + failures + (lastFailure == null ? "" : " lastFailure=" + lastFailure);
            }
        }

        int queuedForTest() { synchronized (lock) { return queue.size(); } }
        int pendingForTest() { synchronized (lock) { return pending.size(); } }
        Set<String> kindsForTest() { synchronized (lock) { return kinds; } }
        String pausedForTest() { synchronized (lock) { return paused; } }
        void retryNowForTest() { synchronized (lock) { retryAt = 0; pausedUntil = 0; } }
    }
}
