package com.github.gerolndnr.connectionguard.core.player;

import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import java.util.Locale;
import java.util.function.Function;

/**
 * Player Intelligence (Intel Cloud). On by default, but it only works once this server is linked to Connection Guard
 * Cloud and the network accepted the terms that cover it: an unlinked server never sends a UUID. It only informs staff;
 * it never denies, kicks or delays a login, and nothing in a report feeds rules.
 */
public final class PlayerIntelSettings {
    public final boolean enabled;
    public final boolean notifyStaff;
    /** The lowest flag severity that is announced at join: warning (default) or notice. */
    public final PlayerFlag.Severity notifySeverity;
    public final int cacheMinutes;

    public PlayerIntelSettings(Function<String, Object> value) {
        enabled = GuardSettings.bool(value, "behavior.player-intelligence.enabled", true);
        notifyStaff = GuardSettings.bool(value, "behavior.player-intelligence.notify-staff", true);
        String severity = GuardSettings.string(value, "behavior.player-intelligence.notify-severity", "warning").trim().toLowerCase(Locale.ROOT);
        if (!severity.equals("warning") && !severity.equals("notice"))
            throw new IllegalArgumentException("behavior.player-intelligence.notify-severity must be warning or notice.");
        notifySeverity = PlayerFlag.Severity.parse(severity);
        cacheMinutes = GuardSettings.integer(value, "provider.cache.expiration.player", 30);
        if (cacheMinutes < 1 || cacheMinutes > 1440) throw new IllegalArgumentException("provider.cache.expiration.player must be 1..1440 minutes.");
    }

    /** Equal signatures keep the running queue, cache and counters across a reload; notification choices apply at once. */
    String signature() { return enabled + "\n" + cacheMinutes; }
}
