package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import java.net.URI;
import java.util.Locale;
import java.util.function.Function;

/**
 * Connection Guard Cloud settings. The cloud is on by default and can be turned off by config,
 * by command (persisted marker) or by the environment for hosts and CI.
 */
public final class CloudSettings {
    public static final String DEFAULT_ENDPOINT = "https://api.connectionguard.net";
    public static final String ENV_SWITCH = "CONNECTIONGUARD_CLOUD";
    public static final String PROPERTY_SWITCH = "connectionguard.cloud";
    /** Local development and CI: points a fresh installation at a loopback Cloud before any config.yml exists. */
    public static final String PROPERTY_ENDPOINT = "connectionguard.cloud.endpoint";

    public final boolean enabled;
    public final boolean errorReports;
    /** Network signals for Connection Guard Intel: prefixes and counts, never addresses or players. */
    public final boolean contributeSignals;
    public final boolean automaticSignals;
    /**
     * Connection-probe records (Velocity, 0.7.1): one cleaned record per login, without address, account or name. On by
     * default; takes effect only together with the network signals.
     */
    public final boolean contributeProbeRecords;
    /** Player Intelligence contributions of a linked server (logins of verified accounts, ban plugin punishments). */
    public final boolean contributePlayerIntel;
    /** Why the cloud is off, or null when enabled. */
    public final String disabledBy;
    public final URI endpoint;
    public final String networkToken;

    private CloudSettings(boolean enabled, String disabledBy, URI endpoint, String networkToken, boolean reports, boolean signals, boolean automaticSignals,
                          boolean playerIntel, boolean probeRecords) {
        this.enabled = enabled; this.errorReports = enabled && reports; this.disabledBy = disabledBy; this.endpoint = endpoint; this.networkToken = networkToken;
        this.contributeSignals = enabled && signals; this.automaticSignals = automaticSignals; this.contributePlayerIntel = enabled && playerIntel;
        this.contributeProbeRecords = enabled && signals && probeRecords;
    }

    public static CloudSettings read(Function<String, Object> value, Function<String, String> environment, boolean disabledByCommand) {
        String override = environment.apply(PROPERTY_ENDPOINT);
        URI endpoint = endpoint(override != null && !override.trim().isEmpty() ? override.trim()
                : GuardSettings.string(value, "cloud.endpoint", DEFAULT_ENDPOINT));
        String token = GuardSettings.string(value, "cloud.network-token", "").trim();
        if (!token.isEmpty() && !token.matches("cgn_[A-Za-z0-9_-]{32,64}")) throw new IllegalArgumentException("cloud.network-token is malformed (value redacted).");
        boolean reports = GuardSettings.bool(value, "cloud.error-reports", true);
        Object signalChoice = value.apply("cloud.contribute-signals");
        boolean automaticSignals = signalChoice == null || "auto".equalsIgnoreCase(String.valueOf(signalChoice).trim());
        boolean signals = automaticSignals || GuardSettings.bool(value, "cloud.contribute-signals", false);
        // On by default: what a network contributes is its owner's choice in the dashboard, and existing links take
        // part only once an owner or admin accepted the agreement that covers it. "auto" reads as the default.
        Object intelChoice = value.apply("cloud.contribute-player-intel");
        boolean playerIntel = intelChoice == null || "auto".equalsIgnoreCase(String.valueOf(intelChoice).trim())
                || GuardSettings.bool(value, "cloud.contribute-player-intel", true);
        boolean probeRecords = GuardSettings.bool(value, "cloud.contribute-probe-records", true);
        String env = environment.apply(ENV_SWITCH);
        String property = environment.apply(PROPERTY_SWITCH);
        if (isOff(env)) return new CloudSettings(false, "environment variable " + ENV_SWITCH, endpoint, token, reports, signals, automaticSignals, playerIntel, probeRecords);
        if (isOff(property)) return new CloudSettings(false, "system property " + PROPERTY_SWITCH, endpoint, token, reports, signals, automaticSignals, playerIntel, probeRecords);
        if (!GuardSettings.bool(value, "cloud.enabled", true)) return new CloudSettings(false, "cloud.enabled: false", endpoint, token, reports, signals, automaticSignals, playerIntel, probeRecords);
        if (disabledByCommand) return new CloudSettings(false, "/cg cloud disable", endpoint, token, reports, signals, automaticSignals, playerIntel, probeRecords);
        return new CloudSettings(true, null, endpoint, token, reports, signals, automaticSignals, playerIntel, probeRecords);
    }

    public static CloudSettings read(Function<String, Object> value, boolean disabledByCommand) {
        return read(value, key -> key.equals(ENV_SWITCH) ? System.getenv(key) : System.getProperty(key), disabledByCommand);
    }

    private static boolean isOff(String raw) {
        if (raw == null) return false;
        String v = raw.trim().toLowerCase(Locale.ROOT);
        return v.equals("false") || v.equals("0") || v.equals("off") || v.equals("no") || v.equals("disabled");
    }

    /** HTTPS only; plain HTTP is accepted solely for a loopback self-hosted or development backend. */
    static URI endpoint(String raw) {
        final URI uri;
        try { uri = new URI(raw.trim().replaceAll("/+$", "")); }
        catch (Exception invalid) { throw new IllegalArgumentException("cloud.endpoint must be an https:// URL (value redacted)."); }
        String host = uri.getHost();
        if (host == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException("cloud.endpoint must be an https:// URL without credentials or query (value redacted).");
        boolean loopback = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1");
        if (!"https".equalsIgnoreCase(uri.getScheme()) && !("http".equalsIgnoreCase(uri.getScheme()) && loopback))
            throw new IllegalArgumentException("cloud.endpoint must use https:// (http:// only for localhost).");
        return uri;
    }
}
