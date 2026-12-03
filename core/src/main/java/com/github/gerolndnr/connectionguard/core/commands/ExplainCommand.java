package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.github.gerolndnr.connectionguard.core.geo.GeoResult;
import com.github.gerolndnr.connectionguard.core.lookup.*;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.messages.SourceNames;
import com.github.gerolndnr.connectionguard.core.notice.LoginNotices;
import com.github.gerolndnr.connectionguard.core.notice.RecentDecision;
import com.github.gerolndnr.connectionguard.core.policy.ConnectionPolicy;
import com.github.gerolndnr.connectionguard.core.rules.AccessRule;
import com.github.gerolndnr.connectionguard.core.rules.EvidencePolicy;
import com.github.gerolndnr.connectionguard.core.vpn.VpnResult;
import java.util.*;
import java.util.function.Consumer;

/**
 * /cg explain: why a login is let in or refused, verdict first. Takes a code from a kick screen, a player (online, or
 * refused in the last day) or an address. A code first shows what happened then, below it what would happen now.
 * Uses cached answers where they exist, like a login; player exemptions by permission are not part of it.
 */
final class ExplainCommand {
    private ExplainCommand() { }

    static void explain(String entry, Consumer<String> reply, boolean console) { explain(entry, reply, console, false); }

    /** With full, every raw value for support instead of the summary (as /cg doctor full). */
    static void explain(String entry, Consumer<String> reply, boolean console, boolean full) {
        MessageCatalog messages = ConnectionGuard.getMessages();
        BasicCommands.target(entry).thenAccept(found -> {
            if (!found.isPresent()) { reply.accept(Lines.legacy(messages.text("command.target-invalid", Lines.clean(entry)))); return; }
            BasicCommands.Target target = found.get();
            ConnectionGuard.getVpnResult(target.ip).thenCombine(ConnectionGuard.getGeoLookup(target.ip), (rawVpn, rawGeo) -> {
                long now = System.currentTimeMillis();
                VpnResult vpn = LookupFreshness.vpn(rawVpn, now); GeoLookup geo = LookupFreshness.geo(rawGeo, now);
                Lines.Out out = new Lines.Out(reply, console);
                if (full) {
                    out.title(messages, messages.text("explain.title-full", target.who()));
                    for (String line : raw(messages, target.ip, vpn, geo, now)) out.line(Lines.MUTED + Lines.clean(line));
                } else write(out, messages, target, vpn, geo, now);
                return null;
            }).exceptionally(error -> { reply.accept(Lines.legacy(messages.getString("ops.explain-unavailable"))); return null; });
        }).exceptionally(error -> { reply.accept(Lines.legacy(messages.getString("ops.explain-unavailable"))); return null; });
    }

