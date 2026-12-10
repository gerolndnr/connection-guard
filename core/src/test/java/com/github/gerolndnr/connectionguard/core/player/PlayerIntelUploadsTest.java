package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.*;
import com.github.gerolndnr.connectionguard.api.v1.DetectionMetadata;
import com.github.gerolndnr.connectionguard.api.v1.DetectionObservation;
import com.github.gerolndnr.connectionguard.api.v1.PunishmentRecord;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** Contributions without a network: a fake sink answers like apps/api and Intel Cloud, ticks are driven by hand. */
@Timeout(20)
class PlayerIntelUploadsTest {
    private static final UUID PLAYER = UUID.fromString("4b1c7d6e-2f3a-4c5b-9d8e-7f6a5b4c3d2e");
    private static final UUID OTHER = UUID.fromString("9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b");
    private static final String VALUE = "eyJ0aW1lc3RhbXAiOjE3OTMwMDAwMDAwMDB9", SIGNATURE = "c2lnbmF0dXJl";
    private static final String TAKES_ALL = "{\"accepted\":0,\"rejected\":0,\"enabled\":true,\"accept_kinds\":[\"login_observation\",\"punishment\",\"punishment_revoked\"],\"retry_in\":null}";
    private static final long NOW = 1_793_000_000_000L;
    private final Logger log = Logger.getAnonymousLogger();
    private final AtomicLong now = new AtomicLong(NOW);
    private FakeSink sink;
    private long flushBefore, followUpBefore;

    static final class FakeSink implements PlayerIntelUploads.Sink {
        volatile boolean linked = true;
        final List<JsonObject> requests = new ArrayList<>();
        final Deque<Object> answers = new ArrayDeque<>();
        @Override public boolean ready() { return linked; }
        @Override public synchronized PlayerIntelUploads.Reply send(JsonObject request) throws IOException {
            requests.add(request.deepCopy());
            Object next = answers.isEmpty() ? new PlayerIntelUploads.Reply(200, json(TAKES_ALL), 0) : answers.poll();
            if (next instanceof IOException) throw (IOException) next;
            return (PlayerIntelUploads.Reply) next;
        }
        void answer(int status, String body) { answers.add(new PlayerIntelUploads.Reply(status, body == null ? null : json(body), 0)); }
        synchronized JsonObject last() { return requests.get(requests.size() - 1); }
        synchronized int count() { return requests.size(); }
    }

    private static JsonObject json(String text) { return new Gson().fromJson(text, JsonObject.class); }

    @BeforeEach void start() {
        ConnectionGuard.applySettings(GuardSettings.defaults());
        flushBefore = PlayerIntelUploads.flushMillis;
        followUpBefore = PlayerIntelUploads.followUpMillis;
        PlayerIntelUploads.flushMillis = TimeUnit.HOURS.toMillis(1); // ticks below are driven by hand
        PlayerIntelUploads.followUpMillis = TimeUnit.HOURS.toMillis(1);
        PlayerIntelUploads.clock = now::get;
        sink = new FakeSink();
        PlayerIntelUploads.start(sink, true, log);
    }

    @AfterEach void stop() {
        PlayerIntelUploads.stop();
        PlayerIntelUploads.flushMillis = flushBefore;
        PlayerIntelUploads.followUpMillis = followUpBefore;
        PlayerIntelUploads.clock = System::currentTimeMillis;
    }

    private PlayerIntelUploads.Runtime runtime() { return PlayerIntelUploads.runtimeForTest(); }

