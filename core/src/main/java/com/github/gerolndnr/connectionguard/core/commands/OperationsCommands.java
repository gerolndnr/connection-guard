package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Reason;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.ProviderConfiguration;
import com.github.gerolndnr.connectionguard.core.extensions.ExtensionVpnProvider;
import com.github.gerolndnr.connectionguard.core.local.IntelSnapshot;
import com.github.gerolndnr.connectionguard.core.local.LocalSnapshot;
import com.github.gerolndnr.connectionguard.core.lookup.ApiLookupBudget;
import com.github.gerolndnr.connectionguard.core.lookup.FailureReason;
import com.github.gerolndnr.connectionguard.core.lookup.ProviderHealth;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.messages.SourceNames;
import com.github.gerolndnr.connectionguard.core.notice.LoginTally;
import com.github.gerolndnr.connectionguard.core.notice.RecentDecision;
import com.github.gerolndnr.connectionguard.core.notice.RecentDecisions;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelligence;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Every /cg subcommand on every platform. The platform only sends the replies (section-sign codes) on the right thread
 * and, through {@link BasicCommands#platform}, finds online players and reloads.
 */
public final class OperationsCommands {
    public static final List<String> NAMES = Arrays.asList("doctor", "providers", "stats", "explain", "allow", "deny", "exempt", "local", "cloud", "policy", "migrate", "profile", "player", "update");
    private OperationsCommands() { }

    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply) {
        return handle(args, permission, reply, false);
    }

    /** Handles every subcommand, including help and unknown ones; always true. In the chat a reply starts with the shield. */
    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> chatOrConsole, boolean console) {
        final MessageCatalog messages = ConnectionGuard.getMessages();
        final Consumer<String> reply = console ? chatOrConsole : Lines.marked(chatOrConsole);
        if (MigrationCommands.handle(args, permission, reply, console)) return true;
        if (CloudCommands.handle(args, permission, reply, console)) return true;
        if (LocalDataCommands.handle(args, permission, reply)) return true;
        if (RulesCommands.handle(args, permission, reply)) return true;
        if (PolicyCommands.handle(args, permission, reply)) return true;
        if (ProfileCommands.handle(args, permission, reply)) return true;
        if (PlayerCommands.handle(args, permission, reply)) return true;
        if (UpdateCommands.handle(args, permission, reply)) return true;
        if (args.length == 0 || !NAMES.contains(args[0].toLowerCase(Locale.ROOT))) return BasicCommands.handle(args, permission, reply, console);
        String operation = args[0].toLowerCase(Locale.ROOT);
        if (!permission.test("connectionguard.command." + operation)) { reply.accept(Lines.denied(messages)); return true; }
        Lines.Out out = new Lines.Out(reply, console);
        switch (operation) {
            case "explain":
                boolean full = args.length == 3 && args[2].equalsIgnoreCase("full");
                if (args.length != 2 && !full) { reply.accept(Lines.legacy(messages.getString("ops.explain-usage"))); return true; }
                ExplainCommand.explain(args[1], reply, console, full);
                return true;
            case "doctor":
                if (args.length == 2 && args[1].equalsIgnoreCase("full")) {
                    out.title(messages, messages.getString("doctor.title-full"));
                    for (String line : doctor(messages)) out.line(Lines.MUTED + Lines.clean(line));
                    return true;
                }
                if (args.length != 1) { reply.accept(Lines.legacy(messages.getString("doctor.usage"))); return true; }
                DoctorCommand.write(out, messages);
                return true;
            default:
                if (args.length != 1) { reply.accept(Lines.legacy(messages.text("ops.usage", operation))); return true; }
                if (operation.equals("stats")) stats(out, messages);
                else providers(out, messages);
                return true;
        }
    }

    /** Tab completion for /cg on every platform. Rule targets get online players' UUIDs, never their names. */
    public static List<String> suggest(String[] args, Predicate<String> permission, Collection<String> onlinePlayers, Collection<String> onlineIds) {
        if (args.length == 0) return Collections.emptyList();
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            List<String> names = new ArrayList<>(NAMES); names.addAll(BasicCommands.NAMES); names.remove("info");
            for (String name : names) if (permission.test("connectionguard.command." + name)) options.add(name);
        } else {
            String command = args[0].toLowerCase(Locale.ROOT);
            if (!permission.test("connectionguard.command." + command)) return Collections.emptyList();
            if (args.length == 2) switch (command) {
                case "explain": case "info": options.addAll(onlinePlayers); break;
                case "clear": options.add("all"); options.addAll(onlinePlayers); break;
                case "doctor": options.add("full"); break;
                case "allow": case "deny": case "exempt": options.addAll(Arrays.asList("add", "list", "remove")); break;
                case "migrate": options.addAll(Arrays.asList("preview", "apply", "cancel")); break;
                case "cloud": options.addAll(Arrays.asList("status", "link", "sync", "settings")); break;
                case "player": options.addAll(onlinePlayers); break;
                default: break;
            } else if (args.length == 3) {
                if (command.equals("explain")) options.add("full");
                else if (command.equals("migrate") && args[1].equalsIgnoreCase("preview"))
                    options.addAll(com.github.gerolndnr.connectionguard.core.migration.CompetitorMigration.SOURCES);
                else if ((command.equals("allow") || command.equals("deny") || command.equals("exempt")) && args[1].equalsIgnoreCase("add"))
                    options.addAll(ruleTargets(typed, onlineIds));
            } else if (args.length == 4 && (command.equals("allow") || command.equals("deny") || command.equals("exempt")) && args[1].equalsIgnoreCase("add"))
                options.addAll(Arrays.asList("vpn", "geo", "all"));
            else if (args.length == 5 && (command.equals("allow") || command.equals("deny") || command.equals("exempt")) && args[1].equalsIgnoreCase("add"))
                options.addAll(Arrays.asList("1h", "1d", "7d", "30d", "permanent"));
        }
        List<String> matching = new ArrayList<>();
        for (String option : options) if (option.toLowerCase(Locale.ROOT).startsWith(typed)) matching.add(option);
        return matching;
    }

    /** What a rule accepts as target: selector prefixes (type: with its values) and UUIDs. Addresses are typed by hand. */
    private static List<String> ruleTargets(String typed, Collection<String> onlineIds) {
        List<String> targets = new ArrayList<>();
        if (typed.startsWith("type:")) {
            for (com.github.gerolndnr.connectionguard.core.lookup.DetectionDetails.Type type : com.github.gerolndnr.connectionguard.core.lookup.DetectionDetails.Type.values())
                targets.add("type:" + type.name().toLowerCase(Locale.ROOT));
            return targets;
        }
        for (com.github.gerolndnr.connectionguard.core.rules.AccessRule.Target target : com.github.gerolndnr.connectionguard.core.rules.AccessRule.Target.values())
            if (target != com.github.gerolndnr.connectionguard.core.rules.AccessRule.Target.NETWORK && target != com.github.gerolndnr.connectionguard.core.rules.AccessRule.Target.UUID)
                targets.add(target.name().toLowerCase(Locale.ROOT) + ":");
        targets.addAll(onlineIds);
        return targets;
    }

    /** /cg stats: what happened in the last day, then what only counts since start. */
    private static void stats(Lines.Out out, MessageCatalog messages) {
        long now = System.currentTimeMillis();
        List<RecentDecision> day = RecentDecisions.lastDay();
        int refused = 0, wouldRefuse = 0, letIn = 0, vpn = 0, geo = 0, rule = 0, other = 0;
        Set<String> players = new HashSet<>();
        for (RecentDecision decision : day) {
            players.add(decision.name == null ? decision.ip : decision.name.toLowerCase(Locale.ROOT));
            if (decision.outcome == RecentDecision.Outcome.WOULD_REFUSE) { wouldRefuse++; continue; }
            if (decision.outcome == RecentDecision.Outcome.LET_IN) { letIn++; continue; }
            refused++;
            if (decision.reason == Reason.VPN_FLAG) vpn++;
            else if (decision.reason == Reason.GEO_FLAG) geo++;
            else if (decision.reason == Reason.ACCESS_RULE) rule++;
            else other++;
        }
        out.title(messages, messages.getString("stats.title"));
        List<String> why = new ArrayList<>();
        if (vpn > 0) why.add(messages.text("stats.by-vpn", vpn));
        if (geo > 0) why.add(messages.text("stats.by-geo", geo));
        if (rule > 0) why.add(messages.text("stats.by-rule", rule));
        if (other > 0) why.add(messages.text("stats.by-other", other));
        out.row(messages.getString("stats.label-refused"), Lines.STRONG + refused + Lines.RESET + Lines.MUTED + (why.isEmpty() ? "" : "  " + String.join(" · ", why)));
        if (wouldRefuse > 0) out.row(messages.getString("stats.label-would-refuse"), Lines.STRONG + wouldRefuse + Lines.RESET + Lines.MUTED + "  " + messages.getString("stats.observe"));
        if (letIn > 0) out.row(messages.getString("stats.label-let-in"), Lines.STRONG + letIn + Lines.RESET + Lines.MUTED + "  " + messages.getString("stats.let-in"));
        if (!day.isEmpty()) out.row(messages.getString("stats.label-players"), messages.text("stats.players", players.size()));
        out.line("");
        out.line(Lines.MUTED + messages.text("stats.since", Lines.date(messages, LoginTally.since())));
        out.row(messages.getString("stats.label-checked"), Lines.TEXT + LoginTally.checkedCount());
        ApiLookupBudget.View budget = ConnectionGuard.apiBudget();
        if (budget.limit > 0) out.row(messages.getString("stats.label-api"), messages.text("stats.api-of", budget.reserved, budget.limit));
        else if (budget.reserved > 0) out.row(messages.getString("stats.label-api"), messages.text("stats.api", budget.reserved));
        if (LoginTally.hostingCount() > 0) out.row(messages.getString("stats.label-hosting"), messages.text("stats.hosting", LoginTally.hostingCount()));
        out.hint(messages.getString("stats.hint"));
    }

    /** /cg providers: every source in one row each, with its state and today's use. */
    private static void providers(Lines.Out out, MessageCatalog messages) {
        long now = System.currentTimeMillis();
        ProviderConfiguration draft = ConnectionGuard.getActiveDraft();
        out.title(messages, messages.getString("providers.title"));
        int rows = 0;
        // Lists read locally show their data; they get no second row as an online source.
        Set<String> local = new HashSet<>();
        if (draft != null && draft.intelSettings.enabled) {
            IntelSnapshot intel = draft.intelSnapshot;
            out.row(SourceNames.of("connectionguard-intel"), list(messages, intel.readiness(now), intel.asOf, now)); rows++;
            local.add(SourceNames.of("connectionguard-intel"));
        }
        if (draft != null) for (LocalSnapshot snapshot : draft.localSnapshots) {
            out.row(SourceNames.of(snapshot.source.id), list(messages, snapshot.readiness(now), snapshot.dataTime, now)); rows++;
            local.add(SourceNames.of(snapshot.source.id));
        }
        long[] tor = ConnectionGuard.torList();
        if (tor != null) {
            String state = tor[1] == 0 ? Lines.ATTENTION + messages.getString("providers.loading")
                    : (tor[2] == 1 ? Lines.ATTENTION : Lines.TEXT) + messages.text("providers.tor", tor[0]) + Lines.MUTED + " · " + messages.text("providers.data-age", Lines.ago(messages, tor[1], now));
            out.row(SourceNames.of("tor"), state); rows++;
            local.add(SourceNames.of("tor"));
        }
        for (Map.Entry<String, ProviderHealth> entry : new TreeMap<>(ConnectionGuard.providerHealth()).entrySet()) {
            if (local.contains(SourceNames.of(entry.getKey()))) continue;
            out.row(SourceNames.of(entry.getKey()), health(messages, entry.getValue().snapshot())); rows++;
        }
        if (draft != null) for (ExtensionVpnProvider provider : draft.extensionProviders) {
            String state = provider.isAvailable() ? Lines.TEXT + messages.getString("providers.extension-ready") : Lines.ATTENTION + messages.getString("providers.extension-missing");
            if (!provider.isVoting()) state += Lines.MUTED + " · " + messages.getString("explain.informs-only");
            out.row(SourceNames.of(provider.sourceName()), state); rows++;
        }
        if (rows == 0) out.line(Lines.ATTENTION + messages.getString("doctor.no-source"));
        ApiLookupBudget.View budget = ConnectionGuard.apiBudget();
        if (budget.limit > 0) out.row(messages.getString("stats.label-api"), (budget.reserved >= budget.limit ? Lines.ATTENTION : Lines.TEXT) + messages.text("stats.api-of", budget.reserved, budget.limit));
        if (PlayerIntelligence.enabled())
            out.row(messages.getString("providers.label-player"), messages.getString(PlayerIntelligence.ready() ? "providers.player-ready" : "providers.player-waiting"));
        out.hint(messages.getString("providers.hint"));
    }

    /** A list that is read locally: ready with its age, or why not. */
    private static String list(MessageCatalog messages, FailureReason readiness, long asOf, long now) {
        if (readiness == FailureReason.NONE) return Lines.TEXT + messages.getString("providers.ready") + Lines.MUTED + " · " + messages.text("providers.data-age", Lines.ago(messages, asOf, now));
        if (readiness == FailureReason.STALE_DATA && asOf > 0) return Lines.ATTENTION + messages.text("providers.old", Lines.ago(messages, asOf, now));
        return Lines.ATTENTION + messages.getString(readiness == FailureReason.NO_EVIDENCE ? "providers.loading" : reasonKey(readiness));
    }

    /** An online source: working, paused or failing, and today's requests. */
    private static String health(MessageCatalog messages, ProviderHealth.Snapshot health) {
        String state;
        boolean answered = health.lastReason == FailureReason.NONE || health.lastReason == FailureReason.NO_EVIDENCE || health.lastReason == FailureReason.STALE_DATA;
        if (health.paused) state = Lines.PROBLEM + messages.text("providers.paused", messages.getString(reasonKey(health.lastReason)));
        else if (health.attempts == 0) state = Lines.MUTED + messages.getString("providers.unused");
        else if (answered) state = Lines.TEXT + messages.getString("providers.working");
        else state = Lines.ATTENTION + messages.getString(reasonKey(health.lastReason));
        String today = health.dailyBudget > 0 ? messages.text("providers.today-of", health.dailyUsed, health.dailyBudget)
                : health.dailyUsed > 0 ? messages.text("providers.today", health.dailyUsed) : null;
        return today == null ? state : state + Lines.MUTED + " · " + today;
    }

    static String reasonKey(FailureReason reason) {
        return "explain.reason-" + reason.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Every raw value for support, as /cg doctor full shows it. */
    public static List<String> doctor() { return doctor(ConnectionGuard.getMessages()); }
    private static List<String> doctor(MessageCatalog messages) {
        List<String> lines = new ArrayList<>();
        synchronized (ConnectionGuard.class) {
            com.github.gerolndnr.connectionguard.core.rules.AccessRuleStore store = ConnectionGuard.getRuleStore();
            if (store != null) lines.add("Policy owner=" + (store.locallyOwned() ? "LOCAL_VERSION" : "CONFIG")
                    + " revision=" + store.revision() + " activeDecisions=" + ConnectionGuard.activePolicyDecisions()
                    + (store.locallyOwned() ? "; release the local revision before changing config/dashboard decision fields" : ""));
        }
        try {
            com.github.gerolndnr.connectionguard.core.policy.PolicyObservationCapture.View capture = ConnectionGuard.policyObservationCaptureStatus();
            lines.add("Local policy observation capture=" + capture.state + " samples=" + capture.samples
                    + " saved=" + capture.saved + " savedSamples=" + capture.savedSamples
                    + " skippedIdentity=" + capture.skippedIdentity + " skippedUnsupported=" + capture.skippedUnsupported);
        } catch (java.io.IOException | RuntimeException unavailable) { lines.add("Local policy observation capture status=unavailable"); }
        lines.add("Mode=" + (ConnectionGuard.getSettings().observe ? "OBSERVE" : "ENFORCE")
                + " vpnFailure=" + ConnectionGuard.getSettings().vpnFailure + " geoFailure=" + ConnectionGuard.getSettings().geoFailure);
        lines.add("Lookup deadlineMs=" + ConnectionGuard.getSettings().lookup.deadlineMillis + " httpTimeoutMs=" + ConnectionGuard.getSettings().lookup.httpTimeoutMillis);
        lines.add(ConnectionGuard.apiLookupStatus());
        lines.add("Cache=" + (ConnectionGuard.getCacheProvider() == null ? "unavailable" : ConnectionGuard.getCacheProvider().getClass().getSimpleName()));
        if (ConnectionGuard.getCacheProvider() instanceof com.github.gerolndnr.connectionguard.core.cache.ResilientRedisCacheProvider)
            lines.add(((com.github.gerolndnr.connectionguard.core.cache.ResilientRedisCacheProvider) ConnectionGuard.getCacheProvider()).describe());
        if (ConnectionGuard.getCacheProvider() instanceof com.github.gerolndnr.connectionguard.core.cache.TieredCacheProvider)
            lines.add(((com.github.gerolndnr.connectionguard.core.cache.TieredCacheProvider) ConnectionGuard.getCacheProvider()).describe());
        if (ConnectionGuard.getCacheProvider() instanceof com.github.gerolndnr.connectionguard.core.cache.StartingCacheProvider)
            lines.add(((com.github.gerolndnr.connectionguard.core.cache.StartingCacheProvider) ConnectionGuard.getCacheProvider()).describe());
        ProviderConfiguration draft = ConnectionGuard.getActiveDraft();
        if (draft != null) lines.add("VPN strategy=" + (draft.failover ? "FAILOVER" : "CONSENSUS")
                + " effectiveThreshold=" + draft.threshold + " maxExternalAttempts=" + draft.externalAttempts + " order=" + draft.keys);
        lines.add(ConnectionGuard.torStatus());
        if (draft != null && draft.intelSettings.enabled) lines.add(draft.intelSnapshot.describe(System.currentTimeMillis()));
        lines.add("Geo=" + (ConnectionGuard.isGeoDisabled() ? "disabled by configuration; not checked" : "enabled; missing answers follow geoFailure"));
        ConnectionGuard.providerHealth().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> lines.add(entry.getKey() + ": " + entry.getValue().describe()));
        lines.add("Identity declaredForwarding=" + ConnectionGuard.getSettings().trustForwardedIdentity
                + " nativeFloodgate=" + ConnectionGuard.getSettings().nativeFloodgateIdentity);
        ConnectionGuard.getSettings().warnings.forEach(line -> lines.add(messages.translate(line)));
        if (draft != null) draft.localSnapshots.forEach(snapshot -> lines.add(snapshot.describe(System.currentTimeMillis())));
        if (draft != null) draft.extensionProviders.forEach(provider -> lines.add(provider.describe()));
        lines.add(ConnectionGuard.lookupStats()); lines.add("login-checks active=" + com.github.gerolndnr.connectionguard.core.lookup.LoginChecks.active());
        lines.add(ConnectionGuard.admissionStats());
        lines.add(com.github.gerolndnr.connectionguard.core.extensions.AdmissionHooks.describe());
        lines.add(com.github.gerolndnr.connectionguard.core.extensions.DecisionObservers.describe());
        lines.add(com.github.gerolndnr.connectionguard.core.webhook.CGWebHookHelper.describe());
        lines.add(PlayerIntelligence.describe());
        lines.add(com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads.describe());
        // CloudSync also reports unchecked VPN admissions and local addresses.
        lines.addAll(com.github.gerolndnr.connectionguard.core.cloud.CloudSync.describeLines());
        return lines;
    }
}
