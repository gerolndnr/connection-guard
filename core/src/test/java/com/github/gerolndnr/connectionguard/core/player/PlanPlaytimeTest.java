package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.*;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.github.gerolndnr.connectionguard.core.player.connectors.PlanConnector;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** Plan playtime into Player Intelligence: a stand-in for Plan's Query API, the clock and the upload ticks driven by hand. */
@Timeout(20)
class PlanPlaytimeTest {
    private static final UUID PLAYER = UUID.fromString("4b1c7d6e-2f3a-4c5b-9d8e-7f6a5b4c3d2e");
    private static final UUID LOBBY = UUID.fromString("11111111-1111-4111-8111-111111111111"), SURVIVAL = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final long NOW = 1_793_000_000_000L, DAY_START = 1_792_972_800_000L, DAY = TimeUnit.DAYS.toMillis(1);
    private static final String TAKES = "{\"accepted\":0,\"rejected\":0,\"enabled\":true,\"accept_kinds\":[%s],\"retry_in\":null}";
    @TempDir Path dir;
    private final AtomicLong now = new AtomicLong(NOW);
    private final Map<UUID, Long> minutesOn = new HashMap<>();
    private PlayerIntelUploadsTest.FakeSink sink;
    private long flushBefore, followUpBefore;
    private int planCalls;

    private final PlanConnector.Playtime plan = new PlanConnector.Playtime() {
        @Override public Collection<UUID> servers() { return Arrays.asList(LOBBY, SURVIVAL); }
        @Override public long millis(UUID player, UUID server, long after, long before) {
            planCalls++;
            assertEquals(DAY_START, after);
            assertEquals(DAY_START + DAY, before);
            return player.equals(PLAYER) ? TimeUnit.MINUTES.toMillis(minutesOn.getOrDefault(server, 0L)) : 0;
        }
    };

    @BeforeEach void start() {
        ConnectionGuard.applySettings(GuardSettings.defaults());
        flushBefore = PlayerIntelUploads.flushMillis;
        followUpBefore = PlayerIntelUploads.followUpMillis;
        PlayerIntelUploads.flushMillis = TimeUnit.HOURS.toMillis(1);
        PlayerIntelUploads.followUpMillis = TimeUnit.HOURS.toMillis(1);
        PlayerIntelUploads.clock = now::get;
        PlanConnector.clock = now::get;
        PlanConnector.pauseMillis = 0;
        sink = new PlayerIntelUploadsTest.FakeSink();
        PlayerIntelUploads.start(sink, true, dir, Logger.getLogger("test"));
        PlanConnector.start(plan);
    }

    @AfterEach void stop() {
        PlanConnector.resetForTest();
        PlayerIntelUploads.stop();
        PlayerIntelUploads.flushMillis = flushBefore;
        PlayerIntelUploads.followUpMillis = followUpBefore;
        PlayerIntelUploads.clock = System::currentTimeMillis;
        PlanConnector.clock = System::currentTimeMillis;
        PlanConnector.pauseMillis = 20;
    }

    private void takes(String... kinds) {
        StringJoiner list = new StringJoiner(",");
        for (String k : kinds) list.add("\"" + k + "\"");
        // Every answer repeats what Intel Cloud takes; the sink's default answer would not take playtime.
        for (int i = 0; i < 50; i++) sink.answer(200, String.format(TAKES, list));
        PlayerIntelUploads.runtimeForTest().tick(); // the probe
    }

