package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.cloud.CloudSync;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.github.gerolndnr.connectionguard.core.config.ProviderConfiguration;
import com.github.gerolndnr.connectionguard.core.local.IntelSnapshot;
import com.github.gerolndnr.connectionguard.core.lookup.ApiLookupBudget;
import com.github.gerolndnr.connectionguard.core.lookup.FailureReason;
import com.github.gerolndnr.connectionguard.core.lookup.ProviderHealth;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.messages.SourceNames;
import com.github.gerolndnr.connectionguard.core.rules.AccessRule;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * /cg doctor: is everything set up right? The verdict first, then each problem with what it means and what to do,
 * then the setup in five lines. Every raw value stays available for support with /cg doctor full.
 */
final class DoctorCommand {
    private DoctorCommand() { }

    /** A problem: what is wrong and what it means, and the next step. */
    static final class Finding {
        final String text, hint;
        Finding(String text, String hint) { this.text = text; this.hint = hint; }
    }

    static void write(Lines.Out out, MessageCatalog messages) {
        long now = System.currentTimeMillis();
        List<Finding> findings = findings(messages, now);
        out.title(messages, messages.getString("doctor.title"));
        out.line(findings.isEmpty() ? Lines.TEXT + messages.getString("doctor.fine")
                : Lines.ATTENTION + messages.text(findings.size() == 1 ? "doctor.attention-one" : "doctor.attention-many", findings.size()));
        int number = 1;
        for (Finding finding : findings) {
            out.line("  " + Lines.ATTENTION + number++ + "  " + Lines.TEXT + finding.text);
            if (finding.hint != null) out.line("     " + Lines.MUTED + finding.hint);
        }
        summary(out, messages, now);
        out.hint(messages.getString("doctor.full-hint"));
    }

