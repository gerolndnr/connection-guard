package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.api.v1.PunishmentFeed;
import com.github.gerolndnr.connectionguard.api.v1.PunishmentRecord;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Punishments from ban plugins into {@link PlayerIntelUploads}: built-in connectors (LiteBans, AdvancedBan, BanManager)
 * and addons through {@link com.github.gerolndnr.connectionguard.api.v1.ConnectionGuardApi#registerPunishmentFeed}.
 * The reason is classified here and dropped; refs are prefixed with the source so plugins never collide.
 */
public final class PunishmentFeeds {
    private static final Pattern SOURCE = Pattern.compile("[a-z][a-z0-9-]{0,31}");
    private PunishmentFeeds() { }

    public static PunishmentFeed register(String source) {
        String id = source == null ? "" : source.trim().toLowerCase(Locale.ROOT);
        if (!SOURCE.matcher(id).matches()) throw new IllegalArgumentException("Punishment feed source must be a short lowercase id.");
        return new Feed(id);
    }

    /** Whether a punishment would be collected now; connectors skip reading the event otherwise. */
    public static boolean collecting() { return PlayerIntelUploads.collecting("punishment"); }

    /** expiresAt 0 for permanent. Returns whether it was queued. */
    public static boolean issued(String source, String ref, UUID player, PunishmentRecord.Type type, String reason, long issuedAt, long expiresAt, boolean ipBan) {
        if (!collecting() || ref == null || type == null) return false;
        return PlayerIntelUploads.punished(source, source + ":" + ref, player, type.name().toLowerCase(Locale.ROOT),
                PunishmentReasons.classify(reason), issuedAt, expiresAt, ipBan);
    }

    public static boolean revoked(String source, String ref, long revokedAt) {
        return ref != null && PlayerIntelUploads.revoked(source, source + ":" + ref, revokedAt);
    }

    /** A UUID as ban plugins store it: with or without dashes. Null for names, addresses and anything else. */
    public static UUID uuid(Object raw) {
        if (raw instanceof UUID) return (UUID) raw;
        if (raw == null) return null;
        String s = raw.toString().trim();
        if (s.matches("[0-9a-fA-F]{32}")) s = s.substring(0, 8) + "-" + s.substring(8, 12) + "-" + s.substring(12, 16) + "-" + s.substring(16, 20) + "-" + s.substring(20);
        if (!s.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException invalid) { return null; }
    }

    private static final class Feed implements PunishmentFeed {
        private final String source;
        private volatile boolean open = true;
        Feed(String source) { this.source = source; PlayerIntelUploads.connected(source); }

        @Override public void issued(PunishmentRecord r) {
            if (!open || r == null) return;
            PunishmentFeeds.issued(source, r.getRef(), r.getPlayer(), r.getType(), r.getReason(), r.getIssuedAt(), r.getExpiresAt(), r.isIpBan());
        }
        @Override public void revoked(String ref, long revokedAtMillis) {
            if (open) PunishmentFeeds.revoked(source, ref, revokedAtMillis);
        }
        @Override public void close() { if (open) { open = false; PlayerIntelUploads.disconnected(source); } }
    }
}
