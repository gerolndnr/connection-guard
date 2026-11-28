package com.github.gerolndnr.connectionguard.core.probe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.*;

/**
 * The connection probe's contribution to Connection Guard Intel: per sync window, how often each signal value occurred
 * on logins Connection Guard judged VPN, hosting, clean or could not judge. Only these counts leave the server, never a
 * record, hash, address, account or name. Records stay in memory for the window and are forgotten when it is drained;
 * per-network signals (accounts per prefix, spread of their pings, a skin on several accounts) are computed from the
 * window's records first. A window with fewer than {@link #MIN_LOGINS} logins is held back and merged into the next one.
 * {@code ci/fixtures/connection-probe/analyze.py} computes the same signals from a local journal.
 *
 * <p>Made for analysis, so the counts stay comparable and unbiased:</p>
 * <ul>
 *   <li>{@link #SCHEMA} names the feature definitions (signals, values, bucket edges, joint code). Any change to them
 *   raises it, and the cloud keeps totals per schema, so different definitions never mix.</li>
 *   <li>Every login gives each signal at most one value, so the values of a signal add up to the logins it was measured
 *   on: its coverage. When a window has more values than {@link #MAX_SIGNAL_KEYS}, the rarest values of the signals
 *   with the most values are folded into {@link #OTHER}, so totals and coverage stay exact.</li>
 *   <li>Beyond {@link #MAX_RECORDS} logins a window keeps a uniform random sample (reservoir), not the first ones.</li>
 *   <li>Single-signal counts cannot show how signals combine, which a model needs. {@link #JOINT} counts the combination
 *   of seven coarse signals per login ({@link #joint}). A combination is sent once at least {@link #JOINT_MIN} logins
 *   had it; rarer ones wait for later windows (counts only) and after {@link #JOINT_CARRY_WINDOWS} windows are added
 *   to {@link #SUPPRESSED}, so no combination row ever describes one or two logins.</li>
 * </ul>
 */
public final class ProbeCounts {
    /** Version of the feature definitions; raise it with any change to a signal, its values, edges or the joint code. */
    public static final int SCHEMA = 1;
    public static final int MIN_LOGINS = 5, MAX_RECORDS = 4096, MAX_SIGNAL_KEYS = 600, MAX_JOINT_KEYS = 400,
            MAX_KEYS = MAX_SIGNAL_KEYS + MAX_JOINT_KEYS, JOINT_MIN = 3, JOINT_CARRY_WINDOWS = 28;
    public static final String JOINT = "joint", OTHER = "_other", SUPPRESSED = "_suppressed";
    static final String[] LABELS = { "vpn", "hosting", "clean", "unlabelled" };
    private static final Set<String> VPN_TYPES = new HashSet<>(Arrays.asList("VPN", "PROXY", "TOR", "RELAY"));
    private static final Set<String> MOBILE = new HashSet<>(Arrays.asList("google", "ios", "amazon", "windows_phone"));
    private static final String[] BRANDS = { "vanilla", "fabric", "neoforge", "forge", "quilt", "lunarclient", "badlion", "feather", "geyser", "labymod" };

    private final List<JsonObject> records = new ArrayList<>();
    private final Map<String, Long> carried = new TreeMap<>();
    /** Joint combinations not sent yet: count and how many windows they have waited. */
    private final Map<String, long[]> jointCarry = new HashMap<>();
    private final Random random;
    private long seen, carriedLogins, overflow;

    public ProbeCounts() { this(new Random()); }
    ProbeCounts(Random random) { this.random = random; }

    public synchronized void add(JsonObject record) {
        seen++;
        if (records.size() < MAX_RECORDS) { records.add(record); return; }
        // Reservoir sampling: every login of the window has the same chance to be in the sample.
        long slot = (long) (random.nextDouble() * seen);
        if (slot < MAX_RECORDS) records.set((int) slot, record);
    }

    /** Forgets the window (contribution turned off or the server unlinked). */
    public synchronized void clear() { records.clear(); carried.clear(); jointCarry.clear(); seen = 0; carriedLogins = 0; overflow = 0; }

