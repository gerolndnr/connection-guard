package com.github.gerolndnr.connectionguard.core.probe;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

class ProbeRecordsTest {
    /** Stands in for the journal's keyed hash: 16 hex digits, deterministic. */
    private static final BiFunction<String, String, String> HASH = (kind, value) -> {
        long h = 1125899906842597L;
        for (char c : (kind + "\u0000" + value).toCharArray()) h = 31 * h + c;
        return String.format(Locale.ROOT, "%016x", h);
    };
    // Sunday 20 Dec 2026, 14:37 UTC, to the minute, as ConnectionProbes writes it.
    private static final long T = 1_797_777_420L;

    /** A login as ConnectionProbes keeps it in memory: keyed hashes, locale, skin hash, minute timestamp. */
    private static JsonObject raw(String acct, String net, long t, boolean vpn) {
        return new Gson().fromJson("{\"v\":1,\"t\":" + t + ",\"days_running\":12,\"joined\":true,\"complete\":true,\"family\":4,"
                + "\"net\":\"" + net + "\",\"acct\":\"" + acct + "\",\"new_acct\":true,\"behind_tcp_proxy\":false,"
                + "\"tcp\":{\"peer_mss\":" + (vpn ? 1380 : 1452) + ",\"mss_class\":\"" + (vpn ? "wireguard" : "pppoe") + "\",\"timestamps\":true,\"sack\":true,"
                + "\"peer_wscale\":7,\"login_rtt_ms\":41.3,\"rtt_ms\":43.6,\"rttvar_ms\":31.2},"
                + "\"ping\":{\"n\":12,\"min_ms\":44,\"median_ms\":47,\"gap_ms\":1,\"proxy_suspected\":false},\"ptr\":\"residential\","
                + "\"client\":{\"protocol\":774,\"vhost\":\"name\",\"handshake_to_login_ms\":33,\"login_to_join_ms\":417,\"brand\":\"Fabric/1.21 extra\","
                + "\"locale\":\"de_DE\",\"bedrock_os\":\"GOOGLE\",\"skin\":\"aaaaaaaaaaaaaaaa\"},"
                + "\"verdict\":{\"phase\":\"LOGIN\",\"outcome\":\"" + (vpn ? "DENY" : "ALLOW") + "\",\"reason\":\"" + (vpn ? "VPN_FLAG" : "CHECKS_COMPLETE")
                + "\",\"vpn\":\"" + (vpn ? "POSITIVE" : "NEGATIVE") + "\",\"geo\":\"KNOWN\",\"flags\":[" + (vpn ? "\"VPN\"" : "") + "],"
                + "\"sources\":[{\"id\":\"proxycheck\",\"status\":\"" + (vpn ? "POSITIVE" : "NEGATIVE") + "\",\"types\":[\"VPN\"]},{\"id\":\"Bad Id!\",\"status\":\"NEGATIVE\"}],"
                + "\"asn\":3320,\"country\":\"de\"}}", JsonObject.class);
    }
    private static JsonObject clean(JsonObject raw) {
        List<JsonObject> one = Collections.singletonList(raw);
        return ProbeRecords.clean(raw, ProbeCounts.networks(one), ProbeCounts.skins(one), HASH);
    }

    @Test void aRecordKeepsTheTraitsAndNothingThatIdentifiesTheLogin() {
        JsonObject raw = raw("a1b2c3d4e5f60718", "0011223344556677", T, false);
        JsonObject r = clean(raw);
        String text = r.toString();
        assertEquals(T / 3600 * 3600, r.get("hour").getAsLong());
        assertEquals(0, r.get("hour").getAsLong() % 3600);
        for (String gone : new String[] { "\"t\"", "\"v\"", "\"locale\"", "de_DE", "\"skin\"", "a1b2c3d4e5f60718", "0011223344556677", "aaaaaaaaaaaaaaaa", "Fabric" })
            assertFalse(text.contains(gone), gone + " must not leave the server: " + text);
        assertTrue(r.get("acct").getAsString().matches("[0-9a-f]{16}"));
        assertTrue(r.get("net").getAsString().matches("[0-9a-f]{16}"));
        assertEquals("clean", r.get("label").getAsString());
        JsonObject tcp = r.getAsJsonObject("tcp");
        assertEquals(1452, tcp.get("peer_mss").getAsInt());
        assertEquals("41", tcp.get("login_rtt_ms").getAsString(), "round trips in whole milliseconds");
        assertEquals("31", tcp.get("rttvar_ms").getAsString());
        JsonObject client = r.getAsJsonObject("client");
        assertEquals("30", client.get("handshake_to_login_ms").getAsString(), "login timings to ten milliseconds");
        assertEquals("420", client.get("login_to_join_ms").getAsString());
        assertEquals("fabric", client.get("brand").getAsString());
        assertEquals("google", client.get("bedrock_os").getAsString());
        assertTrue(client.get("locale_country_match").getAsBoolean());
        assertFalse(client.get("skin_shared_3plus").getAsBoolean());
        JsonObject verdict = r.getAsJsonObject("verdict");
        assertEquals(3320, verdict.get("asn").getAsLong(), "the exact AS number");
        assertEquals("DE", verdict.get("country").getAsString());
        assertEquals(1, verdict.getAsJsonArray("sources").size(), "a source id that is not a plain id is left out");
        assertEquals(1, r.get("net_accounts").getAsInt());
    }

