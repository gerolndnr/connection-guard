package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.core.player.connectors.AdvancedBanConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.BanManagerConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.LiteBansConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.ProfileTextures;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The ban plugin connectors against stand-ins with the getters of the real plugins (LiteBans API 0.6, AdvancedBan 2.3,
 * BanManager 7, as read from their sources); no plugin is installed or started.
 */
@Timeout(20)
class BanPluginConnectorsTest {
    private static final UUID PLAYER = UUID.fromString("4b1c7d6e-2f3a-4c5b-9d8e-7f6a5b4c3d2e");
    private static final long NOW = System.currentTimeMillis();
    @TempDir Path dir;
    private PlayerIntelUploadsTest.FakeSink sink;
    private long flushBefore, followUpBefore;

    @BeforeEach void start() {
        flushBefore = PlayerIntelUploads.flushMillis; followUpBefore = PlayerIntelUploads.followUpMillis;
        PlayerIntelUploads.flushMillis = TimeUnit.HOURS.toMillis(1);
        PlayerIntelUploads.followUpMillis = TimeUnit.HOURS.toMillis(1);
        sink = new PlayerIntelUploadsTest.FakeSink();
        PlayerIntelUploads.start(sink, true, dir, Logger.getLogger("test"));
        PlayerIntelUploads.runtimeForTest().tick(); // probe: everything is taken
    }

    @AfterEach void stop() {
        PlayerIntelUploads.stop();
        PlayerIntelUploads.flushMillis = flushBefore; PlayerIntelUploads.followUpMillis = followUpBefore;
    }

    private JsonArray sent() {
        PlayerIntelUploads.runtimeForTest().tick();
        return sink.last().getAsJsonArray("items");
    }

    // ---- LiteBans: litebans.api.Entry -----------------------------------------------------------

    public static final class Entry {
        private final long id; private final String type, uuid, reason; private final long start, end; private final boolean ipban, permanent;
        Entry(long id, String type, String uuid, String reason, long start, long end, boolean ipban, boolean permanent) {
            this.id = id; this.type = type; this.uuid = uuid; this.reason = reason; this.start = start; this.end = end; this.ipban = ipban; this.permanent = permanent;
        }
        public long getId() { return id; }
        public String getType() { return type; }
        public String getUuid() { return uuid; }
        public String getIp() { return "198.51.100.23"; }
        public String getReason() { return reason; }
        public String getExecutorName() { return "Moderator"; }
        public long getDateStart() { return start; }
        public long getDateEnd() { return end; }
        public boolean isIpban() { return ipban; }
        public boolean isPermanent() { return permanent; }
    }

    @Test void liteBansEntriesBecomePunishmentsOfTheirTable() {
        assertTrue(LiteBansConnector.added(new Entry(1042, "ban", PLAYER.toString(), "&4Hacking", NOW - 1000, -1, false, true)));
        assertTrue(LiteBansConnector.added(new Entry(77, "mute", PLAYER.toString(), "Beleidigung", NOW - 1000, NOW + 3_600_000, true, false)));
        assertTrue(LiteBansConnector.added(new Entry(5, "warn", PLAYER.toString(), "Spam", NOW - 1000, -1, false, true)));
        assertTrue(LiteBansConnector.added(new Entry(9, "kick", PLAYER.toString(), null, NOW - 1000, 0, false, false)));
        assertFalse(LiteBansConnector.added(new Entry(10, "ban", null, "x", NOW, -1, true, true)), "an IP-only ban names no account");
        assertFalse(LiteBansConnector.added(new Entry(11, "note", PLAYER.toString(), "x", NOW, -1, false, true)));
        assertTrue(LiteBansConnector.removed(new Entry(77, "mute", PLAYER.toString(), "Beleidigung", NOW - 1000, NOW + 3_600_000, true, false), NOW));
        assertFalse(LiteBansConnector.removed(new Entry(78, "mute", PLAYER.toString(), "x", NOW - 5000, NOW - 1000, false, false), NOW), "ran out, not lifted");
        JsonArray items = sent();
        assertEquals(5, items.size());
        JsonObject ban = items.get(0).getAsJsonObject();
        assertEquals("litebans:bans:1042", ban.get("ref").getAsString());
        assertEquals("litebans", ban.get("source").getAsString());
        assertEquals("cheating", ban.get("category").getAsString());
        assertTrue(ban.get("expires_at").isJsonNull());
        JsonObject mute = items.get(1).getAsJsonObject();
        assertEquals("litebans:mutes:77", mute.get("ref").getAsString());
        assertEquals("mute", mute.get("type").getAsString());
        assertEquals("chat", mute.get("category").getAsString());
        assertEquals(NOW + 3_600_000, mute.get("expires_at").getAsLong());
        assertTrue(mute.get("ip_ban").getAsBoolean());
        assertEquals("litebans:warnings:5", items.get(2).getAsJsonObject().get("ref").getAsString());
        JsonObject kick = items.get(3).getAsJsonObject();
        assertEquals("kick", kick.get("type").getAsString());
        assertEquals("unknown", kick.get("category").getAsString());
        assertEquals("punishment_revoked", items.get(4).getAsJsonObject().get("kind").getAsString());
        assertEquals("litebans:mutes:77", items.get(4).getAsJsonObject().get("ref").getAsString());
        String all = items.toString();
        assertFalse(all.contains("Moderator") || all.contains("198.51.100.23") || all.contains("Hacking"), "no staff name, address or reason text");
    }