    /**
     * The window as sent, or null while it holds fewer than {@link #MIN_LOGINS} logins:
     * {"schema","logins","overflow","counts":[{"s","v","l","n"}]}; "overflow" counts logins outside the sample.
     */
    public synchronized JsonObject drain() {
        long logins = carriedLogins + seen;
        if (logins < MIN_LOGINS) return null;
        Map<String, Long> counts = new TreeMap<>(carried);
        Map<String, Long> joint = new HashMap<>();
        Map<String, Network> networks = networks(records);
        Map<String, Integer> skins = skins(records), accounts = accounts(records);
        for (JsonObject record : records) {
            String label = label(record);
            add(counts, "all", "all", label);
            features(record, networks, skins, accounts).forEach((signal, value) -> add(counts, signal, value, label));
            joint.merge(joint(record) + "|" + label, 1L, Long::sum);
        }
        fold(counts, MAX_SIGNAL_KEYS);
        JsonArray list = new JsonArray();
        long dropped = 0;
        for (Map.Entry<String, Long> entry : counts.entrySet()) {
            if (list.size() >= MAX_SIGNAL_KEYS) { dropped++; continue; }
            list.add(count(entry.getKey(), entry.getValue()));
        }
        for (Map.Entry<String, Long> entry : jointRows(joint).entrySet()) list.add(count(JOINT + "|" + entry.getKey(), entry.getValue()));
        JsonObject out = new JsonObject();
        out.addProperty("schema", SCHEMA);
        out.addProperty("logins", Math.min(1_000_000_000L, logins));
        out.addProperty("overflow", Math.min(1_000_000_000L, overflow + Math.max(0, seen - records.size()) + dropped));
        out.add("counts", list);
        records.clear(); carried.clear(); seen = 0; carriedLogins = 0; overflow = 0;
        return out;
    }

    private static JsonObject count(String key, long n) {
        String[] parts = key.split("\\|", 3);
        JsonObject j = new JsonObject();
        j.addProperty("s", parts[0]); j.addProperty("v", parts[1]); j.addProperty("l", parts[2]);
        j.addProperty("n", Math.min(1_000_000_000L, n));
        return j;
    }

    /**
     * Adds this window's combinations to the waiting ones and returns the rows to send (value|label → n): those with at
     * least {@link #JOINT_MIN} logins, largest first, and the suppressed totals of combinations that waited too long.
     */
    private Map<String, Long> jointRows(Map<String, Long> fresh) {
        fresh.forEach((key, n) -> jointCarry.computeIfAbsent(key, k -> new long[2])[0] += n);
        Map<String, Long> suppressed = new TreeMap<>();
        List<Map.Entry<String, long[]>> ready = new ArrayList<>();
        for (Iterator<Map.Entry<String, long[]>> it = jointCarry.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, long[]> entry = it.next();
            if (entry.getValue()[0] >= JOINT_MIN) { ready.add(entry); continue; }
            if (++entry.getValue()[1] < JOINT_CARRY_WINDOWS) continue;
            suppressed.merge(SUPPRESSED + "|" + entry.getKey().substring(entry.getKey().indexOf('|') + 1), entry.getValue()[0], Long::sum);
            it.remove();
        }
        ready.sort((a, b) -> a.getValue()[0] != b.getValue()[0] ? Long.compare(b.getValue()[0], a.getValue()[0]) : a.getKey().compareTo(b.getKey()));
        Map<String, Long> out = new LinkedHashMap<>(suppressed);
        for (Map.Entry<String, long[]> entry : ready) {
            // The rest stays waiting; it is already large enough and goes with the next window.
            if (out.size() >= MAX_JOINT_KEYS) break;
            out.merge(entry.getKey(), entry.getValue()[0], Long::sum);
            jointCarry.remove(entry.getKey());
        }
        return out;
    }

    /**
     * While there are more keys than {@code max}, the signal with the most distinct values gives up its rarest value to
     * {@link #OTHER} (over all labels), so every signal keeps its total.
     */
    static void fold(Map<String, Long> counts, int max) {
        while (counts.size() > max) {
            Map<String, Map<String, Long>> values = new TreeMap<>();
            counts.forEach((key, n) -> {
                String[] parts = key.split("\\|", 3);
                if (!"all".equals(parts[0]) && !OTHER.equals(parts[1])) values.computeIfAbsent(parts[0], k -> new TreeMap<>()).merge(parts[1], n, Long::sum);
            });
            String signal = null;
            for (Map.Entry<String, Map<String, Long>> entry : values.entrySet())
                if (entry.getValue().size() > 1 && (signal == null || entry.getValue().size() > values.get(signal).size())) signal = entry.getKey();
            if (signal == null) return;
            String rarest = Collections.min(values.get(signal).entrySet(), Map.Entry.comparingByValue()).getKey();
            for (String label : LABELS) {
                Long n = counts.remove(signal + "|" + rarest + "|" + label);
                if (n != null) counts.merge(signal + "|" + OTHER + "|" + label, n, Long::sum);
            }
        }
    }