    @Test void pseudonymsHoldForOneWeekAndChangeWithTheNext() {
        JsonObject monday = clean(raw("a1b2c3d4e5f60718", "0011223344556677", T - 6 * 86_400, false));
        JsonObject sunday = clean(raw("a1b2c3d4e5f60718", "0011223344556677", T, false));
        JsonObject nextMonday = clean(raw("a1b2c3d4e5f60718", "0011223344556677", T + 86_400, false));
        assertEquals("2026-W51", ProbeRecords.week(T / 3600 * 3600));
        assertEquals(monday.get("acct"), sunday.get("acct"));
        assertEquals(monday.get("net"), sunday.get("net"));
        assertNotEquals(sunday.get("acct"), nextMonday.get("acct"));
        assertNotEquals(sunday.get("net"), nextMonday.get("net"));
        assertNotEquals(sunday.get("acct"), sunday.get("net"), "account and block never share a pseudonym");
    }

    /** Every field a cleaned record can carry is one the cloud accepts: the shared fixture lists each once. */
    @Test void everyFieldIsInTheCloudsSchema() throws IOException {
        Set<String> allowed = new TreeSet<>();
        try (InputStream in = getClass().getResourceAsStream("/cloud-protocol/probe-records-request.json")) {
            JsonObject fixture = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
            assertEquals(ProbeRecords.SCHEMA, fixture.get("schema").getAsInt());
            for (JsonElement e : fixture.getAsJsonArray("records")) paths("", e, allowed);
        }
        JsonObject vpn = raw("a1", "n1", T, true), clean = raw("a2", "n2", T, false);
        List<JsonObject> window = new ArrayList<>();
        window.add(vpn); window.add(clean);
        for (int i = 0; i < 5; i++) window.add(raw("x" + i, "n2", T, false)); // net_new_share needs five accounts
        Map<String, ProbeCounts.Network> nets = ProbeCounts.networks(window);
        for (JsonObject r : window) nets.get(ProbeRecordsTest.text(r, "net")).pings.add(40.0 + window.indexOf(r));
        Set<String> produced = new TreeSet<>();
        for (JsonObject r : window) paths("", ProbeRecords.clean(r, nets, ProbeCounts.skins(window), HASH), produced);
        assertTrue(produced.contains("net_new_share") && produced.contains("net_ping_spread_ms"), produced.toString());
        produced.removeAll(allowed);
        assertTrue(produced.isEmpty(), "fields the cloud does not know: " + produced);
    }
    private static String text(JsonObject o, String key) { return o.get(key).getAsString(); }
    private static void paths(String prefix, JsonElement e, Set<String> out) {
        if (e.isJsonObject()) for (Map.Entry<String, JsonElement> f : e.getAsJsonObject().entrySet()) {
            String p = prefix.isEmpty() ? f.getKey() : prefix + "." + f.getKey();
            out.add(p); paths(p, f.getValue(), out);
        } else if (e.isJsonArray()) for (JsonElement item : e.getAsJsonArray()) paths(prefix + "[]", item, out);
    }

    @Test void theWindowIsQueuedWhenItClosesAndOnlyWhileWanted() {
        AtomicBoolean wanted = new AtomicBoolean(true);
        ProbeRecords records = new ProbeRecords(HASH, wanted::get);
        ProbeCounts counts = new ProbeCounts();
        counts.records(records);
        for (int i = 0; i < 6; i++) counts.add(raw("a" + i, "n1", T, i < 2));
        assertNotNull(counts.drain());
        assertEquals(6, records.queued());
        wanted.set(false);
        for (int i = 0; i < 6; i++) counts.add(raw("a" + i, "n1", T, false));
        assertNotNull(counts.drain(), "the counts go on without the records");
        assertEquals(6, records.queued());
        records.flush(request -> { fail("nothing is sent while not wanted"); return null; }, System.currentTimeMillis());
        assertEquals(0, records.queued(), "turned off, the queue is forgotten");
    }