    private void login(UUID uuid, IdentityTrust trust) {
        PlayerIntelUploads.decided(new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, trust, uuid, "198.51.100.23", Outcome.ALLOW,
                Reason.CHECKS_COMPLETE, Check.NEGATIVE, Check.KNOWN, now.get(), 40, false, EnumSet.noneOf(Flag.class), Collections.emptyList(),
                Collections.emptyList()), "Example_Player");
        PlayerIntelUploads.joined(uuid, "Example_Player", null);
    }

    /** Playtime items of the next batch. */
    private List<JsonObject> sentPlaytime() {
        PlayerIntelUploads.runtimeForTest().tick();
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : sink.last().getAsJsonArray("items"))
            if ("playtime".equals(e.getAsJsonObject().get("kind").getAsString())) out.add(e.getAsJsonObject());
        return out;
    }

    private static JsonObject fixtureItem() throws Exception {
        try (InputStream in = PlanPlaytimeTest.class.getResourceAsStream("/cloud-protocol/intel-contribution-request.json")) {
            for (JsonElement e : new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class).getAsJsonArray("items"))
                if ("playtime".equals(e.getAsJsonObject().get("kind").getAsString())) return e.getAsJsonObject();
        }
        throw new AssertionError("no playtime item in the fixture");
    }

    @Test void reportsAFinishedDaySummedOverServersInTheProtocolsShape() throws Exception {
        takes("login_observation", "playtime");
        login(PLAYER, IdentityTrust.AUTHENTICATED);
        sentPlaytime(); // the login itself
        minutesOn.put(LOBBY, 60L);
        minutesOn.put(SURVIVAL, 35L);

        now.set(DAY_START + DAY + TimeUnit.MINUTES.toMillis(10));
        PlanConnector.tick();
        assertEquals(0, planCalls, "nothing before 00:20 UTC of the next day");

        now.set(DAY_START + DAY + TimeUnit.MINUTES.toMillis(25));
        PlanConnector.tick();
        assertEquals(Collections.singletonList(fixtureItem()), sentPlaytime());
    }

    @Test void reportsTheDayAgainWhenALateSessionAddedMinutesThenForgetsIt() {
        takes("login_observation", "playtime");
        login(PLAYER, IdentityTrust.AUTHENTICATED);
        sentPlaytime();
        minutesOn.put(LOBBY, 30L);
        now.set(DAY_START + DAY + TimeUnit.MINUTES.toMillis(25));
        PlanConnector.tick();
        assertEquals(30, sentPlaytime().get(0).get("minutes").getAsInt());

        // At noon the same value is not sent again; a session that ended after midnight raises it.
        now.set(DAY_START + DAY + TimeUnit.HOURS.toMillis(12) + 1);
        PlanConnector.tick();
        assertEquals(0, PlayerIntelUploads.runtimeForTest().queuedForTest());
        minutesOn.put(LOBBY, 50L);
        now.set(DAY_START + 2 * DAY + TimeUnit.MINUTES.toMillis(25));
        PlanConnector.tick();
        assertEquals(50, sentPlaytime().get(0).get("minutes").getAsInt());

        int calls = planCalls;
        now.addAndGet(DAY);
        PlanConnector.tick();
        assertEquals(calls, planCalls, "three reports, then the day is forgotten");
    }

    @Test void nothingIsKeptOrSentWhileIntelCloudDoesNotTakePlaytime() {
        takes("login_observation", "punishment", "punishment_revoked");
        login(PLAYER, IdentityTrust.AUTHENTICATED);
        minutesOn.put(LOBBY, 90L);
        now.set(DAY_START + DAY + TimeUnit.MINUTES.toMillis(25));
        PlanConnector.tick();
        assertEquals(0, planCalls);
        assertFalse(PlayerIntelUploads.played(PLAYER, DAY_START, 90));
    }

    @Test void onlyVerifiedLoginsAndPlausibleDaysCount() {
        takes("login_observation", "playtime");
        UUID forwarded = UUID.fromString("9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b");
        login(forwarded, IdentityTrust.FORWARDED);
        minutesOn.put(LOBBY, 90L);
        now.set(DAY_START + DAY + TimeUnit.MINUTES.toMillis(25));
        PlanConnector.tick();
        assertEquals(0, planCalls, "an unverified identity is not looked up in Plan");

        assertFalse(PlayerIntelUploads.played(PLAYER, now.get() - now.get() % DAY, 30), "today is not finished");
        assertFalse(PlayerIntelUploads.played(PLAYER, DAY_START - 7 * DAY, 30), "older than six days");
        assertFalse(PlayerIntelUploads.played(PLAYER, DAY_START + 1, 30), "not the start of a day");
        assertFalse(PlayerIntelUploads.played(PLAYER, DAY_START, 1441), "more than a day");
        assertTrue(PlayerIntelUploads.played(PLAYER, DAY_START, 1440));
    }

    @Test void aFailingPlanDoesNotStopTheOthers() {
        takes("login_observation", "playtime");
        login(PLAYER, IdentityTrust.AUTHENTICATED);
        sentPlaytime();
        PlanConnector.resetForTest();
        PlanConnector.start(new PlanConnector.Playtime() {
            @Override public Collection<UUID> servers() { return Collections.singletonList(LOBBY); }
            @Override public long millis(UUID player, UUID server, long after, long before) { throw new IllegalStateException("Plan's database is down"); }
        });
        login(PLAYER, IdentityTrust.AUTHENTICATED);
        now.set(DAY_START + DAY + TimeUnit.MINUTES.toMillis(25));
        assertDoesNotThrow(PlanConnector::tick);
        assertTrue(PlanConnector.describe().contains("1 failed"), PlanConnector.describe());
    }
}