    /** A failed sync puts its window back; it is merged into the next one as counts. */
    public synchronized void restore(JsonObject window) {
        carriedLogins += window.get("logins").getAsLong() - window.get("overflow").getAsLong();
        overflow += window.get("overflow").getAsLong();
        for (JsonElement e : window.getAsJsonArray("counts")) {
            JsonObject j = e.getAsJsonObject();
            String signal = j.get("s").getAsString(), key = j.get("v").getAsString() + "|" + j.get("l").getAsString();
            long n = j.get("n").getAsLong();
            if (!JOINT.equals(signal)) { carried.merge(signal + "|" + key, n, Long::sum); continue; }
            long[] waiting = jointCarry.computeIfAbsent(key, k -> new long[2]);
            waiting[0] += n;
            // Suppressed totals were already old enough; they go out again with the next window.
            if (key.startsWith(SUPPRESSED + "|")) waiting[1] = JOINT_CARRY_WINDOWS;
        }
    }

    synchronized int size() { return records.size(); }
    synchronized int waitingCombinations() { return jointCarry.size(); }

    private static void add(Map<String, Long> counts, String signal, String value, String label) {
        counts.merge(signal + "|" + value + "|" + label, 1L, Long::sum);
    }

    /** The label is Connection Guard's own verdict for the address. */
    static String label(JsonObject record) {
        JsonObject verdict = object(record, "verdict");
        if (verdict == null) return "unlabelled";
        Set<String> types = new HashSet<>();
        boolean positive = false;
        JsonArray sources = verdict.has("sources") ? verdict.getAsJsonArray("sources") : new JsonArray();
        for (JsonElement e : sources) {
            JsonObject s = e.getAsJsonObject();
            if (s.has("types")) for (JsonElement t : s.getAsJsonArray("types")) types.add(t.getAsString());
            positive |= "POSITIVE".equals(text(s, "status"));
        }
        if ("POSITIVE".equals(text(verdict, "vpn")) || "VPN_FLAG".equals(text(verdict, "reason"))) return "vpn";
        if (positive && !Collections.disjoint(types, VPN_TYPES)) return "vpn";
        if (types.contains("HOSTING")) return "hosting";
        String vpn = text(verdict, "vpn");
        return "NEGATIVE".equals(vpn) || "KNOWN".equals(vpn) ? "clean" : "unlabelled";
    }

    /**
     * The joint code of one login, one character per coarse signal (schema 1):
     * segment size (s standard, a PPPoE or DS-Lite, t tunnel, u unknown), ping gap (0 &lt;20 ms, 1 &lt;40, 2 &lt;80, 3 more,
     * u unmeasured), session check (m match, x mismatch, u other), client brand (v vanilla, m modded, b Geyser, o other,
     * u none), locale country (y mismatch, n match, u unknown), new account (y, n, u), and the login (j joined, e left
     * early, n never joined). For example "s0mvnnj".
     */
    static String joint(JsonObject r) {
        JsonObject tcp = object(r, "tcp"), ping = object(r, "ping"), client = object(r, "client");
        String mss = tcp == null ? null : text(tcp, "mss_class");
        char m = mss == null ? 'u' : mss.equals("standard") ? 's' : mss.equals("pppoe") || mss.equals("ds_lite") ? 'a'
                : mss.equals("wireguard") || mss.equals("tunnel") ? 't' : 'u';
        Double gap = ping == null ? null : decimal(ping, "gap_ms");
        char g = gap == null ? 'u' : gap < 20 ? '0' : gap < 40 ? '1' : gap < 80 ? '2' : '3';
        String session = text(r, "session");
        char s = "match".equals(session) ? 'm' : "mismatch".equals(session) ? 'x' : 'u';
        String brand = client == null ? null : brand(text(client, "brand"));
        char b = brand == null ? 'u' : brand.equals("vanilla") ? 'v' : brand.equals("geyser") ? 'b' : brand.equals("other") ? 'o' : 'm';
        Boolean mismatch = localeMismatch(r);
        char l = mismatch == null ? 'u' : mismatch ? 'y' : 'n';
        Boolean fresh = newAccount(r);
        char f = fresh == null ? 'u' : fresh ? 'y' : 'n';
        char j = !bool(r, "joined") ? 'n' : bool(r, "complete") ? 'j' : 'e';
        return new String(new char[] { m, g, s, b, l, f, j });
    }

