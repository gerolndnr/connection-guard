package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.api.v1.*;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.*;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.github.gerolndnr.connectionguard.core.extensions.DecisionObservers;
import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** End-to-end against an in-process fake of the cloud API, using the shared protocol fixtures. */
@Timeout(20)
class CloudSyncTest {
    @TempDir Path dir;
    private HttpServer server;
    private final BlockingQueue<JsonObject> syncs = new LinkedBlockingQueue<>();
    private final BlockingQueue<JsonObject> probeRecordBatches = new LinkedBlockingQueue<>();
    private volatile int probeRecordsStatus = 200;
    private volatile String syncResponse;
    private volatile int syncStatus = 200;
    private volatile int installs;
    private volatile CountDownLatch installEntered, installRelease;

    @BeforeEach void start() throws IOException {
        CloudSync.newInstallDelaySeconds = 3600; // tests drive every sync themselves
        NetworkSignals.windowMillis = 0;
        CloudSync.setConsole(null);
        CloudSync.resetErrorReportsForTest();
        DecisionObservers.closeAll();
        ConnectionGuard.applySettings(GuardSettings.defaults());
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/installs", ex -> {
            installs++;
            if (installEntered != null) {
                installEntered.countDown();
                try { assertTrue(installRelease.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            byte[] out = ("{\"install_id\":\"ins_AAAAAAAAAAAAAAAAAAAAAAAA\",\"secret\":\"cgs_" + repeat('s', 48) + "\","
                    + "\"link_code\":\"7KQM-4P2X\",\"link_url\":\"https://app.connectionguard.net/link/7KQM-4P2X\",\"claimed\":false,\"next_sync_in\":60}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(201, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.createContext("/v1/sync", ex -> {
            assertEquals("Bearer ins_AAAAAAAAAAAAAAAAAAAAAAAA.cgs_" + repeat('s', 48), ex.getRequestHeaders().getFirst("Authorization"));
            assertEquals("gzip", ex.getRequestHeaders().getFirst("Content-Encoding"));
            try (Reader r = new InputStreamReader(new GZIPInputStream(ex.getRequestBody()), StandardCharsets.UTF_8)) {
                syncs.add(new Gson().fromJson(r, JsonObject.class));
            }
            byte[] out = syncResponse.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(syncStatus, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.createContext("/v1/probe/records", ex -> {
            assertEquals("Bearer ins_AAAAAAAAAAAAAAAAAAAAAAAA.cgs_" + repeat('s', 48), ex.getRequestHeaders().getFirst("Authorization"));
            JsonObject batch;
            try (Reader r = new InputStreamReader(new GZIPInputStream(ex.getRequestBody()), StandardCharsets.UTF_8)) {
                batch = new Gson().fromJson(r, JsonObject.class);
            }
            probeRecordBatches.add(batch);
            byte[] out = ("{\"stored\":" + batch.getAsJsonArray("records").size() + ",\"dropped\":0,\"over_limit\":false}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(probeRecordsStatus, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.start();
        syncResponse = unclaimed();
    }

    @AfterEach void stop() {
        CloudSync.newInstallDelaySeconds = 1;
        NetworkSignals.windowMillis = java.util.concurrent.TimeUnit.HOURS.toMillis(6);
        CloudSync.stop();
        CloudSync.setConsole(null);
        CloudSync.setReloadHook(null);
        server.stop(0);
        DecisionObservers.closeAll();
    }

    private static String repeat(char c, int n) { char[] a = new char[n]; Arrays.fill(a, c); return new String(a); }
    /** Records what CloudSync tells the console, in order. */
    static final class ConsoleRecorder implements CloudConsole {
        final List<String> links = new CopyOnWriteArrayList<>();
        final List<String> events = new CopyOnWriteArrayList<>();
        @Override public void off(String reason) { events.add("off " + reason); }
        @Override public void on(String host) { events.add("on " + host); }
        @Override public void link(String url) { links.add(url); events.add("link " + url); }
        @Override public void linked(String networkName, boolean justLinked) { events.add("linked " + networkName + " just=" + justLinked); }
        volatile boolean restarting;
        @Override public boolean restarting() { return restarting; }
    }
    private static String unclaimed() {
        return "{\"next_sync_in\":60,\"live\":false,\"claimed\":false,\"network_name\":null,\"link_code\":\"7KQM-4P2X\","
                + "\"link_url\":\"https://app.connectionguard.net/link/7KQM-4P2X\",\"accept_events\":false,\"commands\":[]}";
    }
    private static String fixture(String name) throws IOException {
        try (InputStream in = CloudSyncTest.class.getResourceAsStream("/cloud-protocol/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void startSync(Map<String, Object> extra) {
        Map<String, Object> config = new HashMap<>(extra);
        config.put("cloud.endpoint", "http://127.0.0.1:" + server.getAddress().getPort());
        CloudSync.start(dir, config::get, Platform.VELOCITY, "Velocity 3.4.0", "0.5.0-test", Logger.getLogger("test"));
    }

    private static DecisionObservation observation(Outcome outcome, Reason reason, Flag... flags) {
        DetectionMetadata meta = new DetectionMetadata(Collections.emptyMap(), 64500L, "Example Hosting", null, "NL", 88, null);
        Source source = new Source("proxycheck", Scope.VPN, new DetectionObservation(DetectionObservation.Status.POSITIVE,
                DetectionObservation.Reason.NONE, meta, 0, null), 170, true, false);
        Source geo = new Source("geo.IpApiGeoProvider", Scope.GEO, new DetectionObservation(DetectionObservation.Status.NEGATIVE,
                DetectionObservation.Reason.NONE, meta, 0, null), 40, false, true);
        EnumSet<Flag> set = EnumSet.noneOf(Flag.class); set.addAll(Arrays.asList(flags));
        return new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, IdentityTrust.AUTHENTICATED,
                UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5"), "203.0.113.24", outcome, reason, Check.POSITIVE, Check.KNOWN,
                System.currentTimeMillis(), 182, false, set, Arrays.asList(source, geo), Collections.emptyList());
    }

    private static void awaitDelivered(long expected) throws InterruptedException {
        for (int i = 0; i < 200 && DecisionObservers.delivered() < expected; i++) Thread.sleep(10);
    }
    private static void awaitErrorBuffered() throws InterruptedException {
        for (int i = 0; i < 500 && PluginErrorReports.bufferedForTest() == 0; i++) Thread.sleep(10);
        assertTrue(PluginErrorReports.bufferedForTest() > 0, "The background collector has finished before testing the next sync.");
    }

    @Test void disabledMeansNoRequestAtAll() {
        Map<String, Object> off = new HashMap<>(); off.put("cloud.enabled", false);
        startSync(off);
        CloudSync.runOnceForTest();
        assertEquals(0, installs);
        assertFalse(CloudSync.isRunning());
        assertEquals(-1, DecisionObservers.captureGeneration(), "no capture work when the cloud is off");
    }

    @Test void freshInstallShowsOnlyItsPersonalLinkAndOnlyNewCodesAgain() {
        ConsoleRecorder console = new ConsoleRecorder();
        CloudSync.setConsole(console);
        startSync(Collections.emptyMap());
        assertTrue(console.links.isEmpty(), "no bare dashboard address before the personal link exists");
        assertFalse(CloudSync.takeJoinNotice(UUID.randomUUID(), true, false).isPresent());
        CloudSync.runOnceForTest();
        assertEquals(1, console.links.size());
        assertEquals("https://app.connectionguard.net/link/7KQM-4P2X?src=console", console.links.get(0));
        CloudSync.runOnceForTest();
        assertEquals(1, console.links.size());
        syncResponse = unclaimed().replace("7KQM-4P2X", "9ABC-2DEF");
        CloudSync.runOnceForTest();
        assertEquals(2, console.links.size());
        assertTrue(console.links.get(1).contains("9ABC-2DEF?src=console"));
        syncResponse = linkedWithConfig("null");
        CloudSync.runOnceForTest();
        assertEquals(2, console.links.size());
        assertFalse(CloudSync.linkUrl("console").isPresent());
        assertTrue(console.events.get(console.events.size() - 1).endsWith("just=true"), "linking while running is announced as such");
        assertFalse(CloudSync.takeJoinNotice(UUID.randomUUID(), true, false).isPresent());
    }

    @Test void cloudStartPrintsNoPrivacyNoticeAndKeepsNoNoticeMarkers() throws Exception {
        ConsoleRecorder console = new ConsoleRecorder();
        CloudSync.setConsole(console);
        List<String> logged = new CopyOnWriteArrayList<>();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) { logged.add(record.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        };
        Logger logger = Logger.getLogger("test"); logger.addHandler(handler);
        try { startSync(Collections.emptyMap()); }
        finally { logger.removeHandler(handler); }
        assertEquals("on 127.0.0.1", console.events.get(0));
        assertTrue(logged.stream().noneMatch(line -> line.startsWith("Connection Guard Cloud is on") || line.startsWith("Connection Guard error reports are on")
                || line.startsWith("Connection Guard shares network signals")), logged.toString());
        assertFalse(Files.exists(dir.resolve("cloud/notice-v1")));
        assertFalse(Files.exists(dir.resolve("cloud/error-reports-notice-v1")));
        CloudSync.stop(); startSync(Collections.emptyMap());
        assertEquals("on 127.0.0.1", console.events.get(console.events.size() - 1));
    }

    @Test void newInstallRegistersRightAwaySoItsLinkIsReadyAtStartup() throws Exception {
        CloudSync.newInstallDelaySeconds = 0;
        ConsoleRecorder console = new ConsoleRecorder();
        CloudSync.setConsole(console);
        startSync(Collections.emptyMap());
        for (int i = 0; i < 300 && console.links.isEmpty(); i++) Thread.sleep(10);
        assertEquals(1, installs);
        assertEquals(1, console.links.size());
    }

    @Test void aRestartWithoutIdentityWaitsLikeAKnownOne() throws Exception {
        // An earlier registration failed (here: never ran). While the server is still starting nothing waits for the
        // link, so the first request keeps the spread-out delay instead of landing in the first seconds of the start.
        CloudSync.newInstallDelaySeconds = 0;
        ConsoleRecorder console = new ConsoleRecorder();
        console.restarting = true;
        CloudSync.setConsole(console);
        startSync(Collections.emptyMap());
        Thread.sleep(300);
        assertEquals(0, installs);
        assertTrue(console.links.isEmpty());
        // Once the server runs, switching the Cloud on again registers at once.
        console.restarting = false;
        CloudSync.stop(); startSync(Collections.emptyMap());
        for (int i = 0; i < 300 && console.links.isEmpty(); i++) Thread.sleep(10);
        assertEquals(1, installs);
    }

    @Test void switchedOffCloudTellsTheConsoleWhy() {
        ConsoleRecorder console = new ConsoleRecorder();
        CloudSync.setConsole(console);
        startSync(Collections.singletonMap("cloud.enabled", false));
        assertEquals(Collections.singletonList("off cloud.enabled: false"), console.events);
    }

    @Test void joinHintIsOncePerStaffAcrossReloadsAndCleanRestartsAndIsLocalOnly() throws Exception {
        UUID staff = UUID.randomUUID(), other = UUID.randomUUID();
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        assertFalse(CloudSync.takeJoinNotice(staff, false, false).isPresent());
        assertFalse(CloudSync.takeJoinNotice(staff, true, true).isPresent());
        CloudLinkNotice notice = CloudSync.takeJoinNotice(staff, true, false).get();
        assertEquals("https://app.connectionguard.net/link/7KQM-4P2X?src=join", notice.url);
        assertFalse(CloudSync.takeJoinNotice(staff, true, false).isPresent());
        startSync(Collections.emptyMap()); // reload reuses the running link
        assertFalse(CloudSync.takeJoinNotice(staff, true, false).isPresent());
        CloudSync.stop(); // guarantees a clean local flush even if a background save is still queued
        String stored = new String(Files.readAllBytes(dir.resolve("cloud/staff-dashboard-notices-v1.json")), StandardCharsets.UTF_8);
        assertFalse(stored.contains(staff.toString()));
        assertFalse(stored.contains("7KQM-4P2X"));
        startSync(Collections.emptyMap());
        assertTrue(CloudSync.awaitingLinkState());
        assertFalse(CloudSync.takeJoinNotice(other, true, false).isPresent());
        CloudSync.runOnceForTest();
        assertFalse(CloudSync.takeJoinNotice(staff, true, false).isPresent());
        assertTrue(CloudSync.takeJoinNotice(other, true, false).isPresent());
        syncs.clear(); CloudSync.runOnceForTest();
        String payload = syncs.poll(5, TimeUnit.SECONDS).toString();
        assertFalse(payload.contains(staff.toString()));
        assertFalse(payload.contains(other.toString()));
        assertFalse(payload.contains("staff-dashboard"));
        assertFalse(payload.contains("src=join"));
    }

    @Test void returningLinkedInstallWaitsForActualStateAndStaysQuiet() {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest(); CloudSync.stop();
        ConsoleRecorder console = new ConsoleRecorder();
        CloudSync.setConsole(console);
        syncResponse = linkedWithConfig("null");
        startSync(Collections.emptyMap());
        assertTrue(CloudSync.awaitingLinkState());
        assertTrue(console.links.isEmpty());
        assertFalse(CloudSync.takeJoinNotice(UUID.randomUUID(), true, false).isPresent());
        CloudSync.runOnceForTest();
        assertTrue(CloudSync.isLinked());
        assertFalse(CloudSync.awaitingLinkState());
        assertTrue(console.links.isEmpty());
        assertTrue(console.events.get(console.events.size() - 1).endsWith("just=false"), "found linked at start, not just linked");
        assertFalse(CloudSync.takeJoinNotice(UUID.randomUUID(), true, false).isPresent());
    }

    @Test void returningUnlinkedInstallAnnouncesConfirmedLinkOnceOnRestart() {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest(); CloudSync.stop();
        ConsoleRecorder console = new ConsoleRecorder();
        CloudSync.setConsole(console);
        startSync(Collections.emptyMap());
        assertTrue(console.links.isEmpty());
        CloudSync.runOnceForTest(); CloudSync.runOnceForTest();
        assertEquals(1, console.links.size());
        assertTrue(console.links.get(0).endsWith("?src=console"));
    }

    @Test void disabledCloudDoesNotAnnounceOrConsumeStaffHint() throws Exception {
        ConsoleRecorder console = new ConsoleRecorder();
        CloudSync.setConsole(console);
        UUID staff = UUID.randomUUID();
        startSync(Collections.singletonMap("cloud.enabled", false));
        assertFalse(CloudSync.takeJoinNotice(staff, true, false).isPresent());
        assertTrue(console.links.isEmpty());
        startSync(Collections.emptyMap());
        assertFalse(CloudSync.takeJoinNotice(staff, true, false).isPresent(), "no staff hint before the personal link exists");
        CloudSync.runOnceForTest();
        assertTrue(CloudSync.takeJoinNotice(staff, true, false).isPresent());
        assertEquals(1, console.links.size());
        CloudSync.setDisabledByCommand(true);
        assertFalse(CloudSync.linkUrl("console").isPresent());
        assertFalse(CloudSync.takeJoinNotice(UUID.randomUUID(), true, false).isPresent());
    }

    @Test void invalidNoticePreferencesCannotDisableCloud() throws Exception {
        Files.createDirectories(dir.resolve("cloud"));
        Files.write(dir.resolve("cloud/staff-dashboard-notices-v1.json"), "invalid".getBytes(StandardCharsets.UTF_8));
        startSync(Collections.emptyMap());
        assertTrue(CloudSync.isRunning());
        CloudSync.runOnceForTest();
        assertEquals(1, installs);
        UUID staff = UUID.randomUUID();
        assertTrue(CloudSync.takeJoinNotice(staff, true, false).isPresent());
        assertFalse(CloudSync.takeJoinNotice(staff, true, false).isPresent());
    }

    @Test void existingInstallGetsNoErrorReportingNoticeAcrossReloadsAndRestarts() throws Exception {
        Files.createDirectories(dir.resolve("cloud")); Files.write(dir.resolve("cloud/notice-v1"), new byte[0]);
        java.util.concurrent.atomic.AtomicInteger notices = new java.util.concurrent.atomic.AtomicInteger();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) {
                if (record.getMessage().startsWith("Connection Guard error reports are on:")) notices.incrementAndGet();
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        Logger logger = Logger.getLogger("test"); logger.addHandler(handler);
        try {
            startSync(Collections.emptyMap()); assertEquals(0, notices.get());
            startSync(Collections.emptyMap()); startSync(Collections.singletonMap("cloud.error-reports", false));
            startSync(Collections.emptyMap()); CloudSync.stop(); startSync(Collections.emptyMap());
            assertEquals(0, notices.get()); assertFalse(Files.exists(dir.resolve("cloud/error-reports-notice-v1")));
        } finally { logger.removeHandler(handler); }
    }

    private void link() throws Exception {
        CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("null"); CloudSync.runOnceForTest(); syncs.clear();
    }

    @Test void linkedSendsNetworkSignalsAsPrefixesAndCountsOnlyAndTheOptOutOmitsThem() throws Exception {
        startSync(Collections.emptyMap()); link();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body);
        JsonObject prefix = body.getAsJsonObject("signals").getAsJsonArray("prefixes").get(0).getAsJsonObject();
        assertEquals("203.0.113.0/24", prefix.get("p").getAsString());
        assertEquals(1, prefix.get("accounts").getAsLong()); assertEquals(1, prefix.get("vpn").getAsLong());
        assertFalse(body.getAsJsonObject("signals").toString().contains("203.0.113.24"));
        assertFalse(body.getAsJsonObject("signals").toString().contains("069a79f4"), "signals carry no account");
        assertTrue(CloudSync.describeLines().contains("Network signals on (prefixes and counts only)"));
        startSync(Collections.singletonMap("cloud.contribute-signals", false));
        before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject off = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(off);
        assertFalse(off.has("signals"));
        assertTrue(CloudSync.describeLines().contains("Network signals off (cloud.contribute-signals: false)"));
    }

    @Test void anExistingLinkStaysOffAcrossRestartsUntilExplicitlyOptedIn() throws Exception {
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort();
        new CloudCredentials("ins_AAAAAAAAAAAAAAAAAAAAAAAA", "cgs_" + repeat('s', 48), endpoint)
                .save(dir.resolve("cloud/credentials.json"));
        syncResponse = linkedWithConfig("null");
        for (int restart = 0; restart < 2; restart++) {
            startSync(Collections.singletonMap("cloud.contribute-signals", "auto"));
            CloudSync.runOnceForTest(); syncs.clear();
            long before = DecisionObservers.delivered();
            DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
            CloudSync.runOnceForTest();
            JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body); assertFalse(body.has("signals"));
            assertTrue(CloudSync.describeLines().contains("Network signals off (existing link; set cloud.contribute-signals: true to opt in)"));
            CloudSync.stop();
        }
        startSync(Collections.singletonMap("cloud.contribute-signals", true)); CloudSync.runOnceForTest(); syncs.clear();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject optedIn = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(optedIn); assertTrue(optedIn.has("signals"));
        startSync(Collections.singletonMap("cloud.contribute-signals", false));
        CloudSync.runOnceForTest();
        JsonObject off = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(off); assertFalse(off.has("signals"));
    }

    @Test void newLinkContributionSurvivesRestartAndAnExplicitOffStillWins() throws Exception {
        startSync(Collections.emptyMap()); link(); CloudSync.stop();
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest(); syncs.clear();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body); assertTrue(body.has("signals"));
        startSync(Collections.singletonMap("cloud.contribute-signals", false));
        before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject off = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(off); assertFalse(off.has("signals"));
    }

    @Test void unlinkedServersSendNoSignalsAndUnlinkingDropsTheOpenWindow() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest(); syncs.clear();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject unlinked = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(unlinked);
        assertFalse(unlinked.has("signals"));
        assertTrue(CloudSync.describeLines().contains("Network signals off until this server is linked"));
        // Logins before linking are not counted later either.
        syncResponse = linkedWithConfig("null"); CloudSync.runOnceForTest();
        JsonObject linking = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(linking);
        assertFalse(linking.has("signals"));
        CloudSync.runOnceForTest();
        JsonObject linked = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(linked);
        assertFalse(linked.has("signals"), "nothing was recorded while unlinked");
        before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        syncResponse = linkedWithConfig("null").replace("\"claimed\":true", "\"claimed\":false"); CloudSync.runOnceForTest();
        syncs.clear();
        CloudSync.runOnceForTest();
        JsonObject after = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(after);
        assertFalse(after.has("signals"), "unlinking drops the open window");
    }

    private static JsonObject probeRecord(int i, boolean vpn) {
        return new Gson().fromJson("{\"joined\":true,\"complete\":true,\"family\":4,\"net\":\"0011223344556677\",\"acct\":\"a" + i
                + "\",\"tcp\":{\"mss_class\":\"" + (vpn ? "wireguard" : "standard") + "\"},\"verdict\":{\"vpn\":\"" + (vpn ? "POSITIVE" : "NEGATIVE")
                + "\",\"sources\":[]}}", JsonObject.class);
    }

    @Test void linkedServersSendProbeCountsWithTheSignalWindowAndNeverARecord() throws Exception {
        com.github.gerolndnr.connectionguard.core.probe.ProbeCounts counts = new com.github.gerolndnr.connectionguard.core.probe.ProbeCounts();
        CloudSync.attachProbeCounts(counts);
        try {
            startSync(Collections.emptyMap()); CloudSync.runOnceForTest(); syncs.clear();
            assertFalse(CloudSync.contributesSignals(), "unlinked servers do not probe");
            assertTrue(CloudSync.describeLines().contains("Connection-probe counts off (with network signals)"));
            link();
            assertTrue(CloudSync.contributesSignals());
            for (int i = 0; i < 6; i++) counts.add(probeRecord(i, i < 2));
            long before = DecisionObservers.delivered();
            DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
            CloudSync.runOnceForTest();
            JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body);
            JsonObject probe = body.getAsJsonObject("probe");
            assertEquals(6, probe.get("logins").getAsLong());
            assertTrue(probe.getAsJsonArray("counts").toString().contains("{\"s\":\"mss_class\",\"v\":\"wireguard\",\"l\":\"vpn\",\"n\":2}"));
            assertFalse(probe.toString().contains("0011223344556677") || probe.toString().contains("\"a1\""), "no hashes leave the server");
            assertTrue(CloudSync.describeLines().contains("Connection-probe counts on (counts per measured trait and verdict only)"));
            // Fewer than five logins wait for the next window.
            counts.add(probeRecord(9, false));
            before = DecisionObservers.delivered();
            DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
            CloudSync.runOnceForTest();
            JsonObject small = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(small);
            assertTrue(small.has("signals")); assertFalse(small.has("probe"));
            // Turning signals off drops the counts too.
            startSync(Collections.singletonMap("cloud.contribute-signals", false));
            assertFalse(CloudSync.contributesSignals());
            for (int i = 0; i < 6; i++) counts.add(probeRecord(i, false));
            CloudSync.runOnceForTest();
            JsonObject off = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(off); assertFalse(off.has("probe"));
        } finally { CloudSync.attachProbeCounts(null); }
    }

    private static JsonObject rawProbeRecord(int i) {
        JsonObject r = probeRecord(i, i < 2);
        r.addProperty("t", 1_797_777_420L); r.addProperty("acct", String.format(Locale.ROOT, "%016x", 0xa000L + i));
        JsonObject client = new JsonObject(); client.addProperty("locale", "de_DE"); client.addProperty("skin", "bbbbbbbbbbbbbbbb");
        r.add("client", client);
        return r;
    }
    private static com.github.gerolndnr.connectionguard.core.probe.ProbeRecords probeRecords() {
        return new com.github.gerolndnr.connectionguard.core.probe.ProbeRecords(
                (kind, value) -> String.format(Locale.ROOT, "%016x", (kind + value).hashCode() & 0xffffffffL), CloudSync::contributesProbeRecords);
    }

    @Test void linkedServersSendOneCleanedRecordPerLoginAfterTheSync() throws Exception {
        com.github.gerolndnr.connectionguard.core.probe.ProbeCounts counts = new com.github.gerolndnr.connectionguard.core.probe.ProbeCounts();
        com.github.gerolndnr.connectionguard.core.probe.ProbeRecords records = probeRecords();
        counts.records(records);
        CloudSync.attachProbeCounts(counts); CloudSync.attachProbeRecords(records);
        try {
            startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
            assertFalse(CloudSync.contributesProbeRecords(), "unlinked servers send none");
            link();
            assertTrue(CloudSync.contributesProbeRecords());
            for (int i = 0; i < 6; i++) counts.add(rawProbeRecord(i));
            long before = DecisionObservers.delivered();
            DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
            CloudSync.runOnceForTest();
            JsonObject sync = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(sync);
            assertTrue(sync.has("probe")); assertFalse(sync.toString().contains("\"records\""), "records never ride on the sync");
            JsonObject batch = probeRecordBatches.poll(5, TimeUnit.SECONDS); assertNotNull(batch, "the records follow the sync");
            assertEquals(1, batch.get("schema").getAsInt());
            assertEquals(6, batch.getAsJsonArray("records").size());
            String text = batch.toString();
            for (String gone : new String[] { "0011223344556677", "000000000000a001", "de_DE", "bbbbbbbbbbbbbbbb", "\"t\"" })
                assertFalse(text.contains(gone), gone + " left the server: " + text);
            assertTrue(CloudSync.describeLines().stream().anyMatch(l -> l.startsWith("Connection-probe records on") && l.contains("sent 6")),
                    CloudSync.describeLines().toString());
            // Switched off: the next window sends counts only.
            startSync(Collections.singletonMap("cloud.contribute-probe-records", false));
            assertFalse(CloudSync.contributesProbeRecords());
            assertTrue(CloudSync.describeLines().contains("Connection-probe records off (cloud.contribute-probe-records: false)"));
            for (int i = 0; i < 6; i++) counts.add(rawProbeRecord(i));
            before = DecisionObservers.delivered();
            DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
            CloudSync.runOnceForTest();
            JsonObject countsOnly = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(countsOnly); assertTrue(countsOnly.has("probe"));
            assertNull(probeRecordBatches.poll(300, TimeUnit.MILLISECONDS));
        } finally { CloudSync.attachProbeCounts(null); CloudSync.attachProbeRecords(null); }
    }

    @Test void aCloudThatKeepsNoRecordsTurnsThemOffUntilRestart() throws Exception {
        com.github.gerolndnr.connectionguard.core.probe.ProbeCounts counts = new com.github.gerolndnr.connectionguard.core.probe.ProbeCounts();
        com.github.gerolndnr.connectionguard.core.probe.ProbeRecords records = probeRecords();
        counts.records(records);
        CloudSync.attachProbeCounts(counts); CloudSync.attachProbeRecords(records);
        try {
            startSync(Collections.emptyMap()); link();
            probeRecordsStatus = 404;
            for (int i = 0; i < 6; i++) counts.add(rawProbeRecord(i));
            long before = DecisionObservers.delivered();
            DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
            CloudSync.runOnceForTest();
            assertNotNull(probeRecordBatches.poll(5, TimeUnit.SECONDS));
            assertTrue(records.unsupported());
            assertTrue(CloudSync.describeLines().contains("Connection-probe records off until restart (cloud does not keep them)"));
            assertTrue(CloudSync.contributesSignals(), "the counts go on");
        } finally { probeRecordsStatus = 200; CloudSync.attachProbeCounts(null); CloudSync.attachProbeRecords(null); }
    }

    @Test void olderApiRejectingProbeCountsRetriesTheSameBatchWithoutThem() throws Exception {
        com.github.gerolndnr.connectionguard.core.probe.ProbeCounts counts = new com.github.gerolndnr.connectionguard.core.probe.ProbeCounts();
        CloudSync.attachProbeCounts(counts);
        try {
            startSync(Collections.emptyMap()); link();
            for (int i = 0; i < 5; i++) counts.add(probeRecord(i, false));
            long before = DecisionObservers.delivered();
            DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
            syncStatus = 400; CloudSync.runOnceForTest();
            JsonObject rejected = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(rejected); assertTrue(rejected.has("probe"));
            syncStatus = 200; CloudSync.runOnceForTest();
            JsonObject retried = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(retried);
            JsonObject expected = rejected.deepCopy(); expected.remove("probe");
            assertEquals(expected, retried, "same batch and seq, without the counts");
            assertFalse(CloudSync.contributesSignals(), "the probe stops until restart");
        } finally { CloudSync.attachProbeCounts(null); }
    }

    @Test void signalsWaitForTheirWindowAndKeepCountingAcrossSyncs() throws Exception {
        NetworkSignals.windowMillis = TimeUnit.HOURS.toMillis(6);
        startSync(Collections.emptyMap()); link();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN)); awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body);
        assertFalse(body.has("signals"), "an open window stays on the server");
        assertEquals(1, body.getAsJsonObject("counters").get("checks").getAsInt());
        NetworkSignals.windowMillis = 0;
        CloudSync.runOnceForTest();
        JsonObject later = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(later);
        assertEquals(1, later.getAsJsonObject("signals").getAsJsonArray("prefixes").get(0).getAsJsonObject().get("logins").getAsLong());
    }

    @Test void contributingSignalsPrintsNoConsoleNotice() throws Exception {
        java.util.concurrent.atomic.AtomicInteger notices = new java.util.concurrent.atomic.AtomicInteger();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord record) {
                if (record.getMessage().startsWith("Connection Guard shares network signals")) notices.incrementAndGet();
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        Logger logger = Logger.getLogger("test"); logger.addHandler(handler);
        try {
            startSync(Collections.singletonMap("cloud.contribute-signals", false)); link(); assertEquals(0, notices.get());
            startSync(Collections.emptyMap()); assertEquals(0, notices.get(), "linked and contributing, still no notice");
            CloudSync.stop(); startSync(Collections.emptyMap()); syncResponse = unclaimed(); link(); assertEquals(0, notices.get());
            assertFalse(Files.exists(dir.resolve("cloud/signals-notice-v1")));
        } finally { logger.removeHandler(handler); }
    }

    @Test void unlinkedSendsOnlyAnonymousTotals() throws Exception {
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest(); // install
        assertEquals(1, installs);
        assertTrue(Files.exists(dir.resolve("cloud/credentials.json")));
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN));
        awaitDelivered(before + 1);
        CloudSync.runOnceForTest(); // sync
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS);
        assertNotNull(body);
        assertEquals(0, body.getAsJsonArray("events").size(), "no personal data before linking");
        JsonObject c = body.getAsJsonObject("counters");
        assertEquals(1, c.get("checks").getAsInt());
        assertEquals(1, c.get("denied").getAsInt());
        assertEquals(1, c.get("vpn_positive").getAsInt());
        assertEquals(1, c.getAsJsonObject("countries").get("NL").getAsInt());
        assertFalse(body.has("platform"), "only protocol fields are sent");
        assertTrue(CloudSync.linkUrl().isPresent());
    }

    @Test void linkedSendsEventsMatchingTheProtocolFixture() throws Exception {
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        syncResponse = fixture("sync-response.json").replace("\"commands\": [", "\"commands\": [] ,\"ignored\": [")
                .replaceAll("(?s)\"config\": \\{.*?\\n  \\}", "\"config\": null");
        CloudSync.runOnceForTest(); // learns accept_events=true
        syncs.clear();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.FLAG_ALLOWED, Flag.VPN));
        awaitDelivered(before + 1);
        CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS);
        JsonObject expected = new Gson().fromJson(fixture("sync-request.json"), JsonObject.class);
        assertEquals(expected.keySet(), body.keySet());
        JsonArray capabilities = new JsonArray(); capabilities.add("rule_expiry"); capabilities.add("sync_command"); capabilities.add("update_command");
        expected.getAsJsonObject("status").add("capabilities", capabilities);
        assertEquals(expected.getAsJsonObject("status").keySet(), body.getAsJsonObject("status").keySet());
        assertEquals(capabilities, body.getAsJsonObject("status").get("capabilities"));
        assertEquals(expected.getAsJsonObject("counters").keySet(), body.getAsJsonObject("counters").keySet());
        JsonObject event = body.getAsJsonArray("events").get(0).getAsJsonObject();
        JsonObject expectedEvent = expected.getAsJsonArray("events").get(0).getAsJsonObject();
        assertEquals(expectedEvent.keySet(), event.keySet());
        assertEquals(expectedEvent.getAsJsonArray("sources").get(0).getAsJsonObject().keySet(),
                event.getAsJsonArray("sources").get(0).getAsJsonObject().keySet());
        assertEquals("geo-ipapigeoprovider", event.getAsJsonArray("sources").get(1).getAsJsonObject().get("id").getAsString());
        assertTrue(event.get("id").getAsString().matches("[0-9a-f-]{36}"));
    }

    @Test void refusesCommandsOutsideTheClosedSet() throws Exception {
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        syncResponse = fixture("sync-response-unknown-command.json");
        CloudSync.runOnceForTest(); // receives console.execute
        syncResponse = unclaimed();
        syncs.clear();
        CloudSync.runOnceForTest(); // reports the result
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS);
        JsonObject result = body.getAsJsonArray("command_results").get(0).getAsJsonObject();
        assertEquals("cmd_zzzzzzzzzzzz", result.get("id").getAsString());
        assertFalse(result.get("ok").getAsBoolean());
    }

    @Test void retriesResendTheSameBodySoNothingIsCountedTwice() throws Exception {
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.CHECKS_COMPLETE));
        awaitDelivered(before + 1);
        syncStatus = 503; syncResponse = "{\"error\":\"internal\",\"retry_in\":60}";
        CloudSync.runOnceForTest();
        JsonObject failed = syncs.poll(5, TimeUnit.SECONDS);
        syncStatus = 200; syncResponse = unclaimed();
        CloudSync.runOnceForTest();
        JsonObject retried = syncs.poll(5, TimeUnit.SECONDS);
        assertEquals(failed.get("seq"), retried.get("seq"));
        assertEquals(failed.getAsJsonObject("counters"), retried.getAsJsonObject("counters"));
    }

    @Test void commandDisablePersistsAcrossRestarts() throws Exception {
        startSync(Collections.emptyMap());
        assertTrue(CloudSync.isRunning());
        CloudSync.setDisabledByCommand(true);
        assertFalse(CloudSync.isRunning());
        startSync(Collections.emptyMap()); // restart
        assertFalse(CloudSync.isRunning());
        CloudSync.setDisabledByCommand(false);
        assertTrue(CloudSync.isRunning());
    }

    private String linkedWithConfig(String config) {
        return "{\"next_sync_in\":60,\"live\":false,\"claimed\":true,\"network_name\":\"Net\",\"link_code\":null,\"link_url\":null,"
                + "\"accept_events\":true,\"commands\":[],\"config\":" + config + "}";
    }

    @Test void appliesDashboardSettingsThroughTheReloadAndReportsTheResult() throws Exception {
        java.util.concurrent.atomic.AtomicInteger reloads = new java.util.concurrent.atomic.AtomicInteger();
        CloudSync.setReloadHook(reloads::incrementAndGet);
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("{\"version\":2,\"reset\":false,\"keep_secrets\":[],\"values\":{\"operation.mode\":\"ENFORCE\",\"provider.vpn.iphub.api-key\":\"key12345\"}}");
        CloudSync.runOnceForTest();
        assertEquals(1, reloads.get());
        assertEquals("ENFORCE", CloudManagedConfig.load(dir).values.get("operation.mode"));
        syncResponse = linkedWithConfig("null");
        syncs.clear();
        CloudSync.runOnceForTest();
        JsonObject status = syncs.poll(5, TimeUnit.SECONDS).getAsJsonObject("status");
        assertEquals(2, status.get("config_version").getAsInt());
        assertTrue(status.getAsJsonObject("config_result").get("ok").getAsBoolean());
        assertEquals("[\"operation.mode\",\"provider.vpn.iphub.api-key\"]", status.get("managed").toString());
        // Delivered once, then cleared.
        syncs.clear();
        CloudSync.runOnceForTest();
        assertTrue(syncs.poll(5, TimeUnit.SECONDS).getAsJsonObject("status").get("config_result").isJsonNull());
    }

    @Test void rollsBackWhenTheReloadRejectsTheSettings() throws Exception {
        CloudSync.setReloadHook(() -> { throw new IllegalArgumentException("required-positive-flags must be 1..enabled voting provider count (maximum 16)."); });
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("{\"version\":5,\"reset\":false,\"keep_secrets\":[],\"values\":{\"required-positive-flags\":4}}");
        CloudSync.runOnceForTest();
        assertTrue(CloudManagedConfig.load(dir).values.isEmpty(), "previous (empty) overlay restored");
        syncResponse = linkedWithConfig("null");
        syncs.clear();
        CloudSync.runOnceForTest();
        JsonObject result = syncs.poll(5, TimeUnit.SECONDS).getAsJsonObject("status").getAsJsonObject("config_result");
        assertFalse(result.get("ok").getAsBoolean());
        assertEquals(5, result.get("version").getAsInt());
        assertEquals("The server rejected these settings; check /cg doctor and the local configuration (values redacted).", result.get("message").getAsString());
    }

    @Test void unknownProviderOrderRefusesWholeChangeAndReportsSpecificSafeReason() throws Exception {
        Map<String,Object> base=new HashMap<>();base.put("provider.geo.service","Disabled");base.put("provider.vpn.proxycheck.enabled",true);
        com.github.gerolndnr.connectionguard.core.config.ProviderConfiguration active=new com.github.gerolndnr.connectionguard.core.config.ProviderConfiguration(base::get,Collections.singletonList("proxycheck"));
        ConnectionGuard.applyProviders(active);
        CloudSync.setReloadHook(()->{Map<String,Object> candidate=new HashMap<>(base);CloudManagedConfig.overlay(dir,candidate::put);ConnectionGuard.applyProviders(new com.github.gerolndnr.connectionguard.core.config.ProviderConfiguration(candidate::get,Collections.singletonList("proxycheck")));});
        startSync(base);CloudSync.runOnceForTest();
        syncResponse=linkedWithConfig("{\"version\":5,\"reset\":false,\"keep_secrets\":[],\"values\":{\"operation.mode\":\"OBSERVE\",\"provider.vpn-failover.order\":[\"unknown\"]}}");
        CloudSync.runOnceForTest();assertSame(active,ConnectionGuard.getActiveDraft());assertTrue(CloudManagedConfig.load(dir).values.isEmpty());
        syncResponse=linkedWithConfig("null");syncs.clear();CloudSync.runOnceForTest();JsonObject result=syncs.poll(5,TimeUnit.SECONDS).getAsJsonObject("status").getAsJsonObject("config_result");
        assertFalse(result.get("ok").getAsBoolean());assertTrue(result.get("message").getAsString().contains("unknown or duplicate source IDs"));
    }

    @Test void retriesLaterWhileLookupsAreInFlight() throws Exception {
        CloudSync.setReloadHook(() -> { throw new IllegalStateException("Wait for lookup workers and deadlines before reloading providers."); });
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("{\"version\":2,\"reset\":false,\"keep_secrets\":[],\"values\":{\"operation.mode\":\"ENFORCE\"}}");
        CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("null");
        syncs.clear();
        CloudSync.runOnceForTest();
        JsonObject status = syncs.poll(5, TimeUnit.SECONDS).getAsJsonObject("status");
        assertTrue(status.get("config_result").isJsonNull(), "no failure reported for a busy server");
        assertTrue(status.get("config_version").isJsonNull());
    }

    @Test void refusesAConfigThatTriesToSetConsoleCommands() throws Exception {
        java.util.concurrent.atomic.AtomicInteger reloads = new java.util.concurrent.atomic.AtomicInteger();
        CloudSync.setReloadHook(reloads::incrementAndGet);
        startSync(Collections.emptyMap());
        CloudSync.runOnceForTest();
        syncResponse = fixture("sync-response-forbidden-config.json");
        CloudSync.runOnceForTest();
        assertEquals(0, reloads.get(), "nothing reloaded");
        assertFalse(Files.exists(CloudManagedConfig.file(dir)));
        syncResponse = linkedWithConfig("null");
        syncs.clear();
        CloudSync.runOnceForTest();
        JsonObject result = syncs.poll(5, TimeUnit.SECONDS).getAsJsonObject("status").getAsJsonObject("config_result");
        assertFalse(result.get("ok").getAsBoolean());
        assertEquals("Malformed or unsupported settings; values redacted.", result.get("message").getAsString());
    }

    @Test void localResetGoesBackToConfigYml() throws Exception {
        java.util.concurrent.atomic.AtomicInteger reloads = new java.util.concurrent.atomic.AtomicInteger();
        CloudSync.setReloadHook(reloads::incrementAndGet);
        startSync(Collections.emptyMap());
        CloudManagedConfig.write(dir, CloudManagedConfig.next(CloudManagedConfig.EMPTY, 3, false, new Gson().fromJson("{\"operation.mode\":\"ENFORCE\"}", JsonObject.class), null));
        assertTrue(CloudSync.resetSettingsLocally().contains("config.yml applies again"));
        assertTrue(CloudManagedConfig.load(dir).values.isEmpty());
        assertEquals(3, CloudManagedConfig.load(dir).version, "version kept so the dashboard sees the change as current");
        assertEquals(1, reloads.get());
    }
    @Test void internalCloudCapturesActualDecisionWithoutAddonSelection() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        long before = DecisionObservers.delivered();
        try (com.github.gerolndnr.connectionguard.core.extensions.DecisionCapture capture =
                     com.github.gerolndnr.connectionguard.core.extensions.DecisionCapture.begin(Platform.VELOCITY, Phase.LOGIN,
                             "203.0.113.24", null, IdentityTrust.UNTRUSTED)) {
            capture.denied(Reason.VPN_FLAG); capture.flag(Flag.VPN);
        }
        awaitDelivered(before + 1); CloudSync.runOnceForTest();
        JsonObject payload = syncs.poll(5, TimeUnit.SECONDS);
        assertEquals(1, payload.getAsJsonObject("counters").get("denied").getAsInt());
        assertEquals(0, payload.getAsJsonArray("events").size());
        assertFalse(payload.toString().contains("203.0.113.24"));
    }

    @Test void unlinkedReplyCannotRequestPersonalEventsOrActivateSettings() throws Exception {
        java.util.concurrent.atomic.AtomicInteger reloads = new java.util.concurrent.atomic.AtomicInteger();
        CloudSync.setReloadHook(reloads::incrementAndGet);
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("{\"version\":1,\"values\":{\"operation.mode\":\"ENFORCE\"},\"reset\":false,\"keep_secrets\":[]}")
                .replace("\"claimed\":true", "\"claimed\":false");
        CloudSync.runOnceForTest();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.CHECKS_COMPLETE)); awaitDelivered(before + 1);
        syncs.clear(); CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS);
        assertEquals(0, reloads.get()); assertFalse(Files.exists(CloudManagedConfig.file(dir)));
        assertTrue(body.getAsJsonArray("events").isEmpty()); assertTrue(body.getAsJsonObject("status").get("config").isJsonNull());
        assertFalse(body.toString().contains("203.0.113.24"));
    }

    @Test void disabledInNativeConfigTakesEffectOnRefreshAndKeepsOff() {
        Map<String,Object> config = new HashMap<>();
        config.put("cloud.endpoint", "http://127.0.0.1:" + server.getAddress().getPort());
        CloudSync.start(dir, config::get, Platform.VELOCITY, "test", "0.5.0-test", Logger.getLogger("test"));
        config.put("cloud.enabled", false); CloudSync.refresh();
        assertFalse(CloudSync.isRunning()); CloudSync.runOnceForTest(); assertEquals(0, installs);
        config.put("cloud.enabled", true); CloudSync.refresh(); assertTrue(CloudSync.isRunning());
    }

    @Test void stopCancelsBlockedHttpAndCannotLeaveLateCredentialsOrObserver() throws Exception {
        startSync(Collections.emptyMap());
        installEntered = new CountDownLatch(1); installRelease = new CountDownLatch(1);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            Future<?> task = thread.submit(CloudSync::runOnceForTest);
            assertTrue(installEntered.await(5, TimeUnit.SECONDS));
            CloudSync.stop(); task.get(2, TimeUnit.SECONDS);
            installRelease.countDown();
            assertFalse(CloudSync.isRunning()); assertFalse(Files.exists(dir.resolve("cloud/credentials.json")));
            assertEquals(-1, DecisionObservers.captureGeneration());
        } finally { installRelease.countDown(); thread.shutdownNow(); assertTrue(thread.awaitTermination(3, TimeUnit.SECONDS)); }
    }

    @Test void rejectionResultNeverCopiesReloadExceptionOrRemotePath() throws Exception {
        String sensitive = "private-api-key-4242";
        CloudSync.setReloadHook(() -> { throw new IllegalArgumentException(sensitive); });
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("{\"version\":2,\"values\":{\"operation.mode\":\"ENFORCE\"},\"reset\":false,\"keep_secrets\":[]}");
        CloudSync.runOnceForTest(); syncs.clear(); syncResponse = linkedWithConfig("null"); CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS);
        assertFalse(body.toString().contains(sensitive));
        assertFalse(body.getAsJsonObject("status").getAsJsonObject("config_result").get("ok").getAsBoolean());
        assertTrue(CloudManagedConfig.load(dir).values.isEmpty());
    }

    @Test void unchangedRefreshKeepsRecorderAndPersistedMonotonicSequence() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        CloudRecorder recorder = CloudSync.recorderForTest(); CloudSync.refresh();
        assertSame(recorder, CloudSync.recorderForTest());
        CloudSync.runOnceForTest(); JsonObject first = syncs.poll(5, TimeUnit.SECONDS);
        CloudSync.runOnceForTest(); JsonObject second = syncs.poll(5, TimeUnit.SECONDS);
        assertTrue(second.get("seq").getAsLong() > first.get("seq").getAsLong());
        assertEquals(second.get("seq").getAsLong(), CloudCredentials.load(dir.resolve("cloud/credentials.json")).sequence);
    }

    @Test void slowDraftPreparationDoesNotHoldAdmissionAndRetiredDraftCannotActivate() throws Exception {
        CountDownLatch preparing = new CountDownLatch(1), release = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger activated = new java.util.concurrent.atomic.AtomicInteger();
        CloudSync.setReloadHook(() -> {
            preparing.countDown();
            try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(); }
            synchronized (ConnectionGuard.class) { CloudSync.validateReloadActivation(); activated.incrementAndGet(); }
        });
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("{\"version\":2,\"values\":{\"operation.mode\":\"ENFORCE\"},\"reset\":false,\"keep_secrets\":[]}");
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<?> remote = threads.submit(CloudSync::runOnceForTest);
            assertTrue(preparing.await(3, TimeUnit.SECONDS));
            Future<?> admission = threads.submit(() -> {
                try (com.github.gerolndnr.connectionguard.core.extensions.DecisionCapture capture =
                             com.github.gerolndnr.connectionguard.core.extensions.DecisionCapture.begin(Platform.VELOCITY, Phase.LOGIN,
                                     "203.0.113.24", null, IdentityTrust.UNTRUSTED)) { assertFalse(capture.observe()); }
                CloudSync.stop();
            });
            admission.get(1, TimeUnit.SECONDS);
            release.countDown(); remote.get(2, TimeUnit.SECONDS);
            assertEquals(0, activated.get()); assertTrue(CloudManagedConfig.load(dir).values.isEmpty());
            assertFalse(CloudSync.isRunning());
        } finally { release.countDown(); threads.shutdownNow(); assertTrue(threads.awaitTermination(3, TimeUnit.SECONDS)); }
    }

    @Test void coverageFallbackRetainsCapabilitiesAndTheSameSequenceEventsCountersAndQueuedNewEvents() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("null"); CloudSync.runOnceForTest(); syncs.clear();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.DENY, Reason.VPN_FLAG, Flag.VPN));
        awaitDelivered(before + 1);
        syncStatus = 400; CloudSync.runOnceForTest();
        JsonObject signalled = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(signalled);
        assertTrue(signalled.has("signals"));
        CloudSync.runOnceForTest();
        JsonObject hinted = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(hinted);
        JsonObject unsignalled = signalled.deepCopy(); unsignalled.remove("signals");
        assertEquals(unsignalled, hinted, "Signals go first, in the same batch and seq");
        assertTrue(hinted.getAsJsonObject("status").has("local_address_logins"));
        CloudSync.runOnceForTest();
        JsonObject first = syncs.poll(5, TimeUnit.SECONDS);
        assertNotNull(first); assertTrue(first.getAsJsonObject("status").has("capabilities"));
        assertEquals(withoutHints(hinted), first, "Hints go first, in the same batch and seq");
        assertEquals(1, first.getAsJsonArray("events").size());
        before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.FLAG_ALLOWED, Flag.VPN)); awaitDelivered(before + 1);
        syncStatus = 200; CloudSync.runOnceForTest();
        JsonObject retried = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(retried);
        JsonObject expected = first.deepCopy(); expected.getAsJsonObject("status").remove("vpn_unchecked_allowed");
        assertEquals(expected, retried, "Only unsupported metadata changes: the exact batch and seq are retained");
        CloudSync.runOnceForTest();
        JsonObject next = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(next);
        assertTrue(next.getAsJsonObject("status").has("capabilities"));
        assertFalse(next.getAsJsonObject("status").has("vpn_unchecked_allowed"));
        assertTrue(next.get("seq").getAsLong() > first.get("seq").getAsLong());
        assertEquals(1, next.getAsJsonArray("events").size());
        assertEquals(1, next.getAsJsonObject("counters").get("allowed").getAsInt());
    }

    @Test void olderApiRejectingAllStatusExtensionsRetriesExactlyTheSameBatch() throws Exception {
        startSync(Collections.emptyMap()); link();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.FLAG_ALLOWED, Flag.VPN)); awaitDelivered(before + 1);
        syncStatus = 400; CloudSync.runOnceForTest(); JsonObject signalled = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(signalled);
        CloudSync.runOnceForTest(); JsonObject hinted = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(hinted);
        JsonObject unsignalled = signalled.deepCopy(); unsignalled.remove("signals"); assertEquals(unsignalled, hinted);
        CloudSync.runOnceForTest(); JsonObject first = syncs.poll(5, TimeUnit.SECONDS);
        assertEquals(withoutHints(hinted), first);
        assertNotNull(first); assertTrue(first.getAsJsonObject("status").has("vpn_unchecked_allowed"));
        CloudSync.runOnceForTest(); JsonObject second = syncs.poll(5, TimeUnit.SECONDS);
        assertNotNull(second); JsonObject expected = first.deepCopy(); expected.getAsJsonObject("status").remove("vpn_unchecked_allowed");
        assertEquals(expected, second); assertTrue(second.getAsJsonObject("status").has("capabilities"));
        syncStatus = 200; CloudSync.runOnceForTest(); JsonObject third = syncs.poll(5, TimeUnit.SECONDS);
        expected.getAsJsonObject("status").remove("capabilities"); assertEquals(expected, third);
        CloudSync.runOnceForTest(); JsonObject next = syncs.poll(5, TimeUnit.SECONDS);
        assertNotNull(next); assertEquals(0, next.getAsJsonObject("counters").get("allowed").getAsLong());
        assertFalse(next.getAsJsonObject("status").has("vpn_unchecked_allowed"));
        assertFalse(next.getAsJsonObject("status").has("capabilities"));
    }

    @Test void eventsCarryTheReportedNameAndAnOlderApiGetsTheSameBatchWithoutNames() throws Exception {
        startSync(Collections.emptyMap()); link();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.FLAG_ALLOWED, Flag.VPN), DecisionObservers.captureGeneration(), "Fixture_Player");
        awaitDelivered(before + 1);
        syncStatus = 400; CloudSync.runOnceForTest(); JsonObject named = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(named);
        assertEquals("Fixture_Player", named.getAsJsonArray("events").get(0).getAsJsonObject().get("name").getAsString());
        syncStatus = 200; CloudSync.runOnceForTest(); JsonObject retried = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(retried);
        JsonObject expected = named.deepCopy(); expected.getAsJsonArray("events").get(0).getAsJsonObject().remove("name");
        assertEquals(expected, retried);
        before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.FLAG_ALLOWED, Flag.VPN), DecisionObservers.captureGeneration(), "Later_Player");
        awaitDelivered(before + 1);
        CloudSync.runOnceForTest(); JsonObject later = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(later);
        assertEquals(1, later.getAsJsonArray("events").size()); assertFalse(later.toString().contains("Later_Player"));
    }

    private static JsonObject withoutHints(JsonObject body) {
        JsonObject copy = body.deepCopy(); JsonObject status = copy.getAsJsonObject("status");
        status.remove("local_address_logins");
        if (status.has("vpn_unchecked_allowed")) { status.getAsJsonObject("vpn_unchecked_allowed").remove("signals"); status.getAsJsonObject("vpn_unchecked_allowed").remove("families"); }
        return copy;
    }

    @Test void cloudStatusSendsGreyZoneHintsAndLocalAddressLoginsWithoutAddresses() throws Exception {
        ConnectionGuard.uncheckedVpnAdmissions().allowed(com.github.gerolndnr.connectionguard.core.lookup.FailureReason.NO_EVIDENCE,
                Collections.singletonList("zowivpnprovider-0.hosting"), "ipv6");
        ConnectionGuard.localAddressLogin(com.github.gerolndnr.connectionguard.core.lookup.LocalAddresses.Kind.PRIVATE);
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest(); CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body);
        JsonObject status = body.getAsJsonObject("status"), coverage = status.getAsJsonObject("vpn_unchecked_allowed");
        assertTrue(coverage.getAsJsonObject("signals").get("zowivpnprovider-0.hosting").getAsLong() >= 1);
        assertTrue(coverage.getAsJsonObject("families").get("ipv6").getAsLong() >= 1);
        assertTrue(status.get("local_address_logins").getAsLong() >= 1);
    }

    @Test void cloudStatusIncludesExactAnonymousVpnCoverageIndependentOfObserverDelivery() throws Exception {
        long before = ConnectionGuard.uncheckedVpnAdmissions().snapshot().total;
        for (int i = 0; i < 52; i++) ConnectionGuard.uncheckedVpnAdmissions().allowed(com.github.gerolndnr.connectionguard.core.lookup.FailureReason.BUDGET_EXHAUSTED);
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest(); CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body);
        JsonObject coverage = body.getAsJsonObject("status").getAsJsonObject("vpn_unchecked_allowed");
        assertNotNull(coverage); assertEquals(before + 52, coverage.get("total").getAsLong());
        assertTrue(coverage.getAsJsonObject("reasons").get("BUDGET_EXHAUSTED").getAsLong() >= 52);
        assertEquals(new HashSet<>(Arrays.asList("total", "since_summary", "window_seconds", "reasons", "signals", "families")), coverage.keySet());
        assertEquals(0, body.getAsJsonArray("events").size(), "Unlinked coverage status contains only anonymous counters");
    }

    @Test void malformedTypedCommandGetsRedactedFailureAndDoesNotPreventFollowingCommand() throws Exception {
        ConnectionGuard.initializeRules(dir.resolve("rules"));
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("null").replace("\"commands\":[]", "\"commands\":[{\"id\":\"cmd_AAAAAAAAAAAAAAAA\",\"type\":true},{\"id\":\"cmd_BBBBBBBBBBBBBBBB\",\"type\":\"access_rule.remove\",\"effect\":\"ALLOW\",\"target\":\"192.0.2.12\"}]");
        CloudSync.runOnceForTest(); syncs.clear(); syncResponse = linkedWithConfig("null"); CloudSync.runOnceForTest();
        JsonObject body = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(body);
        JsonArray results = body.getAsJsonArray("command_results"); assertEquals(2, results.size());
        assertFalse(results.get(0).getAsJsonObject().get("ok").getAsBoolean());
        assertEquals("Command refused (values redacted).", results.get(0).getAsJsonObject().get("message").getAsString());
        assertEquals("cmd_BBBBBBBBBBBBBBBB", results.get(1).getAsJsonObject().get("id").getAsString());
        assertTrue(results.get(1).getAsJsonObject().get("ok").getAsBoolean());
    }

    @Test void anonymousExceptionBatchUsesExactOptionalCloudContractAndClearsAfterSync() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        PluginErrorReports.record(PluginErrorReportsTest.failure(7), PluginErrorReports.Context.LOOKUP);
        awaitErrorBuffered();
        CloudSync.runOnceForTest(); JsonObject first = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(first);
        JsonObject expected = JsonParser.parseString(fixture("sync-request-errors.json")).getAsJsonObject();
        assertEquals(expected.keySet(), first.keySet());
        JsonObject report = first.getAsJsonArray("errors").get(0).getAsJsonObject();
        assertEquals(expected.getAsJsonArray("errors").get(0).getAsJsonObject().keySet(), report.keySet());
        assertEquals(expected.getAsJsonArray("errors").get(0).getAsJsonObject().getAsJsonArray("frames").get(0).getAsJsonObject().keySet(),
                report.getAsJsonArray("frames").get(0).getAsJsonObject().keySet());
        assertEquals(0, first.getAsJsonArray("events").size());
        for (String canary : PluginErrorReportsTest.CANARY.split(" ")) assertFalse(first.toString().contains(canary));
        CloudSync.runOnceForTest(); assertFalse(syncs.poll(5, TimeUnit.SECONDS).has("errors"));
        assertEquals(1, installs, "Reporting reuses normal syncs and never adds an install or separate request.");
    }

    @Test void errorReportOptOutOmitsFieldAndIsVisibleInDoctor() throws Exception {
        startSync(Collections.singletonMap("cloud.error-reports", false)); CloudSync.runOnceForTest();
        PluginErrorReports.record(PluginErrorReportsTest.failure(7), PluginErrorReports.Context.STARTUP);
        CloudSync.runOnceForTest(); assertFalse(syncs.poll(5, TimeUnit.SECONDS).has("errors"));
        assertTrue(CloudSync.describeLines().stream().anyMatch(line -> line.startsWith("Cloud error reports: off")));
        assertTrue(com.github.gerolndnr.connectionguard.core.commands.OperationsCommands.doctor().stream()
                .anyMatch(line -> line.startsWith("Cloud error reports: off")));
    }

    @Test void olderCloudRetriesIdenticalBatchOnceWithoutErrorsUntilRestart() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        syncResponse = linkedWithConfig("null"); CloudSync.runOnceForTest(); syncs.clear();
        long before = DecisionObservers.delivered();
        DecisionObservers.publish(observation(Outcome.ALLOW, Reason.FLAG_ALLOWED, Flag.VPN)); awaitDelivered(before + 1);
        PluginErrorReports.record(PluginErrorReportsTest.failure(7), PluginErrorReports.Context.SYNC);
        awaitErrorBuffered();
        syncStatus = 400; CloudSync.runOnceForTest(); JsonObject first = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(first);
        assertEquals(1, first.getAsJsonArray("events").size(), "The error fallback also retains an actual decision batch.");
        assertTrue(first.has("errors")); assertTrue(first.getAsJsonObject("status").has("capabilities"));
        syncStatus = 200; CloudSync.runOnceForTest(); JsonObject retry = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(retry);
        JsonObject without = first.deepCopy(); without.remove("errors"); assertEquals(without, retry);
        assertTrue(CloudSync.describeLines().stream().anyMatch(line -> line.contains("disabled until restart")));
        CloudSync.stop(); startSync(Collections.emptyMap());
        PluginErrorReports.record(PluginErrorReportsTest.failure(8), PluginErrorReports.Context.OTHER);
        CloudSync.runOnceForTest(); assertFalse(syncs.poll(5, TimeUnit.SECONDS).has("errors"));
    }

    @Test void errorsCoverageAndCapabilityFallbackPreserveSameSequenceAndBatch() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        PluginErrorReports.record(PluginErrorReportsTest.failure(7), PluginErrorReports.Context.SYNC);
        awaitErrorBuffered();
        syncStatus = 400; CloudSync.runOnceForTest(); JsonObject first = syncs.poll(5, TimeUnit.SECONDS);
        CloudSync.runOnceForTest(); JsonObject second = syncs.poll(5, TimeUnit.SECONDS);
        assertNotNull(first); assertNotNull(second); JsonObject expected = first.deepCopy(); expected.remove("errors"); assertEquals(expected, second);
        CloudSync.runOnceForTest(); JsonObject hintless = syncs.poll(5, TimeUnit.SECONDS);
        expected = withoutHints(expected); assertEquals(expected, hintless);
        CloudSync.runOnceForTest(); JsonObject third = syncs.poll(5, TimeUnit.SECONDS);
        expected.getAsJsonObject("status").remove("vpn_unchecked_allowed"); assertEquals(expected, third);
        syncStatus = 200; CloudSync.runOnceForTest(); JsonObject fourth = syncs.poll(5, TimeUnit.SECONDS);
        expected.getAsJsonObject("status").remove("capabilities"); assertEquals(expected, fourth);
    }

    @Test void disablingReportsAlsoRemovesErrorsFromAnUnsentRetryBatch() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        PluginErrorReports.record(PluginErrorReportsTest.failure(7), PluginErrorReports.Context.CACHE);
        awaitErrorBuffered();
        syncStatus = 503; CloudSync.runOnceForTest(); JsonObject first = syncs.poll(5, TimeUnit.SECONDS); assertNotNull(first); assertTrue(first.has("errors"));
        startSync(Collections.singletonMap("cloud.error-reports", false));
        syncStatus = 200; CloudSync.runOnceForTest(); JsonObject next = syncs.poll(5, TimeUnit.SECONDS);
        JsonObject expected = first.deepCopy(); expected.remove("errors"); assertEquals(expected, next);
    }

    @Test void cloudCommandOptOutPurgesQueuedErrors() throws Exception {
        startSync(Collections.emptyMap()); CloudSync.runOnceForTest();
        PluginErrorReports.record(PluginErrorReportsTest.failure(7), PluginErrorReports.Context.CACHE);
        CloudSync.setDisabledByCommand(true);
        assertTrue(CloudSync.describeLines().stream().anyMatch(line -> line.startsWith("Cloud error reports: off")));
        assertEquals(0, PluginErrorReports.drainForSync().size()); CloudSync.runOnceForTest(); assertEquals(0, syncs.size());
        CloudSync.setDisabledByCommand(false); CloudSync.runOnceForTest(); assertFalse(syncs.poll(5, TimeUnit.SECONDS).has("errors"));
    }

}
