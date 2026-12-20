package com.github.gerolndnr.connectionguard.core.probe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.IsoFields;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

/**
 * Connection-probe records for Connection Guard Intel (from 0.7.1): one cleaned record per probed login, so the traits
 * can be analysed per login and per person, not only as counts. Built from the window's records when
 * {@link ProbeCounts#drain()} closes it, queued here and sent after the next sync to {@code POST /v1/probe/records}.
 *
 * <p>A record never carries the address, the prefix, the UUID, the name, the skin, the language, the typed server
 * address or the exact time. The account and the /24 or /48 become weekly pseudonyms: the server's own keyed hash,
 * hashed again with the ISO week, so one week's retries group but weeks cannot be linked, and the cloud cannot reverse
 * them. Times become the UTC hour, round trips whole milliseconds, login timings ten milliseconds. Fields:
 * the cloud's docs/PROBE_DATA.md and privacy policy section 4.8.
 */
public final class ProbeRecords {
    public static final int SCHEMA = 1, BATCH = 1000;
    /** Two full windows; a cloud that cannot take them for longer loses the oldest. */
    static final int MAX_QUEUED = 2 * ProbeCounts.MAX_RECORDS;
    /** Per sync: a full window is five batches. */
    static final int MAX_BATCHES_PER_FLUSH = 5;
    static final int MAX_ATTEMPTS = 4;
    static final long MAX_AGE_MILLIS = 24 * 3600_000L;
    private static final long MAX_MS = 600_000;

    /** Where batches go: the cloud's records endpoint, as this install. */
    public interface Sink {
        Reply send(JsonObject request) throws IOException;
    }
    public static final class Reply {
        final int status; final JsonObject body;
        public Reply(int status, JsonObject body) { this.status = status; this.body = body; }
    }

    private static final class Batch {
        final String id; final List<JsonObject> records; final long at; int attempts;
        Batch(String id, List<JsonObject> records, long at) { this.id = id; this.records = records; this.at = at; }
    }

    private final BiFunction<String, String, String> hash;
    private final BooleanSupplier wanted;
    private final Deque<Batch> outbox = new ArrayDeque<>();
    private final String instance;
    private long windows, sent, dropped;
    private volatile boolean unsupported;

    /**
     * @param hash the probe journal's keyed hash ({@link ProbeJournal#hash})
     * @param wanted whether this server sends records now (linked, network signals and cloud.contribute-probe-records on)
     */
    public ProbeRecords(BiFunction<String, String, String> hash, BooleanSupplier wanted) {
        this.hash = hash; this.wanted = wanted;
        byte[] random = new byte[4];
        new SecureRandom().nextBytes(random);
        StringBuilder id = new StringBuilder();
        for (byte b : random) id.append(String.format(Locale.ROOT, "%02x", b & 255));
        this.instance = id.toString();
    }

    /** Whether records are collected now; false for the rest of the run once the cloud said it keeps none. */
    public boolean active() { return !unsupported && wanted.getAsBoolean(); }
    public boolean unsupported() { return unsupported; }
    public synchronized long sent() { return sent; }
    public synchronized long dropped() { return dropped; }
    public synchronized int queued() { return outbox.stream().mapToInt(b -> b.records.size()).sum(); }

    /** Forgets every queued record (contribution turned off or the server unlinked). */
    public synchronized void clear() { outbox.clear(); }

    /** The window's records, cleaned and queued in batches; called by {@link ProbeCounts#drain()}. */
    synchronized void offer(List<JsonObject> raw, Map<String, ProbeCounts.Network> networks, Map<String, Integer> skins, long now) {
        if (!active() || raw.isEmpty()) return;
        List<JsonObject> clean = new ArrayList<>();
        for (JsonObject r : raw) {
            // A record that cannot be cleaned (the journal's key unavailable, say) is left out, never sent as it is.
            try { JsonObject c = clean(r, networks, skins, hash); if (c != null) clean.add(c); }
            catch (RuntimeException unusable) { dropped++; }
        }
        long window = windows++;
        for (int i = 0; i * BATCH < clean.size(); i++) {
            List<JsonObject> part = new ArrayList<>(clean.subList(i * BATCH, Math.min(clean.size(), (i + 1) * BATCH)));
            outbox.addLast(new Batch("w" + now + "-" + instance + "-" + window + "-" + i, part, now));
        }
        while (queued() > MAX_QUEUED) dropped += outbox.removeFirst().records.size();
    }