    /** Whether the locale's country differs from the looked-up country, or null when either is missing. */
    private static Boolean localeMismatch(JsonObject r) {
        JsonObject client = object(r, "client"), verdict = object(r, "verdict");
        String locale = client == null ? null : text(client, "locale"), country = verdict == null ? null : text(verdict, "country");
        if (locale == null || country == null || !locale.contains("_")) return null;
        return !locale.substring(locale.indexOf('_') + 1).equalsIgnoreCase(country);
    }

    /** New accounts only mean something once the probe has run for a week. */
    private static Boolean newAccount(JsonObject r) {
        Long days = number(r, "days_running");
        return r.has("new_acct") && days != null && days >= 7 ? bool(r, "new_acct") : null;
    }

    static Map<String, String> features(JsonObject r, Map<String, Network> networks, Map<String, Integer> skins) {
        return features(r, networks, skins, Collections.emptyMap());
    }

    /** Every signal of one login as signal → value; values come from closed sets or buckets, never free text. */
    static Map<String, String> features(JsonObject r, Map<String, Network> networks, Map<String, Integer> skins, Map<String, Integer> accounts) {
        Map<String, String> out = new LinkedHashMap<>();
        JsonObject tcp = object(r, "tcp"), ping = object(r, "ping"), client = object(r, "client"), verdict = object(r, "verdict");
        boolean joined = bool(r, "joined");
        put(out, "joined", joined);
        if (joined) put(out, "left_early", !bool(r, "complete"));
        put(out, "behind_tcp_proxy", r.has("behind_tcp_proxy") ? bool(r, "behind_tcp_proxy") : null);
        put(out, "family", number(r, "family"));
        if (tcp != null) {
            put(out, "mss_class", text(tcp, "mss_class"));
            put(out, "tcp_timestamps", tcp.has("timestamps") ? bool(tcp, "timestamps") : null);
            put(out, "tcp_sack", tcp.has("sack") ? bool(tcp, "sack") : null);
            put(out, "peer_wscale", number(tcp, "peer_wscale"));
            put(out, "tcp_rttvar", bucket(decimal(tcp, "rttvar_ms"), 2, 5, 10, 25));
            Double rtt = decimal(tcp, "rtt_ms");
            put(out, "tcp_rtt", bucket(rtt != null ? rtt : decimal(tcp, "login_rtt_ms"), 10, 25, 50, 100, 200));
        }
        if (ping != null) {
            put(out, "ping_gap", bucket(decimal(ping, "gap_ms"), 5, 10, 20, 30, 40, 60, 80, 150, 300));
            put(out, "ping_min", bucket(decimal(ping, "min_ms"), 10, 25, 50, 100, 200));
            put(out, "proxy_suspected", ping.has("proxy_suspected") ? bool(ping, "proxy_suspected") : null);
        }
        put(out, "ptr", text(r, "ptr"));
        put(out, "session_ip", text(r, "session"));
        if (client != null) {
            put(out, "vhost", text(client, "vhost"));
            put(out, "brand", brand(text(client, "brand")));
            put(out, "bedrock_os", text(client, "bedrock_os"));
            put(out, "protocol", number(client, "protocol"));
            put(out, "handshake_to_login", bucket(decimal(client, "handshake_to_login_ms"), 50, 200, 1000, 5000));
            put(out, "login_to_join", bucket(decimal(client, "login_to_join_ms"), 200, 500, 1000, 3000));
            put(out, "locale_country_mismatch", localeMismatch(r));
            String os = text(client, "bedrock_os");
            if (os != null && MOBILE.contains(os.toLowerCase(Locale.ROOT)) && "hosting".equals(label(r))) put(out, "mobile_on_hosting", true);
            String skin = text(client, "skin");
            if (skin != null && skins.getOrDefault(skin, 0) >= 3) put(out, "skin_shared_by_3plus_accounts", true);
        }
        put(out, "new_account", newAccount(r));
        // Logins of the same account in this window, so analyses can weight accounts instead of logins.
        String account = text(r, "acct");
        if (account != null && accounts.containsKey(account)) put(out, "acct_logins_window", bucket((double) accounts.get(account), 2, 3, 6));
        // How sure the label is: positive sources behind the verdict (labels are Connection Guard's own, not ground truth).
        if (verdict != null) put(out, "positive_sources", positiveSources(verdict));
        Network n = networks.get(text(r, "net"));
        if (n != null) {
            put(out, "accounts_per_net", bucket((double) n.accounts.size(), 2, 5, 20, 100));
            if (n.accounts.size() >= 5) put(out, "new_account_share_per_net", bucket((double) n.fresh.size() / n.accounts.size(), 0.2, 0.5, 0.8));
            Double spread = n.pingSpread();
            if (spread != null) put(out, "ping_spread_per_net", bucket(spread, 10, 30, 80));
        }
        return out;
    }