    private static DecisionObservation login(UUID uuid, IdentityTrust trust, String ip, Check vpn, List<Source> sources) {
        return new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, trust, uuid, ip, Outcome.ALLOW, Reason.CHECKS_COMPLETE,
                vpn, Check.KNOWN, NOW, 40, false, EnumSet.noneOf(Flag.class), sources, Collections.emptyList());
    }

    private void loginAndJoin(UUID uuid, String name, String ip) {
        PlayerIntelUploads.decided(login(uuid, IdentityTrust.AUTHENTICATED, ip, Check.NEGATIVE, Collections.emptyList()), name);
        PlayerIntelUploads.joined(uuid, name, PlayerIntelUploads.Textures.of(VALUE, SIGNATURE));
    }

    /** The first answer tells what Intel Cloud takes. */
    private void probe() {
        runtime().tick();
        assertEquals(Collections.singletonList(PlayerIntelUploads.probe(NOW).toString()), items(sink.last()));
    }

    private static List<String> items(JsonObject request) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : request.getAsJsonArray("items")) out.add(e.toString());
        return out;
    }

    private static JsonObject fixture(String name) throws IOException {
        try (InputStream in = PlayerIntelUploadsTest.class.getResourceAsStream("/cloud-protocol/" + name)) {
            return new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
        }
    }

    @Test void theFirstRequestIsAProbeWithoutPlayerData() {
        List<String> logged = new ArrayList<>();
        log.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { logged.add(record.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        assertEquals(1, runtime().queuedForTest(), "kept in memory until Intel Cloud said what it takes");
        runtime().tick();
        JsonObject probe = sink.last();
        assertEquals(1, probe.get("protocol").getAsInt());
        assertTrue(probe.get("batch_id").getAsString().matches("[A-Za-z0-9_-]{8,64}"));
        String sent = probe.toString();
        assertFalse(sent.contains(PLAYER.toString()) || sent.contains("198.51.100.23") || sent.contains("Example_Player"), sent);
        assertEquals(new HashSet<>(Arrays.asList("login_observation", "punishment", "punishment_revoked")), runtime().kindsForTest());

        runtime().tick();
        assertEquals(2, sink.count());
        JsonObject login = sink.last().getAsJsonArray("items").get(0).getAsJsonObject();
        assertNotEquals(probe.get("batch_id"), sink.last().get("batch_id"));
        assertEquals(0, runtime().queuedForTest());
        assertTrue(logged.isEmpty(), "activating Player Intelligence contributions is quiet");
        assertEquals("login_observation", login.get("kind").getAsString());
        assertEquals(PLAYER.toString(), login.get("uuid").getAsString());
        assertEquals("Example_Player", login.get("name").getAsString());
        assertEquals("AUTHENTICATED", login.get("trust").getAsString());
        assertEquals("198.51.100.23", login.get("address").getAsString());
        assertEquals("UNKNOWN", login.get("address_class").getAsString(), "residential is never claimed");
        assertEquals(VALUE, login.getAsJsonObject("textures").get("value").getAsString());
    }

    @Test void itemsHaveExactlyTheShapeOfTheProtocolFixture() throws IOException {
        probe();
        PlayerIntelUploads.decided(login(PLAYER, IdentityTrust.AUTHENTICATED, "198.51.100.23", Check.NEGATIVE, Collections.emptyList()), "Example_Player");
        PlayerIntelUploads.joined(PLAYER, "Example_Player", PlayerIntelUploads.Textures.of(VALUE, SIGNATURE));
        now.set(1_793_000_060_000L);
        assertTrue(PunishmentFeeds.issued("litebans", "bans:1042", PLAYER, PunishmentRecord.Type.BAN, "&4Hacking", 1_793_000_050_000L, 0, false));
        assertTrue(PunishmentFeeds.revoked("litebans", "mutes:77", 1_793_000_060_000L));
        runtime().tick();
        JsonArray expected = fixture("intel-contribution-request.json").getAsJsonArray("items");
        JsonArray sent = sink.last().getAsJsonArray("items");
        JsonObject login = expected.get(0).getAsJsonObject().deepCopy();
        login.addProperty("address_class", "UNKNOWN");
        assertEquals(login, sent.get(0));
        assertEquals(expected.get(1), sent.get(1));
        assertEquals(expected.get(2), sent.get(2));
        assertEquals(new HashSet<>(Arrays.asList("protocol", "batch_id", "items")), sink.last().keySet());
    }

    @Test void onlyVerifiedAccountsAreCollectedAndOnlyUsefulAddressesSent() {
        probe();
        PlayerIntelUploads.decided(login(OTHER, IdentityTrust.FORWARDED, "198.51.100.24", Check.NEGATIVE, Collections.emptyList()), "Unverified");
        PlayerIntelUploads.joined(OTHER, "Unverified", null);
        UUID offline = UUID.nameUUIDFromBytes("OfflinePlayer:Someone".getBytes(StandardCharsets.UTF_8));
        PlayerIntelUploads.decided(login(offline, IdentityTrust.AUTHENTICATED, "198.51.100.25", Check.NEGATIVE, Collections.emptyList()), "Someone");
        PlayerIntelUploads.joined(offline, "Someone", null);
        assertEquals(0, runtime().queuedForTest(), "forwarded and offline-mode identities say nothing about a Java account");

        PlayerIntelUploads.decided(login(PLAYER, IdentityTrust.AUTHENTICATED, "198.51.100.23", Check.POSITIVE, Collections.emptyList()), "Example_Player");
        PlayerIntelUploads.joined(PLAYER, "Example_Player", null);
        Map<DetectionMetadata.Type, Boolean> hosting = Collections.singletonMap(DetectionMetadata.Type.HOSTING, true);
        Source datacenter = new Source("ipapi", Scope.VPN, DetectionObservation.negative(new DetectionMetadata(hosting, null, null, null, null, null, null)), 5, true, false);
        PlayerIntelUploads.decided(login(OTHER, IdentityTrust.VERIFIED_FORWARDING, "198.51.100.26", Check.NEGATIVE, Collections.singletonList(datacenter)), "Hosted");
        PlayerIntelUploads.joined(OTHER, "Hosted", null);
        UUID local = UUID.fromString("1b1c7d6e-2f3a-4c5b-9d8e-7f6a5b4c3d2e");
        PlayerIntelUploads.decided(login(local, IdentityTrust.PLATFORM_ONLINE, "10.0.0.5", Check.NEGATIVE, Collections.emptyList()), "Local");
        PlayerIntelUploads.joined(local, "Local", null);
        runtime().tick();
        JsonArray sent = sink.last().getAsJsonArray("items");
        assertEquals(3, sent.size());
        assertEquals("VPN", sent.get(0).getAsJsonObject().get("address_class").getAsString());
        assertEquals("HOSTING", sent.get(1).getAsJsonObject().get("address_class").getAsString());
        assertEquals("UNKNOWN", sent.get(2).getAsJsonObject().get("address_class").getAsString());
        for (JsonElement e : sent) assertFalse(e.getAsJsonObject().has("address"), "a VPN, hosting or private address links nobody and is not sent");
    }

    @Test void aLoginCountsOnlyOnceThePlayerJoinedWithTheSameName() {
        probe();
        PlayerIntelUploads.decided(login(PLAYER, IdentityTrust.AUTHENTICATED, "198.51.100.23", Check.NEGATIVE, Collections.emptyList()), "Example_Player");
        assertEquals(1, runtime().pendingForTest());
        PlayerIntelUploads.joined(PLAYER, "Someone_Else", null);
        assertEquals(0, runtime().queuedForTest());
        PlayerIntelUploads.decided(login(PLAYER, IdentityTrust.AUTHENTICATED, "198.51.100.23", Check.NEGATIVE, Collections.emptyList()), "Example_Player");
        now.addAndGet(PlayerIntelUploads.PENDING_MILLIS + 1);
        PlayerIntelUploads.joined(PLAYER, "Example_Player", null);
        assertEquals(0, runtime().queuedForTest(), "a join more than a minute later is not this login");
        PlayerIntelUploads.decided(new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, IdentityTrust.AUTHENTICATED, PLAYER, "198.51.100.23",
                Outcome.DENY, Reason.CHECKS_COMPLETE, Check.POSITIVE, Check.KNOWN, NOW, 40, false, EnumSet.noneOf(Flag.class),
                Collections.emptyList(), Collections.emptyList()), "Example_Player");
        assertEquals(0, runtime().pendingForTest(), "a refused login is never contributed");
    }

    @Test void punishmentsAreValidatedAndDeduplicated() {
        probe();
        assertTrue(PunishmentFeeds.issued("litebans", "bans:1", PLAYER, PunishmentRecord.Type.BAN, "KillAura", NOW - 1000, NOW + 86_400_000, true));
        assertFalse(PunishmentFeeds.issued("litebans", "bans:1", PLAYER, PunishmentRecord.Type.BAN, "KillAura", NOW - 1000, NOW + 86_400_000, true), "the same entry twice");
        UUID offline = UUID.nameUUIDFromBytes("OfflinePlayer:Someone".getBytes(StandardCharsets.UTF_8));
        assertFalse(PunishmentFeeds.issued("litebans", "bans:2", offline, PunishmentRecord.Type.BAN, "x", NOW, 0, false));
        assertFalse(PunishmentFeeds.issued("litebans", "bans:3", PLAYER, PunishmentRecord.Type.BAN, "x", NOW + 3_600_000, 0, false), "issued in the future");
        assertFalse(PunishmentFeeds.issued("litebans", "bans:4", PLAYER, PunishmentRecord.Type.BAN, "x", NOW, NOW - 5, false), "ends before it starts");
        assertFalse(PunishmentFeeds.issued("litebans", "bans/5", PLAYER, PunishmentRecord.Type.BAN, "x", NOW, 0, false), "ref outside the protocol alphabet");
        assertTrue(PunishmentFeeds.issued("my-plugin", "1", PLAYER, PunishmentRecord.Type.MUTE, null, NOW, 0, false));
        runtime().tick();
        JsonArray sent = sink.last().getAsJsonArray("items");
        assertEquals(2, sent.size());
        JsonObject ban = sent.get(0).getAsJsonObject();
        assertEquals("litebans:bans:1", ban.get("ref").getAsString());
        assertEquals("cheating", ban.get("category").getAsString());
        assertTrue(ban.get("ip_ban").getAsBoolean());
        assertEquals(NOW + 86_400_000, ban.get("expires_at").getAsLong());
        assertFalse(ban.toString().contains("KillAura"), "the reason text never leaves the server");
        JsonObject mute = sent.get(1).getAsJsonObject();
        assertEquals("other", mute.get("source").getAsString(), "an unknown plugin is sent as other");
        assertEquals("my-plugin:1", mute.get("ref").getAsString());
        assertEquals("unknown", mute.get("category").getAsString());
        assertTrue(mute.get("expires_at").isJsonNull());
    }

    @Test void onlyKindsIntelCloudTakesAreCollected() {
        sink.answer(200, "{\"accepted\":0,\"rejected\":0,\"enabled\":true,\"accept_kinds\":[\"punishment\"],\"retry_in\":null}");
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        runtime().tick();
        assertEquals(0, runtime().queuedForTest(), "the queued login is dropped once logins are not taken");
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        assertEquals(0, runtime().pendingForTest());
        assertFalse(PunishmentFeeds.revoked("litebans", "bans:1", NOW));
        assertTrue(PunishmentFeeds.issued("litebans", "bans:1", PLAYER, PunishmentRecord.Type.BAN, "x", NOW, 0, false));
        runtime().tick();
        assertEquals("punishment", sink.last().getAsJsonArray("items").get(0).getAsJsonObject().get("kind").getAsString());
    }

    @Test void anOptedOutNetworkSendsNothingButAProbeAfterRetryIn() {
        sink.answer(200, "{\"accepted\":0,\"rejected\":0,\"enabled\":false,\"accept_kinds\":[],\"retry_in\":3600}");
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        runtime().tick();
        assertEquals("opted_out", runtime().pausedForTest());
        assertEquals(0, runtime().queuedForTest());
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        assertFalse(PunishmentFeeds.issued("litebans", "bans:1", PLAYER, PunishmentRecord.Type.BAN, "x", NOW, 0, false));
        assertEquals(0, runtime().queuedForTest());
        runtime().tick();
        assertEquals(1, sink.count(), "nothing during the pause");
        now.addAndGet(TimeUnit.HOURS.toMillis(1) + 1);
        runtime().tick();
        assertEquals(2, sink.count());
        assertEquals(1, sink.last().getAsJsonArray("items").size());
        assertEquals("probe", sink.last().getAsJsonArray("items").get(0).getAsJsonObject().get("ref").getAsString());
        assertNull(runtime().pausedForTest(), "opted back in");
    }

    @Test void withoutTheAgreementNothingIsCollectedAndItIsAskedAgainSoon() {
        sink.answer(403, "{\"error\":\"agreement_required\",\"retry_in\":3600}");
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        runtime().tick();
        assertEquals("agreement_required", runtime().pausedForTest());
        assertEquals(0, runtime().queuedForTest());
        assertFalse(PlayerIntelUploads.collecting("punishment"));
        now.addAndGet(PlayerIntelUploads.AGREEMENT_PAUSE + 1);
        runtime().tick();
        assertEquals(2, sink.count(), "asked again after ten minutes, not an hour");
        assertTrue(PlayerIntelUploads.collecting("punishment"));
    }

    @Test void aFailedBatchIsRetriedWithTheSameId() {
        probe();
        assertTrue(PunishmentFeeds.issued("litebans", "bans:1", PLAYER, PunishmentRecord.Type.BAN, "x", NOW, 0, false));
        sink.answers.add(new IOException("down"));
        sink.answer(500, "{\"error\":\"internal\",\"retry_in\":null}");
        sink.answer(429, "{\"error\":\"rate_limited\",\"retry_in\":30}");
        runtime().tick();
        String id = sink.last().get("batch_id").getAsString();
        runtime().tick();
        assertEquals(2, sink.count(), "waits before the retry");
        for (int i = 0; i < 3; i++) { runtime().retryNowForTest(); runtime().tick(); }
        assertEquals(5, sink.count());
        for (int i = 1; i < 5; i++) assertEquals(id, sink.requests.get(i).get("batch_id").getAsString());
        assertEquals(0, runtime().queuedForTest());
        runtime().tick();
        assertEquals(5, sink.count(), "accepted, nothing left");
    }

    @Test void largeQueuesLeaveInBoundedBatches() {
        probe();
        for (int i = 0; i < 1200; i++) PunishmentFeeds.issued("litebans", "warnings:" + i, PLAYER, PunishmentRecord.Type.WARN, "spam", NOW, 0, false);
        runtime().tick();
        assertEquals(PlayerIntelUploads.BATCH_ITEMS, sink.last().getAsJsonArray("items").size());
        sink.answer(413, "{\"error\":\"payload_too_large\",\"retry_in\":null}");
        runtime().tick();
        assertEquals(700, runtime().queuedForTest(), "a refused batch goes back to the queue");
        runtime().tick();
        assertTrue(sink.last().toString().getBytes(StandardCharsets.UTF_8).length <= PlayerIntelUploads.BATCH_BYTES / 2 + 1024);
    }

    @Test void unlinkingAndTheLocalSwitchDropEverything() {
        probe();
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        PlayerIntelUploads.unlinked();
        assertEquals(0, runtime().queuedForTest());
        assertNull(runtime().kindsForTest(), "a new link starts with a new probe");

        sink.linked = false;
        assertFalse(PlayerIntelUploads.collecting("login_observation"));
        runtime().tick();
        assertEquals(1, sink.count(), "an unlinked server sends nothing");
        sink.linked = true;
        probe();
        loginAndJoin(PLAYER, "Example_Player", "198.51.100.23");
        PlayerIntelUploads.configure(false);
        assertEquals(0, runtime().queuedForTest());
        assertFalse(PlayerIntelUploads.collecting("punishment"));
        runtime().tick();
        assertEquals(2, sink.count());
        assertTrue(PlayerIntelUploads.describe().contains("off (cloud.contribute-player-intel: false)"), PlayerIntelUploads.describe());
    }

    @Test void anOutdatedPluginStopsUntilRestart() {
        sink.answer(426, "{\"error\":\"unsupported_protocol\",\"retry_in\":null}");
        runtime().tick();
        assertEquals("outdated", runtime().pausedForTest());
        now.addAndGet(TimeUnit.DAYS.toMillis(2));
        runtime().tick();
        assertEquals(1, sink.count());
        assertTrue(PlayerIntelUploads.describe().contains("stopped"), PlayerIntelUploads.describe());
    }

    @Test void aSelfHostedCloudWithoutIntelCloudIsAskedDaily() {
        sink.answer(503, "{\"error\":\"intel_unavailable\",\"retry_in\":86400}");
        runtime().tick();
        assertEquals("unavailable", runtime().pausedForTest());
        sink.answer(503, "{\"error\":\"intel_unavailable\",\"retry_in\":60}");
        now.addAndGet(TimeUnit.DAYS.toMillis(1) + 1);
        runtime().tick();
        assertEquals("unavailable", runtime().pausedForTest(), "a short intel_unavailable is a transient failure, retried");
        assertEquals(2, sink.count());
    }

    @Test void texturesMustBePlainBase64WithinTheLimits() {
        assertNotNull(PlayerIntelUploads.Textures.of(VALUE, SIGNATURE));
        assertNull(PlayerIntelUploads.Textures.of(VALUE, null));
        assertNull(PlayerIntelUploads.Textures.of("not base64!", SIGNATURE));
        StringBuilder huge = new StringBuilder();
        while (huge.length() <= 8192) huge.append("AAAA");
        assertNull(PlayerIntelUploads.Textures.of(huge.toString(), SIGNATURE));
    }

    @Test void publicAddressesOnly() {
        assertTrue(PlayerIntelUploads.publicAddress("198.51.100.23"));
        assertTrue(PlayerIntelUploads.publicAddress("2001:db8::1"));
        for (String ip : new String[]{"10.1.2.3", "192.168.0.1", "172.16.5.4", "127.0.0.1", "100.64.0.1", "169.254.1.1", "0.0.0.0", "::1", "fd00::1", "fe80::1", "example.com", null})
            assertFalse(PlayerIntelUploads.publicAddress(ip), String.valueOf(ip));
    }
}