    /**
     * Sends queued batches, oldest first, until one fails; called after a sync. A retry keeps the batch_id, so the cloud
     * stores a batch once. 404: this cloud keeps no records, so none are collected until restart.
     */
    public void flush(Sink sink, long now) {
        for (int sentNow = 0; sentNow < MAX_BATCHES_PER_FLUSH; sentNow++) {
            Batch batch;
            synchronized (this) {
                if (!active()) { outbox.clear(); return; }
                while (!outbox.isEmpty() && now - outbox.peekFirst().at > MAX_AGE_MILLIS) dropped += outbox.removeFirst().records.size();
                batch = outbox.peekFirst();
            }
            if (batch == null) return;
            JsonObject request = new JsonObject();
            request.addProperty("schema", SCHEMA);
            request.addProperty("batch_id", batch.id);
            JsonArray list = new JsonArray();
            batch.records.forEach(list::add);
            request.add("records", list);
            Reply reply;
            try { reply = sink.send(request); }
            catch (IOException | RuntimeException failed) { reply = null; }
            synchronized (this) {
                if (outbox.peekFirst() != batch) return; // cleared meanwhile
                int status = reply == null ? -1 : reply.status;
                if (status >= 200 && status < 300) {
                    outbox.removeFirst();
                    JsonObject body = reply.body;
                    long stored = body != null && body.has("stored") ? body.get("stored").getAsLong() : batch.records.size();
                    sent += stored; dropped += batch.records.size() - stored;
                    if (body != null && body.has("over_limit") && body.get("over_limit").getAsBoolean()) {
                        // The network's records for today reached the cloud's limit: the rest of the queue goes.
                        for (Batch b : outbox) dropped += b.records.size();
                        outbox.clear(); return;
                    }
                    continue;
                }
                if (status == 404) { unsupported = true; outbox.clear(); return; }
                if (status == 401 || status == 403) { for (Batch b : outbox) dropped += b.records.size(); outbox.clear(); return; }
                if (status == 400 || status == 413) { outbox.removeFirst(); dropped += batch.records.size(); continue; }
                // Rate limit, outage or network: retry after a later sync, a few times.
                if (++batch.attempts >= MAX_ATTEMPTS) { outbox.removeFirst(); dropped += batch.records.size(); }
                return;
            }
        }
    }

    /** One login as sent, or null without the parts every record needs. Only fields documented in PROBE_DATA.md. */
    static JsonObject clean(JsonObject r, Map<String, ProbeCounts.Network> networks, Map<String, Integer> skins, BiFunction<String, String, String> hash) {
        Long t = number(r, "t");
        String net = text(r, "net");
        Long family = number(r, "family");
        if (t == null || net == null || family == null || family != 4 && family != 6) return null;
        long hour = Math.max(0, t) / 3600 * 3600;
        String week = week(hour);
        JsonObject out = new JsonObject();
        out.addProperty("hour", hour);
        out.addProperty("label", ProbeCounts.label(r));
        out.addProperty("joined", bool(r, "joined"));
        out.addProperty("complete", bool(r, "complete"));
        out.addProperty("days_running", clamp(number(r, "days_running"), 0, 100_000, 0L));
        String account = text(r, "acct");
        if (account != null) {
            out.addProperty("acct", hash.apply("week", week + "|acct|" + account));
            if (r.has("new_acct")) out.addProperty("new_acct", bool(r, "new_acct"));
        }
        out.addProperty("net", hash.apply("week", week + "|net|" + net));
        ProbeCounts.Network n = networks.get(net);
        if (n != null && !n.accounts.isEmpty()) {
            out.addProperty("net_accounts", Math.min(100_000, n.accounts.size()));
            if (n.accounts.size() >= 5) out.addProperty("net_new_share", Math.round(100.0 * n.fresh.size() / n.accounts.size()) / 100.0);
            Double spread = n.pingSpread();
            if (spread != null) out.addProperty("net_ping_spread_ms", Math.min(MAX_MS, Math.round(spread)));
        }
        out.addProperty("family", family);
        if (r.has("behind_tcp_proxy")) out.addProperty("behind_tcp_proxy", bool(r, "behind_tcp_proxy"));

        JsonObject tcp = object(r, "tcp");
        if (tcp != null && number(tcp, "peer_mss") != null && token(text(tcp, "mss_class"), "[a-z_]{1,16}") != null) {
            JsonObject o = new JsonObject();
            o.addProperty("peer_mss", clamp(number(tcp, "peer_mss"), 0, 65_535, 0L));
            o.addProperty("mss_class", text(tcp, "mss_class"));
            o.addProperty("timestamps", bool(tcp, "timestamps"));
            o.addProperty("sack", bool(tcp, "sack"));
            o.addProperty("peer_wscale", clamp(number(tcp, "peer_wscale"), -1, 14, -1L));
            millis(o, "login_rtt_ms", decimal(tcp, "login_rtt_ms"), 1);
            millis(o, "rtt_ms", decimal(tcp, "rtt_ms"), 1);
            millis(o, "rttvar_ms", decimal(tcp, "rttvar_ms"), 1);
            out.add("tcp", o);
        }
        JsonObject ping = object(r, "ping");
        if (ping != null) {
            JsonObject o = new JsonObject();
            o.addProperty("n", clamp(number(ping, "n"), 0, 64, 0L));
            millis(o, "min_ms", decimal(ping, "min_ms"), 1);
            millis(o, "median_ms", decimal(ping, "median_ms"), 1);
            Double gap = decimal(ping, "gap_ms");
            if (gap != null) o.addProperty("gap_ms", Math.max(-MAX_MS, Math.min(MAX_MS, Math.round(gap))));
            if (ping.has("proxy_suspected")) o.addProperty("proxy_suspected", bool(ping, "proxy_suspected"));
            out.add("ping", o);
        }
        String ptr = token(text(r, "ptr"), "[a-z]{1,16}");
        if (ptr != null) out.addProperty("ptr", ptr);

        JsonObject client = object(r, "client"), verdict = object(r, "verdict");
        String country = verdict == null ? null : token(upper(text(verdict, "country")), "[A-Z]{2}");
        if (client != null) {
            JsonObject o = new JsonObject();
            Long protocol = number(client, "protocol");
            if (protocol != null && protocol >= 0 && protocol <= 1_000_000_000L) o.addProperty("protocol", protocol);
            String vhost = text(client, "vhost");
            if ("name".equals(vhost) || "ip".equals(vhost)) o.addProperty("vhost", vhost);
            String brand = ProbeCounts.brand(text(client, "brand"));
            if (brand != null) o.addProperty("brand", brand);
            String os = text(client, "bedrock_os");
            if (os != null) {
                String clean = os.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
                if (!clean.isEmpty()) o.addProperty("bedrock_os", clean.length() > 24 ? clean.substring(0, 24) : clean);
            }
            millis(o, "handshake_to_login_ms", decimal(client, "handshake_to_login_ms"), 10);
            millis(o, "login_to_join_ms", decimal(client, "login_to_join_ms"), 10);
            String locale = text(client, "locale");
            if (locale != null && country != null && locale.contains("_"))
                o.addProperty("locale_country_match", locale.substring(locale.indexOf('_') + 1).equalsIgnoreCase(country));
            String skin = text(client, "skin");
            if (skin != null) o.addProperty("skin_shared_3plus", skins.getOrDefault(skin, 0) >= 3);
            if (o.size() > 0) out.add("client", o);
        }
        if (verdict != null) {
            JsonObject o = new JsonObject();
            for (String key : new String[] { "phase", "outcome", "reason", "vpn", "geo" }) {
                String value = enumToken(text(verdict, key));
                if (value != null) o.addProperty(key, value);
            }
            JsonArray flags = enumTokens(verdict.get("flags"));
            if (flags != null) o.add("flags", flags);
            if (verdict.has("sources") && verdict.get("sources").isJsonArray()) {
                JsonArray sources = new JsonArray();
                for (JsonElement e : verdict.getAsJsonArray("sources")) {
                    if (sources.size() >= 16 || !e.isJsonObject()) continue;
                    JsonObject s = e.getAsJsonObject();
                    String id = token(lower(text(s, "id")), "[a-z0-9_.\\-]{1,40}"), status = enumToken(text(s, "status"));
                    if (id == null || status == null) continue;
                    JsonObject source = new JsonObject();
                    source.addProperty("id", id);
                    source.addProperty("status", status);
                    JsonArray types = enumTokens(s.get("types"));
                    if (types != null && types.size() > 0) source.add("types", types);
                    sources.add(source);
                }
                o.add("sources", sources);
            }
            Long asn = number(verdict, "asn");
            if (asn != null && asn >= 0 && asn <= 4_294_967_295L) o.addProperty("asn", asn);
            if (country != null) o.addProperty("country", country);
            out.add("verdict", o);
        }
        return out;
    }

