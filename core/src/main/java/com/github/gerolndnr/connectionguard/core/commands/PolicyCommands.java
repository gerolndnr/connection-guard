package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.policy.*;
import com.github.gerolndnr.connectionguard.core.rules.EvidencePolicy;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/** Local replay, shadow comparison and separately authorized durable policy transitions. No provider queries. */
public final class PolicyCommands {
    private static volatile Path dataDirectory;
    private PolicyCommands() { }
    public static void configure(Path directory) { dataDirectory = directory.toAbsolutePath().normalize(); }
    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("policy")) return false;
        MessageCatalog messages = ConnectionGuard.getMessages();
        if (!permission.test("connectionguard.command.policy")) { reply.accept(com.github.gerolndnr.connectionguard.core.messages.Lines.denied(messages)); return true; }
        if (args.length >= 2 && args[1].equalsIgnoreCase("capture")) return capture(args, permission, reply, messages);
        if (args.length >= 2 && Arrays.asList("status", "history", "inspect", "activate", "rollback", "release").contains(args[1].toLowerCase(Locale.ROOT)))
            return versions(args, permission, reply, messages);
        if (args.length >= 2 && args[1].equalsIgnoreCase("shadow")) return shadow(args, reply, messages);
        if (args.length < 2 || args.length > 5 || !args[1].equalsIgnoreCase("test")) {
            reply.accept(messages.getString("ops.policy-usage")); return true;
        }
        String casesName = args.length > 2 ? args[2] : "examples";
        try {
            PolicyReplay.Cases cases;
            try (InputStream input = casesName.equals("examples") ? PolicyCommands.class.getResourceAsStream("/policy/examples.json") : open(casesName)) {
                if (input == null) throw new IOException(); cases = PolicyReplay.readCases(input);
            }
            PolicyReplay.Snapshot active = ConnectionGuard.policySnapshot(), candidate = active;
            if (args.length >= 4) try (InputStream input = open(args[3])) { candidate = PolicyReplay.readCandidate(input); }
            boolean historical = args.length == 5 && args[4].equalsIgnoreCase("captured");
            if (args.length == 5 && !(historical || args[4].equalsIgnoreCase("now")) || historical && !cases.observed)
                throw new IllegalArgumentException("Invalid replay time selection.");
            long asOf = System.currentTimeMillis();
            if (cases.observed && asOf >= cases.capturedAt && asOf - cases.capturedAt >= PolicyObservationCapture.RETENTION_MILLIS) {
                ConnectionGuard.policyObservationCaptureStatus();
                reply.accept(messages.getString("ops.policy-capture-expired")); return true;
            }
            if (cases.identitiesRedacted && (active.hasIdentityRules() || candidate.hasIdentityRules()))
                throw new IllegalArgumentException("Redacted observations cannot evaluate IP/UUID rules.");
            List<String> output = new ArrayList<>(); int changedOutcome = 0, changedFlags = 0, changedRules = 0;
            for (PolicyReplay.Case entry : cases.cases) {
                long caseTime = historical ? entry.observedAt : asOf;
                ConnectionPolicy.Evaluation old = entry.evaluate(active, caseTime), next = entry.evaluate(candidate, caseTime);
                if (!Objects.equals(old.denial, next.denial)) changedOutcome++;
                if (old.vpnFlag != next.vpnFlag || old.geoFlag != next.geoFlag) changedFlags++;
                if (!selected(old).equals(selected(next))) changedRules++;
                output.add(entry.id + ": " + outcome(old) + " -> " + outcome(next) + "; VPN=" + next.vpn.getStatus()
                        + " threshold=" + next.vpn.getPositiveThreshold() + " geo=" + next.geo.getReason()
                        + " flags=" + flags(next) + " rules=" + selected(old) + " -> " + selected(next)
                        + (cases.observed ? " observedAt=" + entry.observedAt + " evaluatedAt=" + caseTime : ""));
                if (cases.cases.size() == 1) {
                    for (com.github.gerolndnr.connectionguard.core.lookup.ProviderVote source : entry.sources(caseTime))
                        output.add("source=" + source.getProvider() + " status=" + source.getStatus() + " reason=" + source.getReason()
                                + " version=" + source.getSourceVersion() + " validUntil=" + source.getValidUntil());
                    for (EvidencePolicy.Decision trace : Arrays.asList(next.vpnRule, next.geoRule))
                        trace.getTrace().stream().limit(20).forEach(rule -> output.add("rule=" + rule.getRule().getId() + " scope=" + rule.getRule().getScope() + " match=" + rule.getMatch()));
                }
            }
            // Buffer the entire comparison before reporting success; malformed evidence produces no partial comparison.
            reply.accept(messages.text(cases.observed ? "ops.policy-observation-summary" : "ops.policy-summary", cases.cases.size(), changedOutcome, changedFlags, changedRules));
            reply.accept("asOf=" + java.time.Instant.ofEpochMilli(asOf) + " capturedAt=" + (cases.capturedAt == 0 ? "unavailable" : java.time.Instant.ofEpochMilli(cases.capturedAt))
                    + " ageMs=" + (cases.capturedAt == 0 || cases.capturedAt > asOf ? "unavailable" : asOf - cases.capturedAt)
                    + (cases.observed ? " replayTime=" + (historical ? "CAPTURED" : "NOW") + " identityRedacted=" + cases.identitiesRedacted : ""));
            reply.accept(messages.getString("ops.policy-limits")); output.forEach(reply);
        } catch (IOException | RuntimeException invalid) { reply.accept(messages.getString("ops.policy-rejected")); }
        return true;
    }
    private static boolean capture(String[] args, Predicate<String> permission, Consumer<String> reply, MessageCatalog messages) {
        if (args.length < 3 || args.length > 5) { reply.accept(messages.getString("ops.policy-capture-usage")); return true; }
        String operation = args[2].toLowerCase(Locale.ROOT);
        boolean write = Arrays.asList("start", "stop", "clear", "discard").contains(operation);
        if (write && !permission.test("connectionguard.command.policy.capture")) { reply.accept(com.github.gerolndnr.connectionguard.core.messages.Lines.denied(messages)); return true; }
        try {
            PolicyObservationCapture.View view;
            if (operation.equals("start")) {
                long duration;
                switch (args.length >= 4 ? args[3].toLowerCase(Locale.ROOT) : "15m") {
                    case "5m": duration = 300_000; break;
                    case "15m": duration = 900_000; break;
                    case "1h": duration = 3_600_000; break;
                    default: throw new IllegalArgumentException();
                }
                boolean identities = args.length == 5 && args[4].equalsIgnoreCase("identities");
                if (args.length == 5 && !(identities || args[4].equalsIgnoreCase("facts"))) throw new IllegalArgumentException();
                view = ConnectionGuard.startPolicyObservationCapture(duration, identities);
                if (identities) reply.accept(messages.getString("ops.policy-capture-sensitive"));
            } else if (operation.equals("status") && args.length == 3) {
                view = ConnectionGuard.policyObservationCaptureStatus();
            } else if (operation.equals("stop") && args.length == 3) {
                view = ConnectionGuard.stopPolicyObservationCapture();
                reply.accept(messages.text("ops.policy-capture-saved", view.samples, view.skippedIdentity, view.skippedUnsupported));
            } else if (operation.equals("clear") && args.length == 3) {
                boolean cleared = ConnectionGuard.clearPolicyObservations();
                reply.accept(messages.getString(cleared ? "ops.policy-capture-cleared" : "ops.policy-capture-empty")); return true;
            } else if (operation.equals("discard") && args.length == 3) {
                ConnectionGuard.discardPolicyObservationCapture();
                reply.accept(messages.getString("ops.policy-capture-discarded")); return true;
            } else { reply.accept(messages.getString("ops.policy-capture-usage")); return true; }
            reply.accept(messages.text("ops.policy-capture-status", view.state.name(), view.samples, view.savedSamples,
                    view.skippedIdentity, view.skippedUnsupported, view.sizeBytes, view.remainingMillis, view.saved ? "yes" : "no"));
            reply.accept("identityMode=" + (view.includeIdentity ? "IDENTITIES" : "FACTS") + " savedIdentityMode="
                    + (view.savedIncludesIdentity ? "IDENTITIES" : "FACTS") + " skippedBusy=" + view.skippedBusy);
            reply.accept(messages.getString("ops.policy-capture-limits"));
        } catch (IOException | RuntimeException invalid) {
            // This local-only command must not create a Cloud error-report event.
            reply.accept(messages.getString("ops.policy-capture-rejected"));
        }
        return true;
    }
    private static boolean versions(String[] args, Predicate<String> permission, Consumer<String> reply, MessageCatalog messages) {
        String operation = args[1].toLowerCase(Locale.ROOT);
        boolean write = Arrays.asList("activate", "rollback", "release").contains(operation);
        if (write && !permission.test("connectionguard.command.policy.activate")) { reply.accept(com.github.gerolndnr.connectionguard.core.messages.Lines.denied(messages)); return true; }
        try {
            if (operation.equals("inspect") && args.length == 3) {
                PolicyReplay.Snapshot candidate;
                try (InputStream input = open(args[2])) { candidate = PolicyReplay.readCandidate(input); }
                reply.accept("candidate=" + candidate.fingerprint() + " mode=" + (candidate.settings.observe ? "OBSERVE" : "ENFORCE") + " rules=" + candidate.rules.size());
            } else if (operation.equals("activate") && args.length == 5) {
                PolicyReplay.Snapshot candidate;
                try (InputStream input = open(args[2])) { candidate = PolicyReplay.readCandidate(input); }
                reply.accept("Policy committed: " + ConnectionGuard.activatePolicy(candidate, args[3], args[4]));
            } else if (operation.equals("rollback") && args.length == 4) {
                reply.accept("Policy committed: " + ConnectionGuard.rollbackPolicy(args[2], args[3]));
            } else if (operation.equals("release") && args.length == 3) {
                reply.accept("Policy committed: " + ConnectionGuard.releasePolicy(args[2]));
            } else if (!(operation.equals("status") || operation.equals("history")) || args.length != 2) {
                reply.accept(messages.getString("ops.policy-version-usage")); return true;
            }
            List<String> output = new ArrayList<>();
            synchronized (ConnectionGuard.class) {
                com.github.gerolndnr.connectionguard.core.rules.AccessRuleStore store = ConnectionGuard.getRuleStore();
                if (store == null) throw new IllegalStateException();
                PolicyReplay.Snapshot current = ConnectionGuard.policySnapshot();
                output.add("Policy owner=" + (store.locallyOwned() ? "LOCAL_VERSION" : "CONFIG") + " revision=" + store.revision()
                        + " mode=" + (current.settings.observe ? "OBSERVE" : "ENFORCE") + " rules=" + current.rules.size()
                        + " activeDecisions=" + ConnectionGuard.activePolicyDecisions());
                output.add("expected=" + ConnectionGuard.policyActivationToken() + " policy=" + current.fingerprint());
                if (operation.equals("history")) {
                    PolicyJournal journal = store.journal();
                    if (journal == null) output.add("No policy history. Native config and legacy rules apply.");
                    else for (PolicyJournal.Revision revision : journal.revisions)
                        output.add("revision=" + revision.id + " operation=" + revision.operation + " createdAt=" + revision.createdAt
                                + " mode=" + (revision.policy.settings.observe ? "OBSERVE" : "ENFORCE") + " rules=" + revision.policy.rules.size());
                }
            }
            output.forEach(reply);
        } catch (IOException | RuntimeException invalid) { reply.accept(messages.getString("ops.policy-version-rejected")); }
        return true;
    }
    private static boolean shadow(String[] args, Consumer<String> reply, MessageCatalog messages) {
        try {
            if (args.length == 3 && args[2].equalsIgnoreCase("stop")) ConnectionGuard.stopPolicyShadow();
            else if (args.length >= 4 && args.length <= 5 && args[2].equalsIgnoreCase("start")) {
                long duration;
                switch (args.length == 5 ? args[4] : "15m") {
                    case "5m": duration = 300_000; break;
                    case "15m": duration = 900_000; break;
                    case "1h": duration = 3_600_000; break;
                    default: throw new IllegalArgumentException();
                }
                PolicyReplay.Snapshot candidate;
                try (InputStream input = open(args[3])) { candidate = PolicyReplay.readCandidate(input); }
                ConnectionGuard.startPolicyShadow(candidate, duration);
            } else if (args.length != 3 || !args[2].equalsIgnoreCase("status")) {
                reply.accept(messages.getString("ops.policy-shadow-usage")); return true;
            }
            PolicyShadow.View view = ConnectionGuard.policyShadowStatus();
            reply.accept(messages.text("ops.policy-shadow-summary", view.state.name(), view.compared,
                    view.changedOutcomes, view.changedFlags, view.changedRules));
            reply.accept("base=" + view.baseId + " candidate=" + view.candidateId + " remainingMs=" + view.remainingMillis
                    + " pending=" + view.pending + " skippedBusy=" + view.skippedBusy + " errors=" + view.errors
                    + " unknownVpn=" + view.unknownVpn + " unknownGeo=" + view.unknownGeo
                    + " evaluationNanos=" + view.evaluationNanos + " maxEvaluationNanos=" + view.maxEvaluationNanos);
            reply.accept(messages.getString("ops.policy-shadow-limits"));
        } catch (IOException | RuntimeException invalid) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(invalid, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); reply.accept(messages.getString("ops.policy-rejected")); }
        return true;
    }
    private static InputStream open(String name) throws IOException {
        if (!name.matches("[A-Za-z0-9_-]{1,64}") || dataDirectory == null) throw new IOException();
        Path directory = dataDirectory.resolve("policy"), file = directory.resolve(name + ".json");
        if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        Path actualRoot = dataDirectory.toRealPath(), actualDirectory = directory.toRealPath();
        if (!actualDirectory.getParent().equals(actualRoot) || Files.size(file) > 262144) throw new IOException();
        return Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
    }
    private static String outcome(ConnectionPolicy.Evaluation value) { return value.denial == null ? "ALLOW" : "DENY(" + value.denial + ")"; }
    private static String flags(ConnectionPolicy.Evaluation value) { return "VPN:" + value.vpnFlag + ",GEO:" + value.geoFlag; }
    private static String selected(ConnectionPolicy.Evaluation value) {
        return "VPN:" + rule(value.vpnRule) + ",GEO:" + rule(value.geoRule);
    }
    private static String rule(EvidencePolicy.Decision rule) {
        return rule.getRule().map(value -> value.getId() + "/" + value.getEffect()).orElse(rule.isUnresolved() ? "unresolved" : "none");
    }
}
