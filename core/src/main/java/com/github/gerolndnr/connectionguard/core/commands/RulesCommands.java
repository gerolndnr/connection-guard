package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.rules.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import com.github.gerolndnr.connectionguard.core.messages.Lines;

/** Persistent administrator changes are explicit, scoped and atomic; no player-name resolution. */
public final class RulesCommands {
    public static final List<String> NAMES = Arrays.asList("allow", "deny", "exempt");
    private RulesCommands() { }
    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply) {
        final com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages = ConnectionGuard.getMessages();
        if (args.length == 0 || !NAMES.contains(args[0].toLowerCase(Locale.ROOT))) return false;
        String name = args[0].toLowerCase(Locale.ROOT);
        if (!permission.test("connectionguard.command." + name)) { reply.accept(Lines.denied(messages)); return true; }
        AccessRuleStore store = ConnectionGuard.getRuleStore();
        if (store == null) { reply.accept(messages.getString("ops.rules-unavailable")); return true; }
        AccessRule.Effect effect = name.equals("allow") ? AccessRule.Effect.ALLOW : name.equals("deny") ? AccessRule.Effect.DENY : AccessRule.Effect.EXEMPT;
        if (args.length == 2 && args[1].equalsIgnoreCase("list")) {
            long now = System.currentTimeMillis();
            List<AccessRule> active = new ArrayList<>();
            for (AccessRule rule : store.snapshot()) if (rule.getEffect() == effect && (rule.getExpiresAt() == 0 || rule.getExpiresAt() > now)) active.add(rule);
            if (active.isEmpty()) { reply.accept(messages.text("rules.list-empty", name)); return true; }
            reply.accept(Lines.title(messages, messages.text("rules.list-title-" + name, active.size())));
            for (AccessRule rule : active.subList(0, Math.min(20, active.size())))
                reply.accept("  " + Lines.TEXT + display(rule.getTarget()) + Lines.MUTED + " · " + scope(messages, rule.getScope())
                        + " · " + Lines.until(messages, rule.getExpiresAt(), now) + " · " + Lines.TEXT + Lines.clean(rule.getReason()));
            if (active.size() > 20) reply.accept("  " + Lines.MUTED + messages.text("rules.list-more", active.size() - 20));
            reply.accept("  " + Lines.MUTED + messages.text("rules.list-remove", name));
            return true;
        }
        if (args.length >= 3 && args[1].equalsIgnoreCase("remove")) {
            String wanted = String.join(" ", Arrays.copyOfRange(args, 2, args.length)).replace("\"", "");
            List<AccessRule> matching = new ArrayList<>();
            for (AccessRule rule : store.snapshot())
                if (rule.getEffect() == effect && (rule.getId().equals(wanted) || sameTarget(rule.getTarget(), wanted))) matching.add(rule);
            if (matching.isEmpty()) { reply.accept(messages.text("ops.rules-missing", name, Lines.clean(wanted))); return true; }
            ConnectionGuard.getLookupRuntime().submit(() -> {
                int removed = 0;
                try { for (AccessRule rule : matching) if (store.remove(rule.getId())) removed++; }
                catch (java.io.IOException failure) { writeFailed(failure); throw new IllegalStateException("Rule removal failed."); }
                return removed;
            }).thenAccept(removed -> reply.accept(removed == 0 ? messages.getString("ops.rule-absent")
                    : removed == 1 ? messages.text("rules.removed-one", effectName(messages, effect), display(matching.get(0).getTarget()))
                    : messages.text("rules.removed-many", removed, effectName(messages, effect), Lines.clean(wanted))))
                    .exceptionally(error -> { reply.accept(messages.getString("ops.rule-remove-failed")); return null; }); return true;
        }
        if (args.length >= 5 && args[1].equalsIgnoreCase("add")) {
            final AccessRule.Scope scope; final long expiry; final String reason; final String target;
            try {
                int boundary = -1;
                for (int i = 3; i < args.length - 1; i++) {
                    if (args[i].matches("(?i)vpn|geo|all") && (args[i+1].equalsIgnoreCase("permanent") || args[i+1].matches("[1-9][0-9]{0,5}[smhd]"))) { boundary = i; break; }
                }
                if (boundary < 0) throw new IllegalArgumentException("Missing scope/duration.");
                scope = AccessRule.Scope.valueOf(args[boundary].toUpperCase(Locale.ROOT)); expiry = expiry(args[boundary+1]);
                String raw = String.join(" ", Arrays.copyOfRange(args, 2, boundary));
                target = raw.startsWith("\"") && raw.endsWith("\"") ? raw.substring(1, raw.length()-1) : raw;
                // The reason is optional; without one the rule says so in the server's language.
                String typed = String.join(" ", Arrays.copyOfRange(args, boundary+2, args.length)).trim();
                reason = typed.isEmpty() ? messages.getString("rules.no-reason") : typed;
                // Validate before scheduling any write.
                new AccessRule("validation", effect, scope, target, expiry, reason);
            } catch (IllegalArgumentException | ArithmeticException invalid) { reply.accept(messages.getString("ops.rule-invalid")); return true; }
            ConnectionGuard.getLookupRuntime().submit(() -> {
                try { return store.add(effect, scope, target, expiry, reason); }
                catch (java.io.IOException failure) { writeFailed(failure); throw new IllegalStateException("Rule write failed."); }
            }).thenAccept(rule -> {
                long now = System.currentTimeMillis();
                reply.accept(messages.text("rules.added-" + name, display(rule.getTarget()), scope(messages, rule.getScope()), Lines.until(messages, rule.getExpiresAt(), now)));
                reply.accept("  " + Lines.MUTED + messages.text("rules.undo", name, display(rule.getTarget())));
            }).exceptionally(error -> { reply.accept(messages.getString("ops.rule-write-failed")); return null; }); return true;
        }
        reply.accept(messages.text("ops.rule-usage", name));
        reply.accept("  " + Lines.MUTED + messages.text("ops.rule-usage-tail", name));
        return true;
    }

    /** "deny rule for 127.0.0.0/8 (all checks, permanently): reason", for /cg explain. */
    static String describe(com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages, AccessRule rule, long now) {
        return messages.text("rules.describe", effectName(messages, rule.getEffect()), display(rule.getTarget()), scope(messages, rule.getScope()),
                Lines.until(messages, rule.getExpiresAt(), now), Lines.clean(rule.getReason()));
    }

    private static String effectName(com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages, AccessRule.Effect effect) {
        return messages.getString("rules.effect-" + effect.name().toLowerCase(Locale.ROOT));
    }

    private static String scope(com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages, AccessRule.Scope scope) {
        return messages.getString("rules.scope-" + scope.name().toLowerCase(Locale.ROOT));
    }

    /** Same address or range, ignoring case and IPv6 spelling; other selectors compare as text. */
    static boolean sameTarget(String rule, String wanted) {
        if (rule.equalsIgnoreCase(wanted)) return true;
        try { return com.github.gerolndnr.connectionguard.core.identity.Exemptions.normalize(display(rule)).equals(com.github.gerolndnr.connectionguard.core.identity.Exemptions.normalize(display(wanted))); }
        catch (IllegalArgumentException notAddress) { return false; }
    }
    /** A rule target as operators typed it: one address without its /32 or /128; ranges and other targets unchanged. */
    static String display(String target) {
        String clean = Lines.clean(target);
        if (clean.endsWith("/32") && clean.indexOf(':') < 0) return clean.substring(0, clean.length() - 3);
        if (clean.endsWith("/128") && clean.indexOf(':') >= 0) return clean.substring(0, clean.length() - 4);
        return clean;
    }
    /** A hand-edited rules file is the operator's change, answered by the reply; only real write failures are reports. */
    private static void writeFailed(java.io.IOException failure) {
        if (!(failure instanceof AccessRuleStore.ChangedOnDisk)) com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND);
    }
    static long expiry(String text) {
        if (text.equalsIgnoreCase("permanent")) return 0;
        if (!text.matches("[1-9][0-9]{0,5}[smhd]")) throw new IllegalArgumentException("Invalid duration.");
        long count = Long.parseLong(text.substring(0, text.length() - 1));
        char unit = text.charAt(text.length() - 1);
        long milliseconds = Math.multiplyExact(count, unit == 's' ? 1000L : unit == 'm' ? 60000L : unit == 'h' ? 3600000L : 86400000L);
        if (milliseconds > 31536000000L) throw new IllegalArgumentException("Duration exceeds one year.");
        return Math.addExact(System.currentTimeMillis(), milliseconds);
    }
}
