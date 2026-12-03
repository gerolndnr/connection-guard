package com.github.gerolndnr.connectionguard.core.probe;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class ProbeCountsTest {
    @TempDir Path dir;

    private static JsonObject record(String json) { return new Gson().fromJson(json, JsonObject.class); }
    private static Map<String, Long> counts(JsonObject window) {
        Map<String, Long> out = new TreeMap<>();
        for (JsonElement e : window.getAsJsonArray("counts")) {
            JsonObject j = e.getAsJsonObject();
            out.put(j.get("s").getAsString() + "|" + j.get("v").getAsString() + "|" + j.get("l").getAsString(), j.get("n").getAsLong());
        }
        return out;
    }

    @Test void labelsFollowConnectionGuardsVerdict() {
        assertEquals("unlabelled", ProbeCounts.label(record("{}")));
        assertEquals("vpn", ProbeCounts.label(record("{\"verdict\":{\"vpn\":\"POSITIVE\",\"sources\":[]}}")));
        assertEquals("vpn", ProbeCounts.label(record("{\"verdict\":{\"vpn\":\"UNKNOWN\",\"sources\":[{\"status\":\"POSITIVE\",\"types\":[\"PROXY\"]}]}}")));
        assertEquals("hosting", ProbeCounts.label(record("{\"verdict\":{\"vpn\":\"NEGATIVE\",\"sources\":[{\"status\":\"NEGATIVE\",\"types\":[\"HOSTING\"]}]}}")));
        assertEquals("clean", ProbeCounts.label(record("{\"verdict\":{\"vpn\":\"NEGATIVE\",\"sources\":[]}}")));
        assertEquals("unlabelled", ProbeCounts.label(record("{\"verdict\":{\"vpn\":\"EXEMPT\",\"sources\":[]}}")));
    }

    @Test void aWindowCountsSignalValuesPerLabelIncludingPerNetworkSignals() {
        ProbeCounts counts = new ProbeCounts();
        // Three accounts behind one network, far apart in ping, one skin shared: a typical shared exit.
        for (int i = 0; i < 3; i++) counts.add(record("{\"joined\":true,\"complete\":true,\"family\":4,\"net\":\"n1\",\"acct\":\"a" + i
                + "\",\"tcp\":{\"mss_class\":\"wireguard\",\"timestamps\":true,\"rttvar_ms\":3.0},\"ping\":{\"min_ms\":" + (20 + i * 90)
                + ",\"gap_ms\":55,\"proxy_suspected\":true},\"client\":{\"brand\":\"Fabric 0.16\",\"locale\":\"de_de\",\"skin\":\"s1\",\"protocol\":774},"
                + "\"verdict\":{\"vpn\":\"POSITIVE\",\"country\":\"NL\",\"sources\":[]}}"));
        counts.add(record("{\"joined\":true,\"complete\":false,\"family\":6,\"net\":\"n2\",\"acct\":\"b\",\"client\":{\"brand\":\"\\u00e4\\ud83d\\ude00weird\","
                + "\"bedrock_os\":\"GOOGLE\"},\"verdict\":{\"vpn\":\"NEGATIVE\",\"sources\":[{\"status\":\"NEGATIVE\",\"types\":[\"HOSTING\"]}]}}"));
        counts.add(record("{\"joined\":false,\"complete\":false,\"family\":4,\"net\":\"n3\"}"));
        assertEquals(5, counts.size());
        JsonObject window = counts.drain();
        assertEquals(5, window.get("logins").getAsLong());
        Map<String, Long> c = counts(window);
        assertEquals(3, c.get("all|all|vpn")); assertEquals(1, c.get("all|all|hosting")); assertEquals(1, c.get("all|all|unlabelled"));
        assertEquals(3, c.get("mss_class|wireguard|vpn"));
        assertEquals(3, c.get("ping_gap|<60|vpn"));
        assertEquals(1, window.get("schema").getAsInt());
        // The three VPN logins share one combination; the two single ones wait until two more logins have theirs.
        assertEquals(3, c.get("joint|t2umyuj|vpn"));
        assertEquals(1, c.keySet().stream().filter(key -> key.startsWith("joint|")).count());
        assertEquals(2, counts.waitingCombinations());
        assertEquals(3, c.get("acct_logins_window|<2|vpn"));
        assertEquals(3, c.get("positive_sources|0|vpn"));
        assertEquals(3, c.get("brand|fabric|vpn"));
        assertEquals(1, c.get("brand|other|hosting"), "free text never leaves: unknown brands are 'other'");
        assertEquals(3, c.get("locale_country_mismatch|true|vpn"));
        assertEquals(3, c.get("skin_shared_by_3plus_accounts|true|vpn"));
        assertEquals(3, c.get("accounts_per_net|<5|vpn"));
        assertEquals(3, c.get("ping_spread_per_net|<80|vpn"));
        assertEquals(1, c.get("mobile_on_hosting|true|hosting"));
        assertEquals(1, c.get("left_early|true|hosting"));
        assertEquals(1, c.get("joined|false|unlabelled"));
        assertFalse(c.containsKey("new_account|true|vpn"), "new accounts count only after a week");
        for (String key : c.keySet()) assertTrue(key.matches("[a-z0-9_]{1,40}\\|[a-z0-9_<>=.\\-]{1,24}\\|(vpn|hosting|clean|unlabelled)"), key);
        String text = window.toString();
        assertFalse(text.contains("n1") || text.contains("\"a1\"") || text.contains("s1") || text.contains("de_de"), text);
        assertEquals(0, counts.size(), "records are forgotten once drained");
    }

    @Test void jointCodesNameEachCoarseSignal() {
        assertEquals("s0mvnnj", ProbeCounts.joint(record("{\"joined\":true,\"complete\":true,\"days_running\":9,\"new_acct\":false,\"session\":\"match\","
                + "\"tcp\":{\"mss_class\":\"standard\"},\"ping\":{\"gap_ms\":4},\"client\":{\"brand\":\"vanilla\",\"locale\":\"de_de\"},"
                + "\"verdict\":{\"country\":\"DE\"}}")));
        assertEquals("t3xbuye", ProbeCounts.joint(record("{\"joined\":true,\"complete\":false,\"days_running\":9,\"new_acct\":true,\"session\":\"mismatch\","
                + "\"tcp\":{\"mss_class\":\"wireguard\"},\"ping\":{\"gap_ms\":120},\"client\":{\"brand\":\"Geyser\"}}")));
        assertEquals("a1uouun", ProbeCounts.joint(record("{\"joined\":false,\"session\":\"skipped\",\"tcp\":{\"mss_class\":\"ds_lite\"},"
                + "\"ping\":{\"gap_ms\":25},\"client\":{\"brand\":\"weird\"}}")));
        assertEquals("uuuuuun", ProbeCounts.joint(record("{}")));
    }

    @Test void rareCombinationsWaitUntilThreeLoginsHaveThemOrAreSuppressed() {
        ProbeCounts counts = new ProbeCounts();
        String rare = "{\"joined\":true,\"complete\":true,\"session\":\"mismatch\",\"tcp\":{\"mss_class\":\"tunnel\"}}";
        String common = "{\"joined\":true,\"complete\":true,\"tcp\":{\"mss_class\":\"standard\"}}";
        counts.add(record(rare)); for (int i = 0; i < 4; i++) counts.add(record(common));
        Map<String, Long> first = counts(counts.drain());
        assertEquals(4, first.get("joint|suuuuuj|unlabelled"));
        assertNull(first.get("joint|tuxuuuj|unlabelled"), "one login with this combination is not sent");
        assertEquals(1, first.get("mss_class|tunnel|unlabelled"), "single-signal counts are unaffected");
        for (int w = 0; w < 2; w++) { counts.add(record(rare)); for (int i = 0; i < 4; i++) counts.add(record(common)); }
        Map<String, Long> second = counts(counts.drain());
        assertEquals(3, second.get("joint|tuxuuuj|unlabelled"), "sent once three logins had it, across windows");
        // A combination that never reaches three is counted as suppressed after JOINT_CARRY_WINDOWS windows.
        counts.add(record("{\"joined\":false,\"tcp\":{\"mss_class\":\"pppoe\"}}"));
        Long suppressed = null;
        for (int w = 0; w < ProbeCounts.JOINT_CARRY_WINDOWS && suppressed == null; w++) {
            for (int i = 0; i < 5; i++) counts.add(record(common));
            suppressed = counts(counts.drain()).get("joint|_suppressed|unlabelled");
        }
        assertEquals(1L, suppressed);
        assertEquals(0, counts.waitingCombinations());
    }

    @Test void foldingKeepsEverySignalsTotalPerLabel() {
        Map<String, Long> c = new TreeMap<>();
        for (int v = 0; v < 400; v++) { c.put("protocol|" + v + "|vpn", (long) v + 1); c.put("protocol|" + v + "|clean", 2L); }
        c.put("mss_class|standard|clean", 7L); c.put("mss_class|tunnel|vpn", 3L); c.put("all|all|vpn", 9L);
        long vpn = c.entrySet().stream().filter(e -> e.getKey().startsWith("protocol|") && e.getKey().endsWith("|vpn")).mapToLong(Map.Entry::getValue).sum();
        ProbeCounts.fold(c, 600);
        assertTrue(c.size() <= 600, String.valueOf(c.size()));
        assertEquals(vpn, c.entrySet().stream().filter(e -> e.getKey().startsWith("protocol|") && e.getKey().endsWith("|vpn")).mapToLong(Map.Entry::getValue).sum());
        assertEquals(800L, c.entrySet().stream().filter(e -> e.getKey().startsWith("protocol|") && e.getKey().endsWith("|clean")).mapToLong(Map.Entry::getValue).sum());
        assertTrue(c.containsKey("protocol|" + ProbeCounts.OTHER + "|vpn"));
        assertTrue(c.containsKey("protocol|399|vpn"), "the most frequent values stay");
        assertEquals(7L, c.get("mss_class|standard|clean")); assertEquals(9L, c.get("all|all|vpn"));
    }

    @Test void beyondTheRecordLimitAWindowKeepsAUniformSample() {
        ProbeCounts counts = new ProbeCounts(new Random(7));
        int total = ProbeCounts.MAX_RECORDS * 3;
        for (int i = 0; i < total; i++) counts.add(record("{\"joined\":true,\"complete\":true,\"family\":" + (i < total / 2 ? 4 : 6) + "}"));
        assertEquals(ProbeCounts.MAX_RECORDS, counts.size());
        JsonObject window = counts.drain();
        assertEquals(total, window.get("logins").getAsLong());
        assertEquals(total - ProbeCounts.MAX_RECORDS, window.get("overflow").getAsLong());
        Map<String, Long> c = counts(window);
        // First come, first kept would give only IPv4 logins; the sample keeps both halves.
        double share = c.get("family|6|unlabelled") / (double) ProbeCounts.MAX_RECORDS;
        assertTrue(share > 0.45 && share < 0.55, String.valueOf(share));
    }

    @Test void smallWindowsWaitAndFailedSyncsComeBack() {
        ProbeCounts counts = new ProbeCounts();
        for (int i = 0; i < 4; i++) counts.add(record("{\"joined\":true,\"complete\":true,\"tcp\":{\"mss_class\":\"standard\"}}"));
        assertNull(counts.drain(), "four logins say too much about each one");
        counts.add(record("{\"joined\":true,\"complete\":true,\"tcp\":{\"mss_class\":\"pppoe\"}}"));
        JsonObject window = counts.drain();
        assertEquals(5, window.get("logins").getAsLong());
        counts.restore(window);
        counts.add(record("{\"joined\":true,\"complete\":true,\"tcp\":{\"mss_class\":\"standard\"}}"));
        Map<String, Long> again = counts(counts.drain());
        assertEquals(5, again.get("mss_class|standard|unlabelled"));
        assertEquals(1, again.get("mss_class|pppoe|unlabelled"));
        assertEquals(6, again.get("all|all|unlabelled"));
        assertEquals(5, again.get("joint|suuuuuj|unlabelled"), "a restored combination row comes back too");
        counts.add(record("{}")); counts.clear();
        assertNull(counts.drain());
    }

    @Test void sessionCheckResultsAreCountedAndAPlayerWhoLeavesWaitsForThem() throws Exception {
        ProbeJournal journal = new ProbeJournal(dir.resolve("experiments"), warning -> fail(warning), false);
        ProbeCounts counts = new ProbeCounts();
        ConnectionProbes probes = new ConnectionProbes(40, line -> { }, journal, false, false, counts, () -> true);
        InetAddress address = InetAddress.getByName("192.0.2.8");
        // Answered before the player left.
        for (int i = 0; i < 3; i++) {
            UUID player = UUID.randomUUID();
            probes.preLogin("192.0.2.8|" + i, address, new Object(), 774, "mc.example.org");
            probes.sessionStarted("192.0.2.8|" + i);
            probes.joined(player, "P" + i, "192.0.2.8|" + i, address, false, false, new Object());
            probes.session("192.0.2.8|" + i, i == 0 ? SessionCheck.Result.MISMATCH : SessionCheck.Result.MATCH);
            probes.left(player);
        }
        assertEquals(3, counts.size());
        // Left while Mojang was still asked: finished by the expiry timer once the answer is in.
        UUID quick = UUID.randomUUID();
        probes.preLogin("192.0.2.8|7", address, new Object(), 774, "mc.example.org");
        probes.sessionStarted("192.0.2.8|7");
        probes.joined(quick, "Quick", "192.0.2.8|7", address, false, false, new Object());
        probes.left(quick);
        assertEquals(3, counts.size(), "waits for the session check");
        probes.session("192.0.2.8|7", SessionCheck.Result.MISMATCH);
        probes.expire();
        assertEquals(4, counts.size());
        // No answer within ten seconds: finished without one.
        UUID slow = UUID.randomUUID();
        probes.preLogin("192.0.2.8|8", address, new Object(), 774, "mc.example.org");
        probes.sessionStarted("192.0.2.8|8");
        probes.joined(slow, "Slow", "192.0.2.8|8", address, false, false, new Object());
        probes.left(slow);
        probes.expire(System.currentTimeMillis() + ConnectionProbes.SESSION_WAIT_MILLIS + 1);
        assertEquals(5, counts.size());
        Map<String, Long> window = counts(counts.drain());
        assertEquals(2L, window.get("session_ip|mismatch|unlabelled"));
        assertEquals(2L, window.get("session_ip|match|unlabelled"));
        assertEquals(4L, window.entrySet().stream().filter(e -> e.getKey().startsWith("session_ip|")).mapToLong(Map.Entry::getValue).sum(),
                "the slow login has no result");
        assertEquals(5L, window.get("all|all|unlabelled"));
        journal.close();
    }

    @Test void anInactiveProbeTouchesNothingAndCountingStartsAndStopsWithTheSwitch() throws Exception {
        Path experiments = dir.resolve("experiments");
        ProbeJournal journal = new ProbeJournal(experiments, warning -> fail(warning), false);
        ProbeCounts counts = new ProbeCounts();
        AtomicBoolean contributing = new AtomicBoolean();
        ConnectionProbes probes = new ConnectionProbes(40, line -> fail("only explicit probes log"), journal, false, false, counts, contributing::get);
        InetAddress address = InetAddress.getByName("192.0.2.7");
        UUID player = UUID.randomUUID();
        assertFalse(probes.active());
        probes.handshake("192.0.2.7|1");
        probes.preLogin("192.0.2.7|1", address, new Object(), 774, "mc.example.org");
        probes.joined(player, "Steve", "192.0.2.7|1", address, false, false, new Object());
        assertFalse(probes.probing(player));
        assertFalse(Files.exists(experiments), "nothing is written while the probe is inactive");
        contributing.set(true);
        assertTrue(probes.active());
        for (int i = 0; i < 5; i++) {
            UUID next = UUID.randomUUID();
            probes.preLogin("192.0.2.7|" + i, address, new Object(), 774, "mc.example.org");
            probes.joined(next, "P" + i, "192.0.2.7|" + i, address, false, false, new Object());
            probes.left(next);
        }
        assertEquals(5, counts.size());
        assertTrue(Files.exists(experiments.resolve("key")));
        journal.close();
        try (java.util.stream.Stream<Path> files = Files.list(experiments)) {
            assertFalse(files.anyMatch(f -> f.getFileName().toString().endsWith(".jsonl")), "counting alone writes no journal lines");
        }
        contributing.set(false);
        UUID late = UUID.randomUUID();
        probes.joined(late, "Late", "192.0.2.7|99", address, false, false, new Object());
        assertFalse(probes.probing(late));
        assertTrue(probes.describe().stream().anyMatch(line -> line.startsWith("Counts for Connection Guard Intel: off")));
    }
}
