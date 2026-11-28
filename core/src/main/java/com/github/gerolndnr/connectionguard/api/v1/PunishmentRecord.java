package com.github.gerolndnr.connectionguard.api.v1;

import java.util.Objects;
import java.util.UUID;

/** One punishment for {@link PunishmentFeed#issued}. Built with {@link #builder}; immutable. */
public final class PunishmentRecord {
    public enum Type { BAN, MUTE, WARN, KICK }

    private final String ref, reason;
    private final UUID player;
    private final Type type;
    private final long issuedAt, expiresAt;
    private final boolean ipBan;

    private PunishmentRecord(Builder b) {
        ref = b.ref; player = b.player; type = b.type; reason = b.reason; issuedAt = b.issuedAt; expiresAt = b.expiresAt; ipBan = b.ipBan;
    }

    /**
     * @param ref the plugin's own stable id for this punishment, 1-96 of {@code A-Z a-z 0-9 : _ . -}, e.g. {@code bans:1042}
     * @param player the punished Java account; offline-mode and Bedrock UUIDs are not contributed
     */
    public static Builder builder(String ref, UUID player, Type type) { return new Builder(ref, player, type); }

    public String getRef() { return ref; }
    public UUID getPlayer() { return player; }
    public Type getType() { return type; }
    /** The reason as typed, or null; read on this server only. */
    public String getReason() { return reason; }
    public long getIssuedAt() { return issuedAt; }
    /** Epoch millis the punishment runs out, or 0 for permanent. */
    public long getExpiresAt() { return expiresAt; }
    public boolean isIpBan() { return ipBan; }

    public static final class Builder {
        private final String ref;
        private final UUID player;
        private final Type type;
        private String reason;
        private long issuedAt = System.currentTimeMillis(), expiresAt;
        private boolean ipBan;
        private Builder(String ref, UUID player, Type type) {
            this.ref = Objects.requireNonNull(ref, "ref"); this.player = Objects.requireNonNull(player, "player"); this.type = Objects.requireNonNull(type, "type");
        }
        public Builder reason(String reason) { this.reason = reason; return this; }
        public Builder issuedAt(long epochMillis) { this.issuedAt = epochMillis; return this; }
        /** 0 (the default) for permanent. */
        public Builder expiresAt(long epochMillis) { this.expiresAt = epochMillis; return this; }
        public Builder ipBan(boolean ipBan) { this.ipBan = ipBan; return this; }
        public PunishmentRecord build() { return new PunishmentRecord(this); }
    }
}
