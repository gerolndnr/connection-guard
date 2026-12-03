package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.github.gerolndnr.connectionguard.core.extensions.DecisionObservers;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Platform;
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

/** Contributions through an in-process fake of the cloud API: only to the own endpoint, only while linked. */
@Timeout(20)
class IntelCloudContributionSinkTest {
    private static final String BEARER = "Bearer ins_AAAAAAAAAAAAAAAAAAAAAAAA.cgs_" + new String(new char[48]).replace('\0', 's');
    @TempDir Path dir;
    private HttpServer server;
    private final BlockingQueue<JsonObject> contributions = new LinkedBlockingQueue<>();
    private volatile String syncResponse = sync(false);
    private volatile String contributionResponse;

    @BeforeEach void start() throws IOException {
        CloudSync.newInstallDelaySeconds = 3600; // tests drive every sync themselves
        CloudSync.setConsole(null);
        CloudSync.resetErrorReportsForTest();
        DecisionObservers.closeAll();
        ConnectionGuard.applySettings(GuardSettings.defaults());
        contributionResponse = fixture("intel-contribution-response.json");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/installs", ex -> respond(ex, 201, "{\"install_id\":\"ins_AAAAAAAAAAAAAAAAAAAAAAAA\",\"secret\":\"cgs_"
                + new String(new char[48]).replace('\0', 's') + "\",\"link_code\":\"7KQM-4P2X\","
                + "\"link_url\":\"https://app.connectionguard.net/link/7KQM-4P2X\",\"claimed\":false,\"next_sync_in\":60}"));
        server.createContext("/v1/sync", ex -> {
            try (InputStream body = ex.getRequestBody()) {
                byte[] b = new byte[8192]; StringBuilder all = new StringBuilder(); int n;
                InputStream in = "gzip".equals(ex.getRequestHeaders().getFirst("Content-Encoding")) ? new GZIPInputStream(body) : body;
                while ((n = in.read(b)) > 0) all.append(new String(b, 0, n, StandardCharsets.UTF_8));
                assertFalse(all.toString().contains("login_observation"), "contributions never travel with /v1/sync");
            }
            respond(ex, 200, syncResponse);
        });
        server.createContext("/v1/intel/contributions", ex -> {
            assertEquals(BEARER, ex.getRequestHeaders().getFirst("Authorization"));
            assertEquals("gzip", ex.getRequestHeaders().getFirst("Content-Encoding"));
            try (Reader r = new InputStreamReader(new GZIPInputStream(ex.getRequestBody()), StandardCharsets.UTF_8)) {
                contributions.add(new Gson().fromJson(r, JsonObject.class));
            }
            respond(ex, 200, contributionResponse);
        });
        server.start();
    }

    @AfterEach void stop() {
        CloudSync.newInstallDelaySeconds = 1;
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
        try (InputStream in = IntelCloudContributionSinkTest.class.getResourceAsStream("/cloud-protocol/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
    private void startSync(Map<String, Object> extra) {
        Map<String, Object> config = new HashMap<>(extra);
        config.put("cloud.endpoint", "http://127.0.0.1:" + server.getAddress().getPort());
        CloudSync.start(dir, config::get, Platform.VELOCITY, "Velocity 3.4.0", "0.6.3-test", Logger.getLogger("test"));
    }

    @Test void collectingStartsWithTheConfirmedLinkAndStopsWithTheUnlink() throws Exception {
        startSync(Collections.emptyMap());
        assertFalse(PlayerIntelUploads.collecting("punishment"), "nothing before the API confirmed the link");
        CloudSync.runOnceForTest();
        assertFalse(PlayerIntelUploads.collecting("punishment"), "a fresh install is unlinked");
        syncResponse = sync(true);
        CloudSync.runOnceForTest();
        assertTrue(PlayerIntelUploads.collecting("punishment"));
        assertTrue(PlayerIntelUploads.describe().contains("asking Intel Cloud"), PlayerIntelUploads.describe());
        syncResponse = sync(false);
        CloudSync.runOnceForTest();
        assertFalse(PlayerIntelUploads.collecting("punishment"));
        assertNull(contributions.poll(300, TimeUnit.MILLISECONDS), "an unlinked server sends nothing");
    }

    @Test void theSinkPostsToTheOwnEndpointWithTheInstallCredential() throws Exception {
        IntelCloudContributionSink sink = new IntelCloudContributionSink();
        try {
            assertFalse(sink.ready());
            assertEquals(401, sink.send(new JsonObject()).status, "no request without a confirmed link");
            assertNull(contributions.poll());
            startSync(Collections.emptyMap());
            CloudSync.runOnceForTest();
            syncResponse = sync(true);
            CloudSync.runOnceForTest();
            assertTrue(sink.ready());
            JsonObject request = new Gson().fromJson(fixture("intel-contribution-request.json"), JsonObject.class);
            PlayerIntelUploads.Reply reply = sink.send(request);
            assertEquals(request, contributions.poll(5, TimeUnit.SECONDS));
            assertEquals(200, reply.status);
            assertTrue(reply.body.get("enabled").getAsBoolean());
            assertEquals(3, reply.body.getAsJsonArray("accept_kinds").size());
        } finally { sink.close(); }
    }

    @Test void theLocalSwitchKeepsEverythingHere() {
        startSync(Collections.singletonMap("cloud.contribute-player-intel", false));
        CloudSync.runOnceForTest();
        syncResponse = sync(true);
        CloudSync.runOnceForTest();
        assertFalse(PlayerIntelUploads.collecting("punishment"));
        assertTrue(PlayerIntelUploads.describe().contains("cloud.contribute-player-intel: false"), PlayerIntelUploads.describe());
        startSync(Collections.emptyMap()); // reload with the switch back on keeps the link
        assertTrue(PlayerIntelUploads.collecting("punishment"));
    }
}