    static final class Network {
        final Set<String> accounts = new HashSet<>(), fresh = new HashSet<>();
        final List<Double> pings = new ArrayList<>();
        /** One exit, players from all over the world: their pings spread far wider than behind one home connection. */
        Double pingSpread() {
            if (pings.size() < 3 || accounts.size() < 3) return null;
            double mean = pings.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            return Math.sqrt(pings.stream().mapToDouble(p -> (p - mean) * (p - mean)).sum() / pings.size());
        }
    }
    static Map<String, Network> networks(List<JsonObject> records) {
        Map<String, Network> out = new HashMap<>();
        for (JsonObject r : records) {
            String account = text(r, "acct"), net = text(r, "net");
            if (account == null || net == null) continue;
            Network n = out.computeIfAbsent(net, key -> new Network());
            n.accounts.add(account);
            if (bool(r, "new_acct")) n.fresh.add(account);
            JsonObject ping = object(r, "ping");
            Double min = ping == null ? null : decimal(ping, "min_ms");
            if (min != null) n.pings.add(min);
        }
        return out;
    }
    static String positiveSources(JsonObject verdict) {
        int positive = 0;
        if (verdict.has("sources") && verdict.get("sources").isJsonArray())
            for (JsonElement e : verdict.getAsJsonArray("sources"))
                if (e.isJsonObject() && "POSITIVE".equals(text(e.getAsJsonObject(), "status"))) positive++;
        return positive >= 2 ? ">=2" : Integer.toString(positive);
    }
    static Map<String, Integer> accounts(List<JsonObject> records) {
        Map<String, Integer> out = new HashMap<>();
        for (JsonObject r : records) { String account = text(r, "acct"); if (account != null) out.merge(account, 1, Integer::sum); }
        return out;
    }
    static Map<String, Integer> skins(List<JsonObject> records) {
        Map<String, Set<String>> accounts = new HashMap<>();
        for (JsonObject r : records) {
            JsonObject client = object(r, "client");
            String skin = client == null ? null : text(client, "skin"), account = text(r, "acct");
            if (skin != null && account != null) accounts.computeIfAbsent(skin, key -> new HashSet<>()).add(account);
        }
        Map<String, Integer> out = new HashMap<>();
        accounts.forEach((skin, set) -> out.put(skin, set.size()));
        return out;
    }

    static String brand(String value) {
        if (value == null || value.isEmpty()) return null;
        String v = value.toLowerCase(Locale.ROOT);
        for (String known : BRANDS) if (v.contains(known)) return known;
        return "other";
    }
    static String bucket(Double value, double... edges) {
        if (value == null) return null;
        for (double edge : edges) if (value < edge) return "<" + format(edge);
        return ">=" + format(edges[edges.length - 1]);
    }
    private static String format(double edge) { return edge == Math.rint(edge) ? Long.toString((long) edge) : Double.toString(edge); }
    /** Values are lower case, at most 24 characters of [a-z0-9_<>=.-]; anything else would be free text. */
    private static void put(Map<String, String> out, String signal, Object value) {
        if (value == null) return;
        String v = value.toString().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_<>=.\\-]", "_");
        if (!v.isEmpty()) out.put(signal, v.length() > 24 ? v.substring(0, 24) : v);
    }
    private static JsonObject object(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null; }
    private static String text(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : null; }
    private static boolean bool(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsBoolean(); }
    private static Long number(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber() ? o.get(key).getAsLong() : null; }
    private static Double decimal(JsonObject o, String key) { return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber() ? o.get(key).getAsDouble() : null; }
}