    static void write(Lines.Out out, MessageCatalog messages, BasicCommands.Target target, VpnResult vpn, GeoLookup geo, long now) {
        GuardSettings settings = ConnectionGuard.getSettings();
        out.title(messages, target.who());
        RecentDecision then = target.decision;
        if (then != null) {
            String outcome = messages.getString("explain.then-" + then.outcome.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            out.row(messages.getString("explain.label-code"), then.code + " · " + outcome + " " + Lines.date(messages, then.at)
                    + " (" + Lines.ago(messages, then.at, now) + ") · " + LoginNotices.what(messages, then));
        }
        com.github.gerolndnr.connectionguard.core.rules.AccessRuleStore store = ConnectionGuard.getRuleStore();
        List<AccessRule> rules = store == null ? Collections.<AccessRule>emptyList() : store.snapshot();
        ConnectionPolicy.Evaluation policy = ConnectionPolicy.evaluate(settings, rules, target.ip, null, false, false, false,
                vpn, geo, ConnectionGuard.policyGeoSource(), now);
        out.row(messages.getString(then == null ? "explain.label-verdict" : "explain.label-now"), verdict(messages, settings, policy, vpn));
        sources(out, messages, vpn, now);
        out.row(messages.getString("explain.label-country"), country(messages, geo));
        out.row(messages.getString("explain.label-rules"), rules(messages, policy, now));
        for (ProviderVote vote : vpn.getVotes())
            for (DetectionDetails.Label label : vote.getDetails().getLabels())
                out.row(messages.getString("explain.label-note"), messages.getString("ops.intel-label-" + label.name().toLowerCase(Locale.ROOT)));
        boolean refused = refusedNow(settings, policy, vpn) != null;
        if (refused && !policy.vpnRule.isDenied() && !policy.geoRule.isDenied()) {
            String scope = policy.vpnFlag || vpn.getStatus() == ProviderVote.Status.UNKNOWN ? "vpn" : "geo";
            out.hint(messages.text("explain.allow-hint", "/cg allow add " + target.ip + " " + scope + " 7d <reason>"));
        }
        if (then != null || target.display != null && !target.display.equals(target.ip)) out.hint(messages.getString("explain.exemptions-note"));
    }

    /** The raw lookup facts and rule traces, one per line, for support and the CI drivers. */
    static List<String> raw(MessageCatalog messages, String ip, VpnResult result, GeoLookup geo, long now) {
        List<String> lines = new ArrayList<>();
        lines.add("VPN=" + result.getStatus() + " threshold=" + ConnectionGuard.getRequiredPositiveFlags() + " cached=" + result.isFromCache()
                + " ageMs=" + (result.getCachedOn() == 0 ? "unavailable" : Math.max(0, now - result.getCachedOn())));
        if (ConnectionGuard.getActiveDraft() != null && ConnectionGuard.getActiveDraft().intelSettings.enabled)
            lines.add(ConnectionGuard.getActiveDraft().intelSnapshot.describe(now));
        for (ProviderVote vote : result.getVotes()) {
            String evidence = "";
            if (vote.getProvider().equals("blackbox") && vote.getStatus() == ProviderVote.Status.POSITIVE)
                evidence = " evidence=" + com.github.gerolndnr.connectionguard.core.vpn.BlackboxVpnProvider.LISTED_REASON;
            else if (vote.getProvider().equals("blackbox") && vote.getStatus() == ProviderVote.Status.UNKNOWN && vote.getReason() == FailureReason.NO_EVIDENCE)
                evidence = " evidence=" + com.github.gerolndnr.connectionguard.core.vpn.BlackboxVpnProvider.UNCONFIRMED_REASON;
            else if (vote.getProvider().equals("connectionguard-intel") && vote.getDetails().getDataAsOf() != null)
                evidence = " evidence=Connection Guard Intel " + vote.getDetails().getClassifications() + " (" + java.time.Instant.ofEpochMilli(vote.getDetails().getDataAsOf()) + ")";
            lines.add(vote.getProvider() + "=" + vote.getStatus() + " reason=" + vote.getReason() + evidence + " durationMs=" + vote.getDurationMillis()
                    + " version=" + vote.getSourceVersion() + " validUntil=" + vote.getValidUntil() + " " + vote.getDetails().describe());
        }
        lines.add("Geo=" + (geo.getResult().isPresent() ? geo.getResult().get().getCountryName() : "UNKNOWN") + " reason=" + geo.getReason()
                + " cached=" + geo.isCached() + " durationMs=" + geo.getDurationMillis());
        for (AccessRule.Scope scope : new AccessRule.Scope[]{AccessRule.Scope.VPN, AccessRule.Scope.GEO}) {
            EvidencePolicy.Decision decision = ConnectionGuard.evidenceRule(ip, null, false, scope, result, geo);
            lines.add(scope + " " + decision.describe());
            decision.getTrace().stream().limit(20).forEach(entry -> lines.add(entry.getRule().getId() + " " + entry.getRule().getType() + "=" + entry.getMatch()));
        }
        lines.add(messages.getString("explain.exemptions-note"));
        return lines;
    }

    /** What decides now: the reason key of a refusal (null when the login is let in). */
    private static String refusedNow(GuardSettings settings, ConnectionPolicy.Evaluation policy, VpnResult vpn) {
        if (policy.vpnRule.isDenied() || policy.geoRule.isDenied()) return "access-rule";
        boolean vpnUnknown = !policy.vpnRule.isBypassed() && (vpn.getStatus() == ProviderVote.Status.UNKNOWN || policy.vpnRule.isUnresolved());
        boolean geoUnknown = !policy.geoRule.isBypassed() && !ConnectionGuard.isGeoDisabled() && (policy.geo.getReason() != FailureReason.NONE || policy.geoRule.isUnresolved());
        if (vpnUnknown && settings.vpnFailure == GuardSettings.FailurePolicy.CLOSED || geoUnknown && settings.geoFailure == GuardSettings.FailurePolicy.CLOSED) return "lookup-unavailable";
        if (policy.vpnFlag && settings.kickVpn) return "vpn";
        if (policy.geoFlag && settings.kickGeo) return "geo";
        return null;
    }

    private static String verdict(MessageCatalog messages, GuardSettings settings, ConnectionPolicy.Evaluation policy, VpnResult vpn) {
        String refusal = refusedNow(settings, policy, vpn);
        String found = found(messages, vpn);
        if (refusal != null) {
            String why = refusal.equals("vpn") ? found + " · " + count(messages, vpn)
                    : refusal.equals("geo") ? LoginNotices.country(messages, policy.geo.getResult().map(GeoResult::getCountryName).orElse(null))
                    : messages.getString("reason." + refusal);
            return Lines.PROBLEM + messages.getString(settings.observe ? "explain.would-refuse" : "explain.refused") + Lines.TEXT + " · " + why
                    + (settings.observe ? Lines.MUTED + " " + messages.getString("explain.observe") : "");
        }
        String why;
        if (policy.vpnRule.isBypassed() || policy.geoRule.isBypassed()) why = messages.getString("explain.why-allowed");
        else if (policy.vpnFlag) why = messages.text("explain.why-flag-off", found);
        else if (policy.geoFlag) why = messages.text("explain.why-flag-off", LoginNotices.country(messages, policy.geo.getResult().map(GeoResult::getCountryName).orElse(null)));
        else if (vpn.getStatus() == ProviderVote.Status.UNKNOWN) why = messages.getString("explain.why-unknown");
        else why = messages.getString("explain.why-clean");
        return Lines.TEXT + messages.getString("explain.let-in") + " · " + why;
    }

    /** "VPN · Mullvad" from the sources that found something. */
    private static String found(MessageCatalog messages, VpnResult vpn) {
        RecentDecision.Kind kind = LoginNotices.kind(vpn);
        String operator = LoginNotices.operator(vpn);
        String text = messages.getString("reason." + kind.name().toLowerCase(Locale.ROOT));
        return operator == null ? text : text + " · " + Lines.clean(operator);
    }

    /** "2 of 4 sources, 1 needed". */
    private static String count(MessageCatalog messages, VpnResult vpn) {
        int positive = 0, voting = 0;
        for (ProviderVote vote : vpn.getVotes()) if (vote.isVoting()) { voting++; if (vote.getStatus() == ProviderVote.Status.POSITIVE) positive++; }
        return messages.text("explain.count", positive, voting, ConnectionGuard.getRequiredPositiveFlags());
    }

    private static void sources(Lines.Out out, MessageCatalog messages, VpnResult vpn, long now) {
        String label = messages.getString("explain.label-sources");
        if (vpn.getVotes().isEmpty()) { out.row(label, messages.getString(vpn.isFromCache() ? "explain.sources-cached" : "explain.sources-none")); return; }
        for (ProviderVote vote : vpn.getVotes()) {
            out.row(label, SourceNames.of(vote.getProvider()) + Lines.MUTED + "  " + vote(messages, vote, now));
            label = "";
        }
        if (vpn.isFromCache() && vpn.getCachedOn() > 0) out.row("", Lines.MUTED + messages.text("explain.cached", Lines.ago(messages, vpn.getCachedOn(), now)));
    }

    private static String vote(MessageCatalog messages, ProviderVote vote, long now) {
        String text;
        if (vote.getStatus() == ProviderVote.Status.POSITIVE) {
            List<String> kinds = new ArrayList<>();
            vote.getDetails().getClassifications().forEach((type, yes) -> { if (Boolean.TRUE.equals(yes)) kinds.add(messages.getString("reason." + type.name().toLowerCase(Locale.ROOT))); });
            text = Lines.ATTENTION + (kinds.isEmpty() ? messages.getString("reason.unspecified") : String.join(", ", kinds)) + Lines.MUTED;
            if (vote.getDetails().getOperator() != null) text += " · " + Lines.clean(vote.getDetails().getOperator());
        } else if (vote.getStatus() == ProviderVote.Status.NEGATIVE) text = messages.getString("explain.vote-clean");
        else text = messages.getString("explain.reason-" + vote.getReason().name().toLowerCase(Locale.ROOT).replace('_', '-'));
        if (vote.getDetails().getDataAsOf() != null) text += " · " + messages.text("explain.data-age", Lines.ago(messages, vote.getDetails().getDataAsOf(), now));
        if (!vote.isVoting()) text += " · " + messages.getString("explain.informs-only");
        return text;
    }

    private static String country(MessageCatalog messages, GeoLookup geo) {
        if (ConnectionGuard.isGeoDisabled()) return Lines.MUTED + messages.getString("explain.country-off");
        if (!geo.getResult().isPresent())
            return Lines.MUTED + messages.getString("explain.reason-" + (geo.getReason() == FailureReason.NONE ? "no-evidence" : geo.getReason().name().toLowerCase(Locale.ROOT).replace('_', '-')));
        GeoResult result = geo.getResult().get();
        String isp = result.getIspName() == null || result.getIspName().equalsIgnoreCase("unknown") ? "" : Lines.MUTED + " · " + Lines.clean(result.getIspName());
        return LoginNotices.country(messages, result.getCountryName()) + isp;
    }

    private static String rules(MessageCatalog messages, ConnectionPolicy.Evaluation policy, long now) {
        Set<String> seen = new LinkedHashSet<>();
        for (EvidencePolicy.Decision decision : Arrays.asList(policy.vpnRule, policy.geoRule)) {
            if (!decision.getRule().isPresent()) continue;
            AccessRule rule = decision.getRule().get();
            seen.add(RulesCommands.describe(messages, rule, now));
        }
        if (seen.isEmpty()) return Lines.MUTED + messages.getString(policy.vpnRule.isUnresolved() || policy.geoRule.isUnresolved() ? "explain.rules-unresolved" : "explain.rules-none");
        return String.join(Lines.MUTED + " · " + Lines.TEXT, seen);
    }
}
