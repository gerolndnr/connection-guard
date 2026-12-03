package com.github.gerolndnr.connectionguard.core.update;

import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import java.util.Locale;
import java.util.function.Function;

/**
 * updates.* in config.yml. Missing keys (every installation before 0.6.3) mean: tell me about updates, stable only,
 * and prepare nothing on its own unless the operator chose so with /cg update auto.
 */
final class UpdateSettings {
    final boolean notify;
    final ReleaseIndex.Channel channel;
    /** Null when config.yml does not set it; then /cg update auto decides (default off). */
    final UpdateState.Auto auto;

    UpdateSettings(boolean notify, ReleaseIndex.Channel channel, UpdateState.Auto auto) { this.notify = notify; this.channel = channel; this.auto = auto; }

    static UpdateSettings read(Function<String, Object> value) {
        boolean notify = GuardSettings.bool(value, "updates.notify", true);
        ReleaseIndex.Channel channel;
        try { channel = ReleaseIndex.Channel.valueOf(GuardSettings.string(value, "updates.channel", "stable").trim().toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("updates.channel must be stable or beta."); }
        UpdateState.Auto auto = null;
        Object raw = value.apply("updates.auto");
        // YAML reads a bare off as false.
        if (Boolean.FALSE.equals(raw)) auto = UpdateState.Auto.OFF;
        else if (raw != null) {
            try { auto = UpdateState.Auto.valueOf(String.valueOf(raw).trim().toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("updates.auto must be off, security or all."); }
        }
        return new UpdateSettings(notify, channel, auto);
    }
}