    @Test void liteBansIsNotStartedWhileItsApiIsMissing() {
        assertFalse(LiteBansConnector.start(new ClassLoader(null) { }), "LiteBans not installed");
        assertFalse(LiteBansConnector.start(getClass().getClassLoader()), "LiteBans installed but its API not ready yet");
        assertTrue(PlayerIntelUploads.describe().contains("ban plugins: none"), PlayerIntelUploads.describe());
    }

    // ---- AdvancedBan: me.leoko.advancedban.utils.Punishment -------------------------------------

    public enum PunishmentType { BAN, TEMP_BAN, IP_BAN, TEMP_IP_BAN, MUTE, TEMP_MUTE, WARNING, TEMP_WARNING, KICK, NOTE }

    public static final class Punishment {
        private final int id; private final String uuid, reason; private final PunishmentType type; private final long start, end;
        Punishment(int id, String uuid, String reason, PunishmentType type, long start, long end) {
            this.id = id; this.uuid = uuid; this.reason = reason; this.type = type; this.start = start; this.end = end;
        }
        public int getId() { return id; }
        public String getUuid() { return uuid; }
        public String getName() { return "Example_Player"; }
        public String getOperator() { return "Moderator"; }
        public String getReason() { return reason; }
        public PunishmentType getType() { return type; }
        public long getStart() { return start; }
        public long getEnd() { return end; }
    }

    @Test void advancedBanPunishmentsAndRevocations() {
        String plain = PLAYER.toString().replace("-", "");
        assertTrue(AdvancedBanConnector.punished(new Punishment(12, plain, "X-Ray", PunishmentType.TEMP_BAN, NOW - 1000, NOW + 86_400_000)));
        assertTrue(AdvancedBanConnector.punished(new Punishment(13, plain, "@spam", PunishmentType.MUTE, NOW - 1000, -1)));
        assertTrue(AdvancedBanConnector.punished(new Punishment(-1, plain, "afk", PunishmentType.KICK, NOW - 1000, -1)));
        assertFalse(AdvancedBanConnector.punished(new Punishment(14, "198.51.100.23", "x", PunishmentType.IP_BAN, NOW, -1)), "an IP ban names no account");
        assertFalse(AdvancedBanConnector.punished(new Punishment(15, plain, "note", PunishmentType.NOTE, NOW, -1)), "a note is no punishment");
        assertTrue(AdvancedBanConnector.revoked(new Punishment(12, plain, "X-Ray", PunishmentType.TEMP_BAN, NOW - 1000, NOW + 86_400_000), NOW));
        assertFalse(AdvancedBanConnector.revoked(new Punishment(16, plain, "x", PunishmentType.TEMP_MUTE, NOW - 5000, NOW - 10), NOW), "ran out, not lifted");
        JsonArray items = sent();
        assertEquals(4, items.size());
        JsonObject ban = items.get(0).getAsJsonObject();
        assertEquals("advancedban:punishments:12", ban.get("ref").getAsString());
        assertEquals("ban", ban.get("type").getAsString());
        assertEquals("cheating", ban.get("category").getAsString());
        assertEquals(PLAYER.toString(), ban.get("uuid").getAsString());
        assertEquals("chat", items.get(1).getAsJsonObject().get("category").getAsString(), "a layout name is classified like a reason");
        assertTrue(items.get(2).getAsJsonObject().get("ref").getAsString().startsWith("advancedban:kick:" + plain + ":"));
        assertEquals("advancedban:punishments:12", items.get(3).getAsJsonObject().get("ref").getAsString());
    }

    // ---- BanManager: events with PlayerBanData and friends --------------------------------------

    public static final class PlayerData { public UUID getUUID() { return PLAYER; } public String getName() { return "Example_Player"; } }

