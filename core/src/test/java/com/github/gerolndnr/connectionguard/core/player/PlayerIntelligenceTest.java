package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.*;
import com.github.gerolndnr.connectionguard.core.commands.PlayerCommands;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Player Intelligence against a fake Intel Cloud that answers with the shared protocol fixtures. No network. */
@Timeout(20)
class PlayerIntelligenceTest {
    static final UUID FLAGGED = UUID.fromString("4b1c7d6e-2f3a-4c5b-9d8e-7f6a5b4c3d2e");
    static final UUID CLEAN = UUID.fromString("9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b");
    static final UUID OFFLINE = UUID.fromString("4f3c2b1a-0000-3000-8000-000000000003");

    /** Answers from fixtures, or with a programmed failure; records every call. */
    static final class FakeSource implements PlayerIntelSource {
        volatile boolean ready = true;
        final BlockingQueue<List<UUID>> calls = new LinkedBlockingQueue<>();
        final List<Boolean> full = new CopyOnWriteArrayList<>();
        final Deque<Object> answers = new ConcurrentLinkedDeque<>();
        volatile String fallback = "intel-lookup-response.json";
        @Override public boolean ready() { return ready; }
        @Override public Result lookup(List<UUID> uuids, boolean detail) {
            calls.add(new ArrayList<>(uuids)); full.add(detail);
            Object next = answers.poll();
            if (next instanceof PlayerIntelUnavailable) throw (PlayerIntelUnavailable) next;
            JsonObject body = next instanceof JsonObject ? (JsonObject) next : json(detail ? "intel-lookup-response-full.json" : fallback);
            return PlayerReport.parse(body, uuids, System.currentTimeMillis());
        }
    }

    private FakeSource source;
    private final List<String> notified = new CopyOnWriteArrayList<>();

    @BeforeEach void on() {
        PlayerIntelligence.batchDelayMillis = 50;
        source = new FakeSource();
        PlayerIntelligence.setNotifier((line, permission) -> { assertEquals(PlayerIntelligence.NOTIFY_PERMISSION, permission); notified.add(described(line)); });
        PlayerIntelligence.configure(settings(), source);
    }
    /** What staff can see and click: the text, each hover and each command. */
    static String described(com.github.gerolndnr.connectionguard.core.notice.ChatLine line) {
        StringBuilder out = new StringBuilder(line.plain());
        for (com.github.gerolndnr.connectionguard.core.notice.ChatLine.Part part : line.parts) {
            if (part.hover != null) out.append(" | ").append(part.hover);
            if (part.command != null) out.append(" | /").append(part.command);
        }
        return out.toString();
    }
    @AfterEach void off() { PlayerIntelligence.shutdown(); PlayerIntelligence.setNotifier(null); PlayerIntelligence.batchDelayMillis = 250; }