    static List<Finding> findings(MessageCatalog messages, long now) {
        List<Finding> out = new ArrayList<>();
        ProviderConfiguration draft = ConnectionGuard.getActiveDraft();
        GuardSettings settings = ConnectionGuard.getSettings();
        if (draft != null && draft.keys.isEmpty() && !ConnectionGuard.torLayer())
            out.add(new Finding(messages.getString("doctor.no-source"), messages.getString("doctor.no-source-hint")));
        long[] tor = ConnectionGuard.torList();
        if (tor != null && tor[1] > 0 && (tor[2] == 1 || now - tor[1] > TimeUnit.HOURS.toMillis(24)))
            out.add(new Finding(messages.text(tor[2] == 1 ? "doctor.tor-old-failed" : "doctor.tor-old", Lines.span(messages, now - tor[1])), messages.getString("doctor.tor-old-hint")));
        else if (tor != null && tor[1] == 0)
            out.add(new Finding(messages.getString("doctor.tor-missing"), messages.getString("doctor.tor-old-hint")));
        if (draft != null && draft.intelSettings.enabled) {
            IntelSnapshot intel = draft.intelSnapshot;
            FailureReason readiness = intel.readiness(now);
            if (readiness == FailureReason.NO_EVIDENCE) out.add(new Finding(messages.getString("doctor.intel-missing"), messages.getString("doctor.intel-hint")));
            else if (readiness == FailureReason.STALE_DATA) out.add(new Finding(messages.text("doctor.intel-old", Lines.span(messages, now - intel.asOf)), messages.getString("doctor.intel-hint")));
        }
        ApiLookupBudget.View budget = ConnectionGuard.apiBudget();
        if (budget.limit > 0 && budget.reserved >= budget.limit)
            out.add(new Finding(messages.text("doctor.budget", budget.reserved, budget.limit), messages.getString("doctor.budget-hint")));
        for (Map.Entry<String, ProviderHealth> entry : new TreeMap<>(ConnectionGuard.providerHealth()).entrySet()) {
            ProviderHealth.Snapshot health = entry.getValue().snapshot();
            boolean failing = health.paused || health.lastReason == FailureReason.AUTHENTICATION
                    || health.lastReason == FailureReason.BUDGET_EXHAUSTED || health.attempts >= 5 && health.successes == 0;
            if (!failing || health.lastReason == FailureReason.NONE) continue;
            String reason = messages.getString("explain.reason-" + health.lastReason.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            String hint = health.lastReason == FailureReason.AUTHENTICATION ? "doctor.source-key-hint"
                    : health.lastReason == FailureReason.BUDGET_EXHAUSTED || health.lastReason == FailureReason.RATE_LIMIT ? "doctor.source-limit-hint" : "doctor.source-retry-hint";
            out.add(new Finding(messages.text("doctor.source", SourceNames.of(entry.getKey()), reason), messages.getString(hint)));
        }
        long unchecked = ConnectionGuard.uncheckedVpnAdmissions().snapshot().total;
        if (unchecked > 0) out.add(new Finding(messages.text("doctor.unchecked", unchecked), messages.getString("doctor.unchecked-hint")));
        long local = ConnectionGuard.localAddresses().total();
        if (local > 0) out.add(new Finding(messages.text("doctor.local", local), messages.getString("doctor.local-hint")));
        String cache = cacheState();
        if (cache.equals("unavailable")) out.add(new Finding(messages.getString("doctor.cache"), messages.getString("doctor.cache-hint")));
        CloudSync.Status cloud = CloudSync.status();
        if (cloud.on && cloud.lastError != null) out.add(new Finding(messages.text("doctor.cloud", Lines.clean(cloud.lastError)), messages.getString("doctor.cloud-hint")));
        for (String warning : settings.warnings) out.add(new Finding(messages.translate(warning), null));
        return out;
    }

    private static void summary(Lines.Out out, MessageCatalog messages, long now) {
        GuardSettings settings = ConnectionGuard.getSettings();
        ProviderConfiguration draft = ConnectionGuard.getActiveDraft();
        out.row(messages.getString("startup.label-mode"), messages.getString(settings.observe ? "doctor.mode-observe" : "doctor.mode-enforce")
                + Lines.MUTED + " · " + messages.getString(settings.vpnFailure == GuardSettings.FailurePolicy.CLOSED ? "doctor.failure-closed" : "doctor.failure-open"));
        List<String> sources = new ArrayList<>();
        if (draft != null) for (String key : draft.keys) sources.add(SourceNames.of(key));
        if (ConnectionGuard.torLayer() && !sources.contains("Tor exit list")) sources.add("Tor exit list");
        String detection = sources.isEmpty() ? messages.getString("doctor.detection-none") : String.join(", ", sources);
        if (draft != null && draft.keys.size() > 1)
            detection += Lines.MUTED + " · " + (draft.failover ? messages.getString("doctor.strategy-failover") : messages.text("doctor.strategy-consensus", draft.threshold));
        out.row(messages.getString("startup.label-detection"), detection);
        String country = ConnectionGuard.isGeoDisabled() || settings.countries.isEmpty() ? messages.getString("doctor.country-off")
                : messages.text(settings.geoWhitelist ? "doctor.country-only" : "doctor.country-refused", String.join(", ", settings.countries));
        out.row(messages.getString("doctor.label-country"), country);
        out.row(messages.getString("doctor.label-cache"), messages.getString("doctor.cache-" + cacheState()));
        com.github.gerolndnr.connectionguard.core.rules.AccessRuleStore store = ConnectionGuard.getRuleStore();
        int rules = 0;
        if (store != null) for (AccessRule rule : store.snapshot()) if (rule.getExpiresAt() == 0 || rule.getExpiresAt() > now) rules++;
        out.row(messages.getString("doctor.label-rules"), rules == 0 ? messages.getString("doctor.rules-none") : messages.text("doctor.rules-some", rules));
        CloudSync.Status cloud = CloudSync.status();
        out.row(messages.getString("startup.label-dashboard"), !cloud.on ? messages.getString("doctor.dashboard-off")
                : cloud.linked ? (cloud.networkName == null ? messages.getString("cloud.state-linked-unnamed") : messages.text("cloud.state-linked", Lines.clean(cloud.networkName)))
                : messages.getString("cloud.state-unlinked"));
    }

    /** sqlite, redis, memory, starting or unavailable. */
    private static String cacheState() {
        Object cache = ConnectionGuard.getCacheProvider();
        if (cache == null) return "unavailable";
        String described;
        if (cache instanceof com.github.gerolndnr.connectionguard.core.cache.StartingCacheProvider)
            described = ((com.github.gerolndnr.connectionguard.core.cache.StartingCacheProvider) cache).describe();
        else if (cache instanceof com.github.gerolndnr.connectionguard.core.cache.TieredCacheProvider)
            described = ((com.github.gerolndnr.connectionguard.core.cache.TieredCacheProvider) cache).describe();
        else if (cache instanceof com.github.gerolndnr.connectionguard.core.cache.ResilientRedisCacheProvider)
            described = ((com.github.gerolndnr.connectionguard.core.cache.ResilientRedisCacheProvider) cache).describe();
        else described = cache.getClass().getSimpleName();
        if (described.contains("unavailable") || described.contains("failed")) return "unavailable";
        if (described.contains("Redis")) return "redis";
        if (described.contains("SQLite")) return "sqlite";
        if (described.contains("starting")) return "starting";
        return "memory";
    }
}