    public static final class Data {
        private final int id; private final String reason; private final long created, expires;
        Data(int id, String reason, long created, long expires) { this.id = id; this.reason = reason; this.created = created; this.expires = expires; }
        public int getId() { return id; }
        public PlayerData getPlayer() { return new PlayerData(); }
        public PlayerData getActor() { return new PlayerData(); }
        public String getReason() { return reason; }
        public long getCreated() { return created; }
        public long getExpires() { return expires; }
    }

    public static final class BanEvent { private final Data data; BanEvent(Data data) { this.data = data; } public Data getBan() { return data; } }
    public static final class WarnEvent { private final Data data; WarnEvent(Data data) { this.data = data; } public Data getWarning() { return data; } }

    @Test void banManagerEventsInSeconds() {
        long created = NOW / 1000 - 60;
        assertTrue(BanManagerConnector.issued(new BanEvent(new Data(3, "Griefing", created, created + 3600)), "getBan", "BAN"));
        assertTrue(BanManagerConnector.issued(new WarnEvent(new Data(4, "Advertising", created, 0)), "getWarning", "WARN"));
        assertTrue(BanManagerConnector.revoked(new BanEvent(new Data(3, "Griefing", created, created + 3600)), "getBan", "BAN", NOW));
        assertFalse(BanManagerConnector.revoked(new BanEvent(new Data(5, "x", created - 7200, created - 3600)), "getBan", "BAN", NOW), "ran out, not lifted");
        assertFalse(BanManagerConnector.issued(new BanEvent(null), "getBan", "BAN"));
        JsonArray items = sent();
        assertEquals(3, items.size());
        JsonObject ban = items.get(0).getAsJsonObject();
        assertEquals("banmanager:bans:3", ban.get("ref").getAsString());
        assertEquals("griefing", ban.get("category").getAsString());
        assertEquals(created * 1000, ban.get("issued_at").getAsLong());
        assertEquals((created + 3600) * 1000, ban.get("expires_at").getAsLong());
        JsonObject warn = items.get(1).getAsJsonObject();
        assertEquals("banmanager:warnings:4", warn.get("ref").getAsString());
        assertTrue(warn.get("expires_at").isJsonNull());
        assertEquals("banmanager:bans:3", items.get(2).getAsJsonObject().get("ref").getAsString());
        for (String[] e : BanManagerConnector.ISSUED) assertTrue(e[0].matches("Player[A-Za-z]+Event") && e[1].startsWith("get"));
    }

    @Test void nothingIsReadWhileContributionsAreOff() {
        PlayerIntelUploads.configure(false);
        assertFalse(LiteBansConnector.added(new Entry(1, "ban", PLAYER.toString(), "x", NOW, -1, false, true)));
        assertFalse(AdvancedBanConnector.punished(new Punishment(1, PLAYER.toString(), "x", PunishmentType.BAN, NOW, -1)));
        assertFalse(BanManagerConnector.issued(new BanEvent(new Data(1, "x", NOW / 1000, 0)), "getBan", "BAN"));
    }

    // ---- textures as the platforms keep them -----------------------------------------------------

    public static final class PaperProperty {
        private final String name, value, signature;
        PaperProperty(String name, String value, String signature) { this.name = name; this.value = value; this.signature = signature; }
        public String getName() { return name; } public String getValue() { return value; } public String getSignature() { return signature; }
    }
    public static final class RecordProperty {
        public String name() { return "textures"; } public String value() { return "dGV4dHVyZXM="; } public String signature() { return "c2ln"; }
    }
    public static final class PropertyMap {
        public Collection<Object> get(Object key) { return "textures".equals(key) ? Collections.singletonList(new RecordProperty()) : Collections.emptyList(); }
    }

    @Test void texturesFromPaperAuthlibAndBungee() {
        Set<Object> paper = new LinkedHashSet<>(Arrays.asList(new PaperProperty("other", "AAAA", "BBBB"), new PaperProperty("textures", "dGV4dHVyZXM=", "c2ln")));
        assertNotNull(ProfileTextures.of(paper));
        assertNotNull(ProfileTextures.of(new PropertyMap()), "authlib's PropertyMap with record accessors");
        assertNotNull(ProfileTextures.of(new Object[]{new PaperProperty("textures", "dGV4dHVyZXM=", "c2ln")}), "BungeeCord's Property array");
        assertNull(ProfileTextures.of(Collections.singletonList(new PaperProperty("textures", "dGV4dHVyZXM=", null))), "unsigned textures prove nothing");
        assertNull(ProfileTextures.of(null));
        assertNull(ProfileTextures.of("no properties"));
    }
}