    private static ProbeRecords filled(int logins, AtomicBoolean wanted) {
        ProbeRecords records = new ProbeRecords(HASH, wanted::get);
        List<JsonObject> window = new ArrayList<>();
        for (int i = 0; i < logins; i++) window.add(raw("a" + i, "n" + (i % 7), T, i % 3 == 0));
        records.offer(window, ProbeCounts.networks(window), ProbeCounts.skins(window), System.currentTimeMillis());
        return records;
    }
    private static JsonObject ok(int stored, boolean overLimit) {
        return new Gson().fromJson("{\"stored\":" + stored + ",\"dropped\":0,\"over_limit\":" + overLimit + "}", JsonObject.class);
    }

    @Test void batchesOfAThousandAndARetryKeepsItsBatchId() {
        ProbeRecords records = filled(2500, new AtomicBoolean(true));
        assertEquals(2500, records.queued());
        List<JsonObject> seen = new ArrayList<>();
        records.flush(request -> { seen.add(request); return new ProbeRecords.Reply(503, null); }, System.currentTimeMillis());
        assertEquals(1, seen.size(), "a failed batch stops this flush");
        assertEquals(1000, seen.get(0).getAsJsonArray("records").size());
        assertEquals(1, seen.get(0).get("schema").getAsInt());
        String first = seen.get(0).get("batch_id").getAsString();
        assertTrue(first.matches("[A-Za-z0-9_-]{8,64}"), first);
        records.flush(request -> {
            seen.add(request);
            return new ProbeRecords.Reply(200, ok(request.getAsJsonArray("records").size(), false));
        }, System.currentTimeMillis());
        assertEquals(first, seen.get(1).get("batch_id").getAsString(), "the retry is the same batch");
        assertEquals(4, seen.size());
        assertEquals(500, seen.get(3).getAsJsonArray("records").size());
        assertEquals(2500, records.sent());
        assertEquals(0, records.queued());
    }

    @Test void aCloudWithoutRecordsTurnsThemOffUntilRestart() {
        ProbeRecords records = filled(10, new AtomicBoolean(true));
        records.flush(request -> new ProbeRecords.Reply(404, null), System.currentTimeMillis());
        assertTrue(records.unsupported());
        assertFalse(records.active());
        assertEquals(0, records.queued());
    }

    @Test void theDailyLimitDropsTheRestAndUnlinkingDropsEverything() {
        ProbeRecords limited = filled(2500, new AtomicBoolean(true));
        limited.flush(request -> new ProbeRecords.Reply(200, ok(0, true)), System.currentTimeMillis());
        assertEquals(0, limited.queued());
        assertEquals(2500, limited.dropped());
        ProbeRecords unlinked = filled(10, new AtomicBoolean(true));
        unlinked.flush(request -> new ProbeRecords.Reply(403, null), System.currentTimeMillis());
        assertEquals(0, unlinked.queued());
        assertTrue(unlinked.active(), "403 is no reason to stop for good");
    }

    @Test void aBatchThatKeepsFailingOrGrowsOldIsDropped() {
        ProbeRecords records = filled(10, new AtomicBoolean(true));
        for (int i = 0; i < ProbeRecords.MAX_ATTEMPTS; i++)
            records.flush(request -> { throw new IOException("offline"); }, System.currentTimeMillis());
        assertEquals(0, records.queued());
        assertEquals(10, records.dropped());
        ProbeRecords old = filled(10, new AtomicBoolean(true));
        old.flush(request -> { fail("too old to send"); return null; }, System.currentTimeMillis() + ProbeRecords.MAX_AGE_MILLIS + 1);
        assertEquals(0, old.queued());
    }

    @Test void theQueueHoldsAtMostTwoWindows() {
        ProbeRecords records = new ProbeRecords(HASH, () -> true);
        for (int w = 0; w < 3; w++) {
            List<JsonObject> window = new ArrayList<>();
            for (int i = 0; i < ProbeCounts.MAX_RECORDS; i++) window.add(raw("a" + i, "n1", T, false));
            records.offer(window, ProbeCounts.networks(window), ProbeCounts.skins(window), System.currentTimeMillis());
        }
        assertEquals(ProbeRecords.MAX_QUEUED, records.queued());
        assertEquals(ProbeCounts.MAX_RECORDS, records.dropped());
    }

    @Test void aRecordThatCannotBeCleanedIsLeftOut() {
        ProbeRecords records = new ProbeRecords((kind, value) -> { throw new IllegalStateException("no key"); }, () -> true);
        List<JsonObject> window = Collections.singletonList(raw("a1", "n1", T, false));
        records.offer(window, ProbeCounts.networks(window), ProbeCounts.skins(window), System.currentTimeMillis());
        assertEquals(0, records.queued());
        assertEquals(1, records.dropped());
    }
}