    static JsonObject json(String fixture) {
        try (InputStream in = PlayerIntelligenceTest.class.getResourceAsStream("/cloud-protocol/" + fixture)) {
            return new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
        } catch (IOException e) { throw new AssertionError(e); }
    }
    private static Object value(Map<String, Object> map, String path) {
        Object current = map;
        for (String key : path.split("\\.")) current = current instanceof Map ? ((Map<?, ?>) current).get(key) : null;
        return current;
    }
    private static PlayerIntelSettings settings(Object... pairs) {
        Map<String, Object> values = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return new PlayerIntelSettings(values::get);
    }
    static DecisionObservation decision(UUID uuid, IdentityTrust trust, Outcome outcome) {
        return new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, trust, uuid, "203.0.113.24", outcome,
                outcome == Outcome.DENY ? Reason.VPN_FLAG : Reason.CHECKS_COMPLETE, Check.NEGATIVE, Check.KNOWN,
                System.currentTimeMillis(), 120, false, EnumSet.noneOf(Flag.class), Collections.emptyList(), Collections.emptyList());
    }
    private void awaitNotified(int count) throws InterruptedException {
        for (int i = 0; i < 300 && notified.size() < count; i++) Thread.sleep(10);
    }

    // ---- settings ------------------------------------------------------------------------------------------------

    @Test void templateTurnsItOnAndAMissingSectionDoesToo() {
        Map<String, Object> yaml = new Yaml().load(getClass().getResourceAsStream("/config.yml"));
        PlayerIntelSettings template = new PlayerIntelSettings(k -> value(yaml, k));
        assertTrue(template.enabled);
        assertTrue(template.notifyStaff);
        assertEquals(PlayerFlag.Severity.WARNING, template.notifySeverity);
        assertEquals(30, template.cacheMinutes);
        PlayerIntelSettings upgraded = new PlayerIntelSettings(k -> null);
        assertTrue(upgraded.enabled);
        assertEquals(PlayerFlag.Severity.WARNING, upgraded.notifySeverity);
        assertNull(value(yaml, "provider.account"), "Mizan is asked by Intel Cloud now, never by the plugin");
        assertNull(value(yaml, "behavior.account"));
    }

    @Test void invalidSettingsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> settings("behavior.player-intelligence.notify-severity", "info"));
        assertThrows(IllegalArgumentException.class, () -> settings("behavior.player-intelligence.notify-severity", "verdict"));
        assertThrows(IllegalArgumentException.class, () -> settings("provider.cache.expiration.player", 0));
        assertThrows(IllegalArgumentException.class, () -> settings("provider.cache.expiration.player", 1441));
        assertEquals(PlayerFlag.Severity.NOTICE, settings("behavior.player-intelligence.notify-severity", "Notice").notifySeverity);
    }

    // ---- protocol ------------------------------------------------------------------------------------------------

    @Test void readsTheLookupFixture() {
        PlayerIntelSource.Result result = PlayerReport.parse(json("intel-lookup-response.json"), Arrays.asList(FLAGGED, CLEAN), 1000);
        assertEquals(20, result.retryIn);
        assertEquals(2, result.players.size());
        PlayerReport flagged = result.players.get(0);
        assertEquals(FLAGGED, flagged.uuid);
        assertEquals(1793000100000L, flagged.generatedAt);
        assertEquals(Arrays.asList("ban_in_force", "shared_address"), Arrays.asList(flagged.flags.get(0).code, flagged.flags.get(1).code));
        assertEquals(PlayerFlag.Severity.WARNING, flagged.flags.get(0).severity);
        assertEquals("punishments", flagged.flags.get(0).section);
        assertEquals(1, flagged.flagsAtLeast(PlayerFlag.Severity.WARNING).size());
        assertEquals(2, flagged.flagsAtLeast(PlayerFlag.Severity.NOTICE).size());
        assertEquals("pending", flagged.status.get("gameplay"));
        assertEquals(Arrays.asList("punishments", "account", "gameplay", "alts", "servers"), new ArrayList<>(flagged.status.keySet()));
        assertTrue(flagged.pending());
        assertEquals(20, flagged.retryIn);
        assertEquals(1, flagged.section("punishments").getAsJsonObject("in_force").get("bans").getAsInt());
        PlayerReport clean = result.players.get(1);
        assertTrue(clean.flags.isEmpty());
        assertFalse(clean.pending());
        assertEquals(-1, clean.retryIn, "only a report with pending sections is asked again");
        assertNull(clean.section("gameplay"));
    }

    @Test void keepsOnlyAskedPlayersAndRejectsMalformedAnswers() {
        assertEquals(1, PlayerReport.parse(json("intel-lookup-response.json"), Collections.singletonList(CLEAN), 0).players.size());
        JsonObject broken = json("intel-lookup-response.json");
        broken.getAsJsonArray("players").get(0).getAsJsonObject().addProperty("uuid", "not-a-uuid");
        assertEquals(PlayerIntelUnavailable.Kind.FAILED, assertThrows(PlayerIntelUnavailable.class,
                () -> PlayerReport.parse(broken, Arrays.asList(FLAGGED, CLEAN), 0)).kind);
        JsonObject badStatus = json("intel-lookup-response.json");
        badStatus.getAsJsonArray("players").get(1).getAsJsonObject().getAsJsonObject("sections").getAsJsonObject("punishments").addProperty("status", "maybe");
        assertThrows(PlayerIntelUnavailable.class, () -> PlayerReport.parse(badStatus, Arrays.asList(FLAGGED, CLEAN), 0));
        assertThrows(PlayerIntelUnavailable.class, () -> PlayerReport.parse(new JsonObject(), Arrays.asList(FLAGGED), 0));
        JsonObject retry = json("intel-lookup-response.json"); retry.addProperty("retry_in", 0);
        assertThrows(PlayerIntelUnavailable.class, () -> PlayerReport.parse(retry, Arrays.asList(FLAGGED), 0));
    }

    @Test void newerProtocolAdditionsAreToleratedAndServerTextCannotFormatChat() {
        JsonObject body = json("intel-lookup-response.json");
        body.addProperty("added_later", true);
        JsonObject player = body.getAsJsonArray("players").get(0).getAsJsonObject();
        player.getAsJsonObject("sections").add("reputation", new JsonObject());
        JsonObject unknown = new JsonObject();
        unknown.addProperty("code", "new_kind"); unknown.addProperty("severity", "critical");
        unknown.addProperty("section", "reputation"); unknown.addProperty("text", "Something new");
        player.getAsJsonArray("flags").add(unknown);
        player.getAsJsonArray("flags").get(0).getAsJsonObject().addProperty("text", "&4&lBanned§k\nelsewhere");
        PlayerReport report = PlayerReport.parse(body, Collections.singletonList(FLAGGED), 0).players.get(0);
        assertEquals(2, report.flags.size(), "a severity this plugin does not know is skipped, not guessed");
        assertEquals("+4+lBannedkelsewhere", report.flags.get(0).text);
    }

    // ---- decision, join, warning ---------------------------------------------------------------------------------

    @Test void verifiedAdmissionIsLookedUpBeforeTheJoinAndWarnsStaffOnce() throws Exception {
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertEquals(Collections.singletonList(FLAGGED), source.calls.poll(5, TimeUnit.SECONDS), "the lookup starts at the decision, not at the join");
        PlayerIntelligence.joined(FLAGGED, "Example_Player");
        awaitNotified(1);
        assertEquals(1, notified.size());
        String text = notified.get(0);
        assertTrue(text.contains("Example_Player") && text.contains("Banned for cheating on 1 other network"), text);
        assertFalse(text.contains("home address"), "notices are not announced at the default severity");
        assertTrue(text.contains("/cg player Example_Player"));
        assertEquals(Optional.of(FLAGGED), PlayerIntelligence.recent("example_player"));
        // The same player again within ten minutes: answered from the cache, not announced again.
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        PlayerIntelligence.joined(FLAGGED, "Example_Player");
        Thread.sleep(200);
        assertEquals(1, notified.size());
        assertNull(source.calls.poll());
        assertTrue(PlayerIntelligence.describe().contains("warnings=1"), PlayerIntelligence.describe());
    }

    @Test void theStaffLineFitsTheChatShowsWhatFitsAndHasTheRestInTheHover() {
        UUID uuid = UUID.fromString("4f3c2b1a-0000-4000-8000-000000000001");
        List<PlayerFlag> flags = Arrays.asList(
                new PlayerFlag("ban_in_force", PlayerFlag.Severity.WARNING, "punishments", "Banned for cheating on 1 other network, ban still in force"),
                new PlayerFlag("alts", PlayerFlag.Severity.NOTICE, "alts", "3 other accounts joined from the same home address in the last 30 days"),
                new PlayerFlag("short", PlayerFlag.Severity.NOTICE, "x", "New account"));
        for (String language : Arrays.asList("en", "de", "es")) {
            com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages = com.github.gerolndnr.connectionguard.core.messages.MessageCatalog.defaults(language);
            com.github.gerolndnr.connectionguard.core.notice.ChatLine line = PlayerIntelligence.line(messages, "xXDarkKnight09Xx", uuid, flags);
            assertTrue(line.width() <= com.github.gerolndnr.connectionguard.core.messages.ChatWidth.CHAT, language + ": " + line.width() + " " + line.plain());
            assertTrue(line.plain().contains("(+2)"), line.plain());
            assertEquals("⛨ ", line.parts.get(0).text);
            for (PlayerFlag flag : flags) assertTrue(line.parts.get(1).hover.contains(flag.text), line.parts.get(1).hover);
            assertEquals("cg player xXDarkKnight09Xx", line.parts.get(1).command);
            assertEquals("cg player xXDarkKnight09Xx", line.parts.get(2).command);
            assertEquals(com.github.gerolndnr.connectionguard.core.notice.ChatLine.Kind.BUTTON, line.parts.get(2).kind);
            com.github.gerolndnr.connectionguard.core.notice.ChatLine one = PlayerIntelligence.line(messages, "Steve", uuid, Collections.singletonList(flags.get(2)));
            assertFalse(one.plain().contains("…") || one.plain().contains("(+"), one.plain());
        }
    }

    @Test void noticeSeverityAlsoAnnouncesNotices() throws Exception {
        PlayerIntelligence.configure(settings("behavior.player-intelligence.notify-severity", "notice"), source);
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.PLATFORM_ONLINE, Outcome.ALLOW));
        PlayerIntelligence.joined(FLAGGED, "Example_Player");
        awaitNotified(1);
        assertTrue(notified.get(0).contains("home address"), notified.get(0));
    }

    @Test void unverifiedDeniedAndOfflineLoginsSendNothing() throws Exception {
        for (IdentityTrust trust : Arrays.asList(IdentityTrust.UNTRUSTED, IdentityTrust.FORWARDED, IdentityTrust.FLOODGATE)) {
            PlayerIntelligence.decided(decision(FLAGGED, trust, Outcome.ALLOW));
        }
        PlayerIntelligence.decided(decision(CLEAN, IdentityTrust.AUTHENTICATED, Outcome.DENY));
        PlayerIntelligence.decided(decision(OFFLINE, IdentityTrust.VERIFIED_FORWARDING, Outcome.ALLOW));
        PlayerIntelligence.joined(FLAGGED, "Example_Player");
        PlayerIntelligence.joined(OFFLINE, "Offline_Player");
        PlayerIntelligence.joined(UUID.fromString("4f3c2b1a-0000-4000-8000-000000000009"), "No_Decision");
        assertNull(source.calls.poll(400, TimeUnit.MILLISECONDS));
        assertTrue(notified.isEmpty());
        assertTrue(PlayerIntelligence.describe().contains("unverified=3"), PlayerIntelligence.describe());
    }

    @Test void anUnlinkedServerSendsNoUuid() throws Exception {
        source.ready = false;
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        PlayerIntelligence.joined(FLAGGED, "Example_Player");
        assertNull(source.calls.poll(400, TimeUnit.MILLISECONDS));
        assertFalse(PlayerIntelligence.ready());
        assertTrue(PlayerIntelligence.describe().contains("waiting for the cloud link"), PlayerIntelligence.describe());
        assertEquals(PlayerIntelUnavailable.Kind.NOT_LINKED, PlayerIntelUnavailable.kind(assertThrows(ExecutionException.class,
                () -> PlayerIntelligence.lookupFull(FLAGGED).get(5, TimeUnit.SECONDS))));
        assertNull(source.calls.poll());
    }

    @Test void unlinkingDropsCachedReports() throws Exception {
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertNotNull(source.calls.poll(5, TimeUnit.SECONDS));
        for (int i = 0; i < 100 && PlayerIntelligence.runtimeForTest().cache.isEmpty(); i++) Thread.sleep(10);
        assertFalse(PlayerIntelligence.runtimeForTest().cache.isEmpty());
        source.ready = false;
        PlayerIntelligence.decided(decision(CLEAN, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertTrue(PlayerIntelligence.runtimeForTest().cache.isEmpty());
    }

    @Test void admissionsOfAJoinWaveShareOneLookup() throws Exception {
        PlayerIntelligence.batchDelayMillis = 300;
        UUID third = UUID.fromString("4f3c2b1a-0000-4000-8000-000000000004");
        for (UUID uuid : Arrays.asList(FLAGGED, CLEAN, third)) PlayerIntelligence.decided(decision(uuid, IdentityTrust.VERIFIED_FORWARDING, Outcome.ALLOW));
        assertEquals(Arrays.asList(FLAGGED, CLEAN, third), source.calls.poll(5, TimeUnit.SECONDS));
        assertNull(source.calls.poll(400, TimeUnit.MILLISECONDS));
        assertEquals(Boolean.FALSE, source.full.get(0));
    }

    @Test void pendingSectionsAreAskedAgainAndOnlyNewFlagsAreAnnounced() throws Exception {
        JsonObject first = json("intel-lookup-response.json");
        first.addProperty("retry_in", 1);
        JsonObject later = json("intel-lookup-response.json");
        later.add("retry_in", null);
        JsonObject player = later.getAsJsonArray("players").get(0).getAsJsonObject();
        player.getAsJsonObject("sections").getAsJsonObject("gameplay").addProperty("status", "ok");
        JsonObject anomaly = new JsonObject();
        anomaly.addProperty("code", "stat_anomaly"); anomaly.addProperty("severity", "warning");
        anomaly.addProperty("section", "gameplay"); anomaly.addProperty("text", "BedWars FKDR far outside the documented range");
        player.getAsJsonArray("flags").add(anomaly);
        source.answers.add(first); source.answers.add(later);
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        PlayerIntelligence.joined(FLAGGED, "Example_Player");
        awaitNotified(2);
        assertEquals(2, notified.size(), notified.toString());
        assertTrue(notified.get(0).contains("Banned for cheating"));
        assertTrue(notified.get(1).contains("BedWars FKDR") && !notified.get(1).contains("Banned for cheating"), notified.get(1));
        assertEquals(2, source.calls.size());
        Thread.sleep(1300);
        assertEquals(2, source.calls.size(), "nothing pending any more: no third lookup");
    }

    @Test void aMissingAgreementPausesJoinLookupsButStaffCanAskOnPurpose() throws Exception {
        source.answers.add(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.AGREEMENT_REQUIRED, 600_000));
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertNotNull(source.calls.poll(5, TimeUnit.SECONDS));
        Thread.sleep(100);
        PlayerIntelligence.decided(decision(CLEAN, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertNull(source.calls.poll(400, TimeUnit.MILLISECONDS), "paused: no request while the agreement is missing");
        assertTrue(PlayerIntelligence.describe().contains("paused=agreement-required"), PlayerIntelligence.describe());
        PlayerReport report = PlayerIntelligence.lookupFull(FLAGGED).get(5, TimeUnit.SECONDS);
        assertEquals(FLAGGED, report.uuid);
        assertEquals(Boolean.TRUE, source.full.get(1));
        assertFalse(PlayerIntelligence.describe().contains("paused="), "a successful answer ends the pause");
    }

    @Test void aRateLimitAlsoHoldsStaffLookups() throws Exception {
        source.answers.add(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.RATE_LIMITED, 30_000));
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertNotNull(source.calls.poll(5, TimeUnit.SECONDS));
        Thread.sleep(100);
        assertEquals(PlayerIntelUnavailable.Kind.RATE_LIMITED, PlayerIntelUnavailable.kind(assertThrows(ExecutionException.class,
                () -> PlayerIntelligence.lookupFull(FLAGGED).get(5, TimeUnit.SECONDS))));
        assertNull(source.calls.poll());
    }

    @Test void reloadWithEqualSettingsKeepsTheCacheAndOffStopsEverything() throws Exception {
        PlayerIntelligence.decided(decision(FLAGGED, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertNotNull(source.calls.poll(5, TimeUnit.SECONDS));
        Thread.sleep(100);
        PlayerIntelligence.Runtime before = PlayerIntelligence.runtimeForTest();
        PlayerIntelligence.configure(settings("behavior.player-intelligence.notify-staff", false));
        assertSame(before, PlayerIntelligence.runtimeForTest());
        assertFalse(PlayerIntelligence.settings().notifyStaff);
        PlayerIntelligence.configure(settings("behavior.player-intelligence.enabled", false));
        assertFalse(PlayerIntelligence.enabled());
        assertTrue(PlayerIntelligence.describe().contains("off"));
        PlayerIntelligence.decided(decision(CLEAN, IdentityTrust.AUTHENTICATED, Outcome.ALLOW));
        assertNull(source.calls.poll(300, TimeUnit.MILLISECONDS));
    }

    // ---- /cg player ------------------------------------------------------------------------------------------------

    @Test void commandShowsTheFullReportReadOnly() throws Exception {
        List<String> denied = new CopyOnWriteArrayList<>();
        assertTrue(PlayerCommands.handle(new String[]{"player", FLAGGED.toString()}, p -> false, denied::add));
        assertEquals(1, denied.size());
        assertNull(source.calls.poll());

        List<String> lines = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        assertTrue(PlayerCommands.handle(new String[]{"player", FLAGGED.toString().replace("-", "")}, PlayerCommands.PERMISSION::equals,
                line -> { lines.add(line); if (line.contains("not proof")) done.countDown(); }));
        assertTrue(done.await(5, TimeUnit.SECONDS), lines.toString());
        String all = String.join("\n", lines);
        assertEquals(Boolean.TRUE, source.full.get(0));
        assertTrue(lines.get(0).contains(FLAGGED.toString()), all);
        assertTrue(all.contains("- [warning] Banned for cheating"), all);
        assertTrue(all.contains("Punishments: 1 bans and 0 mutes in force"), all);
        assertTrue(all.contains("ban for cheating (a linked network)"), all);
        assertTrue(all.contains("mute for chat (Example Network)"), all);
        assertTrue(all.contains("Names: Example_Player, OldExampleName"), all);
        assertTrue(all.contains("Gameplay: still being fetched"), all);
        assertTrue(all.contains("home address"), all);
        assertTrue(all.contains("Sources: "), all);

        List<String> other = new ArrayList<>();
        PlayerCommands.handle(new String[]{"player", OFFLINE.toString()}, p -> true, other::add);
        PlayerCommands.handle(new String[]{"player", "Nobody_Here"}, p -> true, other::add);
        PlayerCommands.handle(new String[]{"player"}, p -> true, other::add);
        PlayerCommands.handle(new String[]{"player", "status"}, p -> true, other::add);
        assertTrue(other.get(0).contains("premium"), other.toString());
        assertTrue(other.get(1).contains("Unknown player"), other.toString());
        assertTrue(other.get(2).startsWith("Usage"), other.toString());
        assertTrue(other.get(3).startsWith("Player Intelligence: Intel Cloud"), other.toString());
        assertFalse(PlayerCommands.handle(new String[]{"explain", "192.0.2.1"}, p -> true, other::add));
    }

    @Test void commandExplainsWhyThereIsNoReport() throws Exception {
        source.answers.add(new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.AGREEMENT_REQUIRED, 0));
        List<String> lines = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        PlayerCommands.handle(new String[]{"player", FLAGGED.toString()}, p -> true, line -> { lines.add(line); done.countDown(); });
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertTrue(lines.get(0).contains("accepts the current terms"), lines.toString());
        source.ready = false;
        lines.clear();
        PlayerCommands.handle(new String[]{"player", FLAGGED.toString()}, p -> true, lines::add);
        assertTrue(lines.get(0).contains("/cg cloud link"), lines.toString());
    }
}
