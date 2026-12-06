package com.github.gerolndnr.connectionguard.core.config;

import com.github.gerolndnr.connectionguard.core.lookup.LookupSettings;
import com.github.gerolndnr.connectionguard.core.luckperms.CGLuckPermsHelper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** Validated settings. Missing new settings preserve the legacy operator's enforcement choice. */
public final class GuardSettings {
    public enum FailurePolicy { OPEN, CLOSED, OBSERVE }
    public final LookupSettings lookup;
    public final VpnFailoverSettings vpnFailover;
    public final com.github.gerolndnr.connectionguard.core.webhook.WebhookSettings webhooks;
    public final com.github.gerolndnr.connectionguard.core.admission.AdmissionSettings admission;
    public final com.github.gerolndnr.connectionguard.core.extensions.AdmissionHookSettings admissionHooks;
    public final boolean observe;
    public final boolean trustForwardedIdentity;
    public final boolean nativeFloodgateIdentity;
    public final boolean nativePaperForwardingIdentity;
    public final FailurePolicy vpnFailure;
    public final FailurePolicy geoFailure;
    public final boolean kickVpn;
    public final boolean kickGeo;
    public final boolean geoWhitelist;
    public final List<String> countries;
    public final List<String> warnings;
    private GuardSettings(LookupSettings lookup, com.github.gerolndnr.connectionguard.core.admission.AdmissionSettings admission, boolean observe, boolean trust, boolean floodgate, boolean paperForwarding, com.github.gerolndnr.connectionguard.core.extensions.AdmissionHookSettings hooks, FailurePolicy vpn,
                          FailurePolicy geo, List<String> warnings, com.github.gerolndnr.connectionguard.core.webhook.WebhookSettings webhooks,
                          boolean kickVpn, boolean kickGeo, boolean geoWhitelist, List<String> countries, VpnFailoverSettings vpnFailover) {
        this.webhooks = webhooks;
        this.vpnFailover = vpnFailover;
        this.lookup = lookup; this.admission = admission; this.observe = observe; this.trustForwardedIdentity = trust; this.nativeFloodgateIdentity = floodgate; this.nativePaperForwardingIdentity = paperForwarding;
        this.admissionHooks = hooks;
        this.vpnFailure = vpn; this.geoFailure = geo; this.warnings = java.util.Collections.unmodifiableList(warnings);
        this.kickVpn = kickVpn; this.kickGeo = kickGeo; this.geoWhitelist = geoWhitelist;
        this.countries = java.util.Collections.unmodifiableList(new ArrayList<>(countries));
    }
    /** Replace decision fields only; provider, identity, transport, admission and notification settings stay configured. */
    public GuardSettings withPolicy(GuardSettings policy) {
        return new GuardSettings(lookup, admission, policy.observe, trustForwardedIdentity, nativeFloodgateIdentity,
                nativePaperForwardingIdentity, admissionHooks, policy.vpnFailure, policy.geoFailure, warnings, webhooks,
                policy.kickVpn, policy.kickGeo, policy.geoWhitelist, policy.countries, vpnFailover);
    }
    public static GuardSettings read(Function<String, Object> value, List<String> providerKeys) {
        com.github.gerolndnr.connectionguard.core.messages.LanguageFiles.selection(value.apply("message-language"));
        List<String> warnings = new ArrayList<>();
        LookupSettings defaults = LookupSettings.defaults();
        LookupSettings limits = new LookupSettings(integer(value, "lookup.deadline-ms", (int) defaults.deadlineMillis),
                integer(value, "lookup.http-timeout-ms", (int) defaults.httpTimeoutMillis), integer(value, "lookup.workers", defaults.workers),
                integer(value, "lookup.queue-capacity", defaults.queueCapacity), integer(value, "lookup.max-inflight", defaults.maxInflight),
                integer(value, "lookup.circuit.failures", defaults.circuitFailures), integer(value, "lookup.circuit.pause-ms", (int) defaults.circuitPauseMillis));
        String mode = string(value, "operation.mode", "ENFORCE").toUpperCase(Locale.ROOT);
        if (!mode.equals("OBSERVE") && !mode.equals("ENFORCE")) throw new IllegalArgumentException("operation.mode must be OBSERVE or ENFORCE.");
        int enabled = 0;
        for (String key : providerKeys) if (bool(value, "provider.vpn." + key + ".enabled", false)) {
            if (key.equals("local")) continue;
            enabled++;
            if (enabled > 16) throw new IllegalArgumentException("At most 16 VPN providers may be enabled.");
            if ((key.equals("iphub") || key.equals("vpnapi") || key.equals("ipqualityscore")) && string(value, "provider.vpn." + key + ".api-key", "").trim().isEmpty()) {
                throw new IllegalArgumentException("Enabled " + key + " requires an API key.");
            }
        }
        com.github.gerolndnr.connectionguard.core.local.LocalDataSettings local = new com.github.gerolndnr.connectionguard.core.local.LocalDataSettings(value);
        com.github.gerolndnr.connectionguard.core.extensions.ExtensionSettings extensions = new com.github.gerolndnr.connectionguard.core.extensions.ExtensionSettings(value);
        VpnFailoverSettings vpnFailover = new VpnFailoverSettings(value, providerKeys, extensions);
        enabled += local.votingProviders() + extensions.voting() + (new com.github.gerolndnr.connectionguard.core.local.IntelSettings(value).enabled ? 1 : 0);
        int allSources = enabled + (local.vpnEnabled ? local.sources.size() - local.votingProviders() : 0) + extensions.sources.size() - extensions.voting();
        if (allSources > 16) throw new IllegalArgumentException("At most 16 VPN/enrichment providers may be enabled.");
        int threshold = integer(value, "required-positive-flags", 1);
        if (threshold < 1 || threshold > 16 || (enabled > 0 && threshold > enabled)) throw new IllegalArgumentException("required-positive-flags must be 1..enabled voting provider count (maximum 16).");
        if (vpnFailover.enabled && threshold > 1) warnings.add("Failover uses the first source that answers, so required-positive-flags only applies while provider.vpn-failover.enabled is false.");
        if (enabled == 0) warnings.add("No VPN source is on, so nobody is checked for VPNs. Turn one on under provider: in config.yml.");
        if (bool(value, "behavior.vpn.use-permission-exemption", false) || bool(value, "behavior.geo.use-permission-exemption", false)) {
            if (!CGLuckPermsHelper.isAvailable()) warnings.add("Permission exemptions are on, but LuckPerms is not installed. Nobody is exempt by permission; checks still run.");
        }
        String cache = string(value, "provider.cache.type", "SQLite");
        if (!cache.equalsIgnoreCase("SQLite") && !cache.equalsIgnoreCase("Redis") && !cache.equalsIgnoreCase("Memory") && !cache.equalsIgnoreCase("Disabled")) {
            throw new IllegalArgumentException("provider.cache.type must be SQLite, Redis, Memory or Disabled.");
        }
        if (cache.equalsIgnoreCase("Redis")) {
            String hostname = string(value, "provider.cache.redis.hostname", "");
            if (hostname.isEmpty() || hostname.length() > 253 || !hostname.matches("[A-Za-z0-9_.:%-]+"))
                throw new IllegalArgumentException("Redis requires a hostname or literal address, without a URL scheme (value redacted).");
            int port = integer(value, "provider.cache.redis.port", 6379);
            if (port < 1 || port > 65535) throw new IllegalArgumentException("Redis port must be 1..65535.");
            if (string(value, "provider.cache.redis.username", "").length() > 256
                    || string(value, "provider.cache.redis.password", "").length() > 4096)
                throw new IllegalArgumentException("Redis credential is too large (value redacted).");
            bool(value, "provider.cache.redis.tls", false);
        }
        if (integer(value, "provider.cache.expiration.vpn", 1440) < 1 || integer(value, "provider.cache.expiration.geo", 4320) < 1) {
            throw new IllegalArgumentException("Cache expiration must be a positive number of minutes.");
        }
        String geo = string(value, "behavior.geo.type", "BLACKLIST");
        if (!geo.equalsIgnoreCase("BLACKLIST") && !geo.equalsIgnoreCase("WHITELIST")) throw new IllegalArgumentException("Geo type must be BLACKLIST or WHITELIST.");
        List<String> countries = new ArrayList<>();
        Object countryList = value.apply("behavior.geo.list");
        if (countryList != null) {
            if (!(countryList instanceof List) || ((List<?>) countryList).size() > 250)
                throw new IllegalArgumentException("behavior.geo.list must be a list of at most 250 uppercase country codes.");
            for (Object country : (List<?>) countryList) {
                if (!(country instanceof String) || !((String) country).matches("[A-Z]{2}"))
                    throw new IllegalArgumentException("behavior.geo.list requires uppercase two-letter country codes (value redacted).");
                if (!countries.contains(country)) countries.add((String) country);
            }
        }
        String service = string(value, "provider.geo.service", "IP-API");
        if (!service.equalsIgnoreCase("IP-API") && !service.equalsIgnoreCase("IP2Location") && !service.equalsIgnoreCase("ProxyCheck") && !service.equalsIgnoreCase("Local") && !service.equalsIgnoreCase("Disabled")) throw new IllegalArgumentException("Geo service must be IP2Location, IP-API, ProxyCheck, Local or Disabled.");
        if (service.equalsIgnoreCase("IP-API") || bool(value, "provider.vpn.ip-api.enabled", false)) {
            warnings.add("IP-API's free plan looks addresses up without encryption (HTTP) and is for non-commercial use only. Check its terms or pick another source.");
        }
        com.github.gerolndnr.connectionguard.core.webhook.WebhookSettings webhooks = new com.github.gerolndnr.connectionguard.core.webhook.WebhookSettings(value);
        if (bool(value, "provider.vpn.ipqualityscore.enabled", false)) {
            warnings.add("The IPQualityScore budget counts this server's lookups since the last restart, not the account's monthly balance. Check your credits on their website.");
            if (integer(value, "provider.vpn.ipqualityscore.strictness", 0) >= 2)
                warnings.add("IPQualityScore strictness 2 or higher flags more players by mistake. Try it in observe mode first.");
        }
        boolean trust = bool(value, "identity.trust-forwarded-uuid", false);
        if (trust) warnings.add("Forwarded UUIDs are trusted. Make sure players can reach this server only through your proxy, or anyone can claim any UUID.");
        com.github.gerolndnr.connectionguard.core.admission.AdmissionSettings admission = new com.github.gerolndnr.connectionguard.core.admission.AdmissionSettings(value);
        if (admission.enabled) warnings.add("Join limits are on: logins above a limit are let in unchecked, unless overload.deny-connections is set.");
        boolean floodgate = bool(value, "identity.floodgate.enabled", false);
        if (floodgate && !com.github.gerolndnr.connectionguard.core.identity.FloodgateIdentity.isAvailable())
            warnings.add("Floodgate identity is selected, but the Floodgate API is not available, so Bedrock players get no exemption.");
        boolean paperForwarding = bool(value, "identity.paper-modern-forwarding.enabled", false);
        if (paperForwarding) warnings.add("Paper modern forwarding is selected: only logins forwarded by your Velocity proxy count as verified. Keep the forwarding secret private and the server reachable only through the proxy.");
        return new GuardSettings(limits, admission, mode.equals("OBSERVE"), trust, floodgate, paperForwarding,
                new com.github.gerolndnr.connectionguard.core.extensions.AdmissionHookSettings(value),
                policy(value, "failure-policy.vpn"), policy(value, "failure-policy.geo"), warnings, webhooks,
                bool(value, "behavior.vpn.kick-player", false), bool(value, "behavior.geo.kick-player", false),
                geo.equalsIgnoreCase("WHITELIST"), countries, vpnFailover);
    }
    public static GuardSettings defaults() { return read(path -> null, java.util.Collections.emptyList()); }
    private static FailurePolicy policy(Function<String, Object> value, String path) {
        try { return FailurePolicy.valueOf(string(value, path, "OPEN").toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException(path + " must be OPEN, CLOSED or OBSERVE."); }
    }
    public static String string(Function<String, Object> value, String path, String fallback) {
        Object raw = value.apply(path);
        if (raw == null) return fallback;
        if (!(raw instanceof String)) throw new IllegalArgumentException(path + " must be text (value redacted).");
        return (String) raw;
    }
    public static boolean bool(Function<String, Object> value, String path, boolean fallback) {
        Object raw = value.apply(path);
        if (raw == null) return fallback;
        if (!(raw instanceof Boolean)) throw new IllegalArgumentException(path + " must be true or false.");
        return (Boolean) raw;
    }
    public static int integer(Function<String, Object> value, String path, int fallback) {
        Object raw = value.apply(path);
        if (raw == null) return fallback;
        if (!(raw instanceof Number) || ((Number) raw).doubleValue() != ((Number) raw).intValue()) throw new IllegalArgumentException(path + " must be an integer.");
        return ((Number) raw).intValue();
    }
}