    /** ISO week of a UTC hour, such as 2026-W51: the pseudonyms change with it. */
    static String week(long hourSeconds) {
        ZonedDateTime at = Instant.ofEpochSecond(hourSeconds).atZone(ZoneOffset.UTC);
        return at.get(IsoFields.WEEK_BASED_YEAR) + "-W" + String.format(Locale.ROOT, "%02d", at.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
    }

    private static void millis(JsonObject out, String key, Double value, int step) {
        if (value == null || value < 0) return;
        out.addProperty(key, Math.min(MAX_MS, Math.round(value / step) * step));
    }
    private static long clamp(Long value, long min, long max, long fallback) { return value == null ? fallback : Math.max(min, Math.min(max, value)); }
    private static String token(String value, String pattern) { return value != null && value.matches(pattern) ? value : null; }
    private static String enumToken(String value) { return token(value, "[A-Z0-9_]{1,40}"); }
    private static JsonArray enumTokens(JsonElement list) {
        if (list == null || !list.isJsonArray()) return null;
        JsonArray out = new JsonArray();
        for (JsonElement e : list.getAsJsonArray()) {
            String v = e.isJsonPrimitive() ? enumToken(e.getAsString()) : null;
            if (v != null && out.size() < 16) out.add(v);
        }
        return out;
    }
    private static String lower(String v) { return v == null ? null : v.toLowerCase(Locale.ROOT); }
    private static String upper(String v) { return v == null ? null : v.toUpperCase(Locale.ROOT); }
    private static JsonObject object(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null; }
    private static String text(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : null; }
    private static boolean bool(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsBoolean(); }
    private static Long number(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber() ? o.get(key).getAsLong() : null; }
    private static Double decimal(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber() ? o.get(key).getAsDouble() : null; }
}
