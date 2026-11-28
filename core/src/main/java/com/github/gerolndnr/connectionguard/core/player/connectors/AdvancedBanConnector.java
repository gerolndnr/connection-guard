package com.github.gerolndnr.connectionguard.core.player.connectors;

import com.github.gerolndnr.connectionguard.api.v1.PunishmentRecord;
import com.github.gerolndnr.connectionguard.core.player.PunishmentFeeds;
import java.util.UUID;

/**
 * AdvancedBan's PunishmentEvent and RevokePunishmentEvent (Spigot and BungeeCord), read through the public getters of
 * its Punishment. The platform registers the events; nothing of AdvancedBan is compiled in or bundled. IP bans carry an
 * address instead of an account and notes are not punishments, so neither is contributed.
 */
public final class AdvancedBanConnector {
    public static final String SOURCE = "advancedban";
    private AdvancedBanConnector() { }

    static PunishmentRecord.Type type(String name) {
        if (name == null || name.equals("NOTE")) return null;
        if (name.endsWith("BAN")) return PunishmentRecord.Type.BAN;
        if (name.endsWith("MUTE")) return PunishmentRecord.Type.MUTE;
        if (name.endsWith("WARNING")) return PunishmentRecord.Type.WARN;
        return name.equals("KICK") ? PunishmentRecord.Type.KICK : null;
    }

    private static String ref(Object punishment, UUID uuid) {
        long id = Reflect.number(punishment, "getId", -1);
        // Kicks are never stored with an id; the account and the start time name them.
        return id >= 0 ? "punishments:" + id : uuid == null ? null : "kick:" + uuid.toString().replace("-", "") + ":" + Reflect.number(punishment, "getStart", 0);
    }

    /** From PunishmentEvent#getPunishment. */
    public static boolean punished(Object punishment) {
        if (punishment == null || !PunishmentFeeds.collecting()) return false;
        String typeName = Reflect.name(Reflect.call(punishment, "getType"));
        PunishmentRecord.Type type = type(typeName);
        UUID uuid = PunishmentFeeds.uuid(Reflect.call(punishment, "getUuid"));
        if (type == null || uuid == null) return false;
        long end = Reflect.number(punishment, "getEnd", -1);
        return PunishmentFeeds.issued(SOURCE, ref(punishment, uuid), uuid, type, Reflect.text(punishment, "getReason"),
                Reflect.number(punishment, "getStart", 0), end <= 0 || type == PunishmentRecord.Type.KICK ? 0 : end, typeName.contains("IP_"));
    }

    /** From RevokePunishmentEvent#getPunishment; AdvancedBan also revokes punishments that ran out, which are skipped. */
    public static boolean revoked(Object punishment, long now) {
        if (punishment == null) return false;
        UUID uuid = PunishmentFeeds.uuid(Reflect.call(punishment, "getUuid"));
        long end = Reflect.number(punishment, "getEnd", -1);
        if (uuid == null || end > 0 && end <= now || Reflect.number(punishment, "getId", -1) < 0) return false;
        return PunishmentFeeds.revoked(SOURCE, ref(punishment, uuid), now);
    }
}
