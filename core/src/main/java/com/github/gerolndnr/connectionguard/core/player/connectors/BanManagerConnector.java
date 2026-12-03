package com.github.gerolndnr.connectionguard.core.player.connectors;

import com.github.gerolndnr.connectionguard.api.v1.PunishmentRecord;
import com.github.gerolndnr.connectionguard.core.player.PunishmentFeeds;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * BanManager's player events (Spigot, BungeeCord, Velocity), read through the public getters of its data objects
 * (PlayerBanData, PlayerMuteData, PlayerWarnData, PlayerKickData). The platform registers the events; nothing of
 * BanManager is compiled in or bundled. BanManager stores times in seconds and 0 for permanent.
 */
public final class BanManagerConnector {
    public static final String SOURCE = "banmanager";
    private BanManagerConnector() { }

    /** The event classes and the getter of their data, by the type contributed; unban and unmute are revocations. */
    public static final String[][] ISSUED = {
            {"PlayerBannedEvent", "getBan", "BAN"}, {"PlayerMutedEvent", "getMute", "MUTE"},
            {"PlayerWarnedEvent", "getWarning", "WARN"}, {"PlayerKickedEvent", "getKick", "KICK"}};
    public static final String[][] REVOKED = {{"PlayerUnbanEvent", "getBan", "BAN"}, {"PlayerUnmuteEvent", "getMute", "MUTE"}};

    static String table(PunishmentRecord.Type type) {
        switch (type) {
            case BAN: return "bans";
            case MUTE: return "mutes";
            case WARN: return "warnings";
            default: return "kicks";
        }
    }

    private static String ref(Object data, PunishmentRecord.Type type, UUID uuid) {
        long id = Reflect.number(data, "getId", 0);
        return id > 0 ? table(type) + ":" + id : table(type) + ":" + uuid.toString().replace("-", "") + ":" + Reflect.number(data, "getCreated", 0);
    }

    public static boolean issued(Object event, String getter, String type) {
        if (event == null || !PunishmentFeeds.collecting()) return false;
        Object data = Reflect.call(event, getter);
        PunishmentRecord.Type kind = PunishmentRecord.Type.valueOf(type);
        UUID uuid = PunishmentFeeds.uuid(Reflect.call(Reflect.call(data, "getPlayer"), "getUUID"));
        if (data == null || uuid == null) return false;
        long created = Reflect.number(data, "getCreated", 0), expires = kind == PunishmentRecord.Type.KICK ? 0 : Reflect.number(data, "getExpires", 0);
        return PunishmentFeeds.issued(SOURCE, ref(data, kind, uuid), uuid, kind, Reflect.text(data, "getReason"),
                TimeUnit.SECONDS.toMillis(created), expires > 0 ? TimeUnit.SECONDS.toMillis(expires) : 0, false);
    }

    /** Unban and unmute come before BanManager applies them; the platform passes only events nobody cancelled. */
    public static boolean revoked(Object event, String getter, String type, long now) {
        if (event == null) return false;
        Object data = Reflect.call(event, getter);
        PunishmentRecord.Type kind = PunishmentRecord.Type.valueOf(type);
        UUID uuid = PunishmentFeeds.uuid(Reflect.call(Reflect.call(data, "getPlayer"), "getUUID"));
        long expires = Reflect.number(data, "getExpires", 0);
        if (data == null || uuid == null || expires > 0 && TimeUnit.SECONDS.toMillis(expires) <= now) return false;
        return PunishmentFeeds.revoked(SOURCE, ref(data, kind, uuid), now);
    }
}
