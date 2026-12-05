package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.*;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.github.gerolndnr.connectionguard.core.extensions.DecisionObservers;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelSettings;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelSource;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUnavailable;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUnavailable.Kind;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelligence;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Intel Cloud lookups through an in-process fake of the cloud API, with the shared protocol fixtures. */
@Timeout(20)
class IntelCloudPlayerSourceTest {
    private static final UUID FLAGGED = UUID.fromString("4b1c7d6e-2f3a-4c5b-9d8e-7f6a5b4c3d2e");
    private static final UUID CLEAN = UUID.fromString("9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b");
    private static final String BEARER = "Bearer ins_AAAAAAAAAAAAAAAAAAAAAAAA.cgs_" + new String(new char[48]).replace('\0', 's');
    @TempDir Path dir;
    private HttpServer server;
    private final BlockingQueue<JsonObject> lookups = new LinkedBlockingQueue<>();
    private volatile String syncResponse = sync(false);
    private volatile int lookupStatus = 200;
    private volatile String lookupBody;
    private IntelCloudPlayerSource source;

    @BeforeEach void start() throws IOException {
        CloudSync.newInstallDelaySeconds = 3600; // tests drive every sync themselves
        CloudSync.setConsole(null);
        CloudSync.resetErrorReportsForTest();
        DecisionObservers.closeAll();
        ConnectionGuard.applySettings(GuardSettings.defaults());
        lookupBody = fixture("intel-lookup-response.json");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/installs", ex -> respond(ex, 201, "{\"install_id\":\"ins_AAAAAAAAAAAAAAAAAAAAAAAA\",\"secret\":\"cgs_"
                + new String(new char[48]).replace('\0', 's') + "\",\"link_code\":\"7KQM-4P2X\","
                + "\"link_url\":\"https://app.connectionguard.net/link/7KQM-4P2X\",\"claimed\":false,\"next_sync_in\":60}"));
        server.createContext("/v1/sync", ex -> { ex.getRequestBody().close(); respond(ex, 200, syncResponse); });
        server.createContext("/v1/intel/lookup", ex -> {
            assertEquals(BEARER, ex.getRequestHeaders().getFirst("Authorization"));
            assertEquals("gzip", ex.getRequestHeaders().getFirst("Content-Encoding"));
            assertTrue(ex.getRequestHeaders().getFirst("User-Agent").startsWith("ConnectionGuard/"));
            try (Reader r = new InputStreamReader(new GZIPInputStream(ex.getRequestBody()), StandardCharsets.UTF_8)) {
                lookups.add(new Gson().fromJson(r, JsonObject.class));
            }
            if (lookupStatus == 429) ex.getResponseHeaders().add("Retry-After", "30");
            respond(ex, lookupStatus, lookupBody);
        });
        server.start();
        source = new IntelCloudPlayerSource();
    }

    @AfterEach void stop() {
        CloudSync.newInstallDelaySeconds = 1;
        PlayerIntelligence.shutdown(); PlayerIntelligence.setNotifier(null);
        source.close();
        CloudSync.stop();
        server.stop(0);
        DecisionObservers.closeAll();
    }

    private static void respond(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, out.length); ex.getResponseBody().write(out); ex.close();
    }
    private static String sync(boolean claimed) {
        return "{\"next_sync_in\":60,\"live\":false,\"claimed\":" + claimed + ",\"network_name\":" + (claimed ? "\"Net\"" : "null") + ","
                + "\"link_code\":" + (claimed ? "null" : "\"7KQM-4P2X\"") + ",\"link_url\":" + (claimed ? "null" : "\"https://app.connectionguard.net/link/7KQM-4P2X\"")
                + ",\"accept_events\":" + claimed + ",\"commands\":[]}";
    }
    private static String fixture(String name) throws IOException {
        try (InputStream in = IntelCloudPlayerSourceTest.class.getResourceAsStream("/cloud-protocol/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
    private void startSync() {
        Map<String, Object> config = new HashMap<>();
        config.put("cloud.endpoint", "http://127.0.0.1:" + server.getAddress().getPort());
        CloudSync.start(dir, config::get, Platform.VELOCITY, "Velocity 3.4.0", "0.6.3-test", Logger.getLogger("test"));
    }
    private void link() {
        startSync();
        CloudSync.runOnceForTest();            // install: anonymous, link state not known yet
        syncResponse = sync(true);
        CloudSync.runOnceForTest();            // the API confirms the link
    }
    private Kind failure(int status, String body) {
        lookupStatus = status; lookupBody = body;
        return assertThrows(PlayerIntelUnavailable.class, () -> source.lookup(Collections.singletonList(FLAGGED), false)).kind;
    }

    @Test void nothingIsSentBeforeTheApiConfirmedTheLink() throws Exception {
        assertFalse(source.ready());
        assertEquals(Kind.NOT_LINKED, assertThrows(PlayerIntelUnavailable.class, () -> source.lookup(Collections.singletonList(FLAGGED), false)).kind);
        startSync();
        CloudSync.runOnceForTest();
        assertFalse(source.ready(), "a fresh install is unlinked");
        CloudSync.runOnceForTest();
        assertFalse(source.ready());
        assertNull(lookups.poll(200, TimeUnit.MILLISECONDS));
        syncResponse = sync(true); CloudSync.runOnceForTest();
        assertTrue(source.ready());
        syncResponse = sync(false); CloudSync.runOnceForTest();
        assertFalse(source.ready(), "unlinking stops lookups at once");
        assertNull(lookups.poll());
    }

    @Test void lookupMatchesTheProtocolFixtures() throws Exception {
        link();
        PlayerIntelSource.Result result = source.lookup(Arrays.asList(FLAGGED, CLEAN), false);
        JsonObject request = lookups.poll(5, TimeUnit.SECONDS);
        JsonObject expected = new Gson().fromJson(fixture("intel-lookup-request.json"), JsonObject.class);
        assertEquals(expected, request, "the request is exactly the fixture");
        assertEquals(2, result.players.size());
        assertEquals(20, result.retryIn);
        assertEquals("ban_in_force", result.players.get(0).flags.get(0).code);

        lookupBody = fixture("intel-lookup-response-full.json");
        PlayerIntelSource.Result full = source.lookup(Collections.singletonList(FLAGGED), true);
        assertEquals("full", lookups.poll(5, TimeUnit.SECONDS).get("detail").getAsString());
        assertEquals(2, full.players.get(0).section("account").getAsJsonArray("names").size());
    }

    @Test void errorsMapToWhatStaffCanDoAboutThem() throws Exception {
        link();
        assertEquals(Kind.AGREEMENT_REQUIRED, failure(403, "{\"error\":\"agreement_required\",\"retry_in\":3600}"));
        assertEquals(Kind.NOT_LINKED, failure(403, "{\"error\":\"not_linked\",\"retry_in\":3600}"));
        assertEquals(Kind.NOT_LINKED, failure(401, "{\"error\":\"unauthorized\",\"retry_in\":null}"));
        assertEquals(Kind.RATE_LIMITED, failure(429, "{\"error\":\"rate_limited\",\"retry_in\":30}"));
        assertEquals(Kind.UNAVAILABLE, failure(503, "{\"error\":\"intel_unavailable\",\"retry_in\":86400}"));
        assertEquals(Kind.UNAVAILABLE, failure(404, "Not Found"));
        assertEquals(Kind.OUTDATED, failure(426, "{\"error\":\"unsupported_protocol\",\"retry_in\":null}"));
        assertEquals(Kind.FAILED, failure(500, "{\"error\":\"internal\",\"retry_in\":null}"));
        assertEquals(Kind.FAILED, failure(200, "{\"players\":\"no\"}"));
        StringBuilder huge = new StringBuilder("{\"players\":[],\"retry_in\":null,\"pad\":\"");
        while (huge.length() <= IntelCloudPlayerSource.MAX_RESPONSE) huge.append("xxxxxxxxxxxxxxxx");
        assertEquals(Kind.FAILED, failure(200, huge.append("\"}").toString()));
    }

    @Test void retryDelaysComeFromTheAnswer() {
        List<UUID> asked = Collections.singletonList(FLAGGED);
        JsonObject agreement = new Gson().fromJson("{\"error\":\"agreement_required\",\"retry_in\":3600}", JsonObject.class);
        PlayerIntelUnavailable missing = assertThrows(PlayerIntelUnavailable.class, () -> IntelCloudPlayerSource.answer(403, agreement, 0, asked, 0));
        assertEquals(TimeUnit.MINUTES.toMillis(10), missing.retryAfterMillis, "asked again every ten minutes, so accepting the terms takes effect soon");
        JsonObject limited = new Gson().fromJson("{\"error\":\"rate_limited\",\"retry_in\":45}", JsonObject.class);
        assertEquals(45_000, assertThrows(PlayerIntelUnavailable.class, () -> IntelCloudPlayerSource.answer(429, limited, 0, asked, 0)).retryAfterMillis);
        assertEquals(12_000, assertThrows(PlayerIntelUnavailable.class, () -> IntelCloudPlayerSource.answer(429, null, 12_000, asked, 0)).retryAfterMillis);
    }

    @Test void anAdmittedVerifiedLoginIsLookedUpFromTheCloudObserver() throws Exception {
        link();
        List<String> warnings = new CopyOnWriteArrayList<>();
        PlayerIntelligence.setNotifier((line, permission) -> warnings.add(line.plain()));
        PlayerIntelligence.configure(new PlayerIntelSettings(k -> null));
        DecisionObservers.publish(new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, IdentityTrust.AUTHENTICATED, FLAGGED,
                "203.0.113.24", Outcome.ALLOW, Reason.CHECKS_COMPLETE, Check.NEGATIVE, Check.KNOWN, System.currentTimeMillis(), 90, false,
                EnumSet.noneOf(Flag.class), Collections.emptyList(), Collections.emptyList()));
        JsonObject request = lookups.poll(5, TimeUnit.SECONDS);
        assertNotNull(request, "the cloud observer starts the lookup");
        assertEquals(FLAGGED.toString(), request.getAsJsonArray("uuids").get(0).getAsString());
        PlayerIntelligence.joined(FLAGGED, "Example_Player");
        for (int i = 0; i < 300 && warnings.isEmpty(); i++) Thread.sleep(10);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("Example_Player"), warnings.get(0));

        DecisionObservers.publish(new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, IdentityTrust.FORWARDED, CLEAN,
                "203.0.113.25", Outcome.ALLOW, Reason.CHECKS_COMPLETE, Check.NEGATIVE, Check.KNOWN, System.currentTimeMillis(), 90, false,
                EnumSet.noneOf(Flag.class), Collections.emptyList(), Collections.emptyList()));
        assertNull(lookups.poll(500, TimeUnit.MILLISECONDS), "an unverified forwarded UUID is never sent");
    }
}
