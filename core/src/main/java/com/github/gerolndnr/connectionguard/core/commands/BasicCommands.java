package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.identity.Exemptions;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.notice.RecentDecision;
import com.github.gerolndnr.connectionguard.core.notice.RecentDecisions;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** /cg, help, reload, clear and unknown commands on every platform; the platform only finds online players and reloads. */
public final class BasicCommands {
    /** What only the platform can do. */
    public interface Platform {
        /** An online player by name or UUID, read on the right thread; empty when nobody matches. Never DNS. */
        CompletableFuture<Optional<Target>> player(String nameOrUuid);
        /** Reloads config.yml and the messages; throws when the new settings are refused. */
        void reload() throws Exception;
    }

    /** Whom a command is about: an address, how to name it, and the recent decision it came from, if any. */
    public static final class Target {
        public final String ip, display;
        public final RecentDecision decision;
        public Target(String ip, String display) { this(ip, display, null); }
        Target(String ip, String display, RecentDecision decision) { this.ip = ip; this.display = display; this.decision = decision; }
        /** "Steve (203.0.113.7)" or the address. */
        public String who() { return display == null || display.equals(ip) ? ip : Lines.clean(display) + " (" + ip + ")"; }
    }

    static final List<String> NAMES = Arrays.asList("help", "reload", "clear", "info");
    private static volatile Platform platform;
    private BasicCommands() { }

    public static void platform(Platform selected) { platform = selected; }

    /** Everything OperationsCommands did not take, including /cg alone and unknown subcommands. Always handles. */
    static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply, boolean console) {
        MessageCatalog messages = ConnectionGuard.getMessages();
        String name = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        if (!NAMES.contains(name)) { unknown(args[0], permission, reply, messages); return true; }
        if (!permission.test("connectionguard.command." + name)) { reply.accept(Lines.denied(messages)); return true; }
        switch (name) {
            case "help": help(permission, reply, console, messages); return true;
            case "reload": reload(reply, messages); return true;
            case "clear": clear(args, reply, messages); return true;
            default:
                // /cg info is the older name of /cg explain.
                if (args.length != 2) { reply.accept(Lines.legacy(messages.getString("ops.explain-usage"))); return true; }
                ExplainCommand.explain(args[1], reply, console); return true;
        }
    }

    /** Finds whom a command means: a code from a kick screen, an address, an online player, or a recently refused name. */
    static CompletableFuture<Optional<Target>> target(String entry) {
        if (RecentDecisions.looksLikeCode(entry)) {
            Optional<RecentDecision> decision = RecentDecisions.byCode(entry);
            if (decision.isPresent()) return CompletableFuture.completedFuture(Optional.of(of(decision.get())));
        }
        try {
            String literal = Exemptions.normalize(entry);
            return CompletableFuture.completedFuture(Optional.of(new Target(literal, literal)));
        } catch (IllegalArgumentException notLiteral) { /* a player name, a UUID or a refused name */ }
        Platform selected = platform;
        CompletableFuture<Optional<Target>> online = selected == null ? CompletableFuture.completedFuture(Optional.empty()) : selected.player(entry);
        return online.thenApply(found -> found.isPresent() ? found : RecentDecisions.latest(entry).map(BasicCommands::of));
    }

    private static Target of(RecentDecision decision) {
        return new Target(decision.ip, decision.name == null ? decision.ip : decision.name, decision);
    }

    private static void help(Predicate<String> permission, Consumer<String> reply, boolean console, MessageCatalog messages) {
        reply.accept(Lines.title(messages, messages.getString("help.title")));
        String[][] entries = {
            {"#check"},
            {"explain", "/cg explain <player|IP|code>", "help.explain"},
            {"doctor", "/cg doctor", "help.doctor"},
            {"providers", "/cg providers", "help.providers"},
            {"stats", "/cg stats", "help.stats"},
            {"player", "/cg player <player>", "help.player"},
            {"#rules"},
            {"allow", "/cg allow add <target> <vpn|geo|all> <time> <reason>", "help.allow"},
            {"deny", "/cg deny add <target> <vpn|geo|all> <time> <reason>", "help.deny"},
            {"exempt", "/cg exempt add <target> <vpn|geo|all> <time> <reason>", "help.exempt"},
            {"allow|deny|exempt", "/cg allow list · /cg allow remove <target>", "help.rules"},
            {"#setup"},
            {"cloud", "/cg cloud status|link|sync|settings", "help.cloud"},
            {"local", "/cg local status", "help.local"},
            {"policy", "/cg policy status|test", "help.policy"},
            {"profile", "/cg profile list", "help.profile"},
            {"migrate", "/cg migrate preview <plugin>", "help.migrate"},
            {"#maintenance"},
            {"update", "/cg update", "help.update"},
            {"reload", "/cg reload", "help.reload"},
            {"clear", "/cg clear <player|IP> · /cg clear all", "help.clear"},
        };
        String group = null;
        for (String[] entry : entries) {
            if (entry.length == 1) { group = entry[0].substring(1); continue; }
            boolean allowed = false;
            for (String name : entry[0].split("\\|")) allowed |= permission.test("connectionguard.command." + name);
            if (!allowed) continue;
            if (group != null) { reply.accept(Lines.STRONG + messages.getString("help.group-" + group)); group = null; }
            reply.accept("  " + Lines.COMMAND + entry[1] + Lines.MUTED + "  " + messages.getString(entry[2]));
        }
        reply.accept(Lines.MUTED + messages.getString("help.footer"));
    }

    private static void reload(Consumer<String> reply, MessageCatalog messages) {
        Platform selected = platform;
        try {
            if (selected == null) throw new IllegalStateException("Connection Guard is still starting.");
            selected.reload();
        } catch (Exception rejected) {
            MessageCatalog current = ConnectionGuard.getMessages();
            reply.accept(Lines.legacy(current.getString("command.reload-rejected")));
            String reason = com.github.gerolndnr.connectionguard.core.config.ReloadFailures.reason(rejected, current);
            if (reason != null) reply.accept("  " + Lines.MUTED + Lines.clean(reason));
            return;
        }
        reply.accept(Lines.legacy(ConnectionGuard.getMessages().getString("command.config-reload")));
    }

    private static void clear(String[] args, Consumer<String> reply, MessageCatalog messages) {
        if (args.length != 2) { reply.accept(Lines.legacy(messages.getString("command.clear-usage"))); return; }
        if (args[1].equalsIgnoreCase("all")) {
            ConnectionGuard.getCacheProvider().removeAllVpnResults().thenCombine(ConnectionGuard.getCacheProvider().removeAllGeoResults(), (vpn, geo) -> {
                reply.accept(Lines.legacy(messages.getString(Boolean.TRUE.equals(vpn) && Boolean.TRUE.equals(geo) ? "command.clear.clear-all" : "command.clear-unavailable")));
                return null;
            }).exceptionally(error -> { reply.accept(Lines.legacy(messages.getString("command.clear-unavailable"))); return null; });
            return;
        }
        target(args[1]).thenCompose(found -> {
            if (!found.isPresent()) { reply.accept(Lines.legacy(messages.text("command.target-invalid", Lines.clean(args[1])))); return CompletableFuture.completedFuture(null); }
            Target target = found.get();
            return ConnectionGuard.getCacheProvider().removeGeoResult(target.ip).thenCombine(ConnectionGuard.getCacheProvider().removeVpnResult(target.ip), (geo, vpn) -> {
                reply.accept(Boolean.TRUE.equals(geo) && Boolean.TRUE.equals(vpn)
                        ? Lines.legacy(messages.getString("command.clear.clear-specific").replace("%ENTRY%", target.who()))
                        : Lines.legacy(messages.getString("command.clear-unavailable")));
                return null;
            });
        }).exceptionally(error -> { reply.accept(Lines.legacy(messages.getString("command.clear-unavailable"))); return null; });
    }

    private static void unknown(String typed, Predicate<String> permission, Consumer<String> reply, MessageCatalog messages) {
        String clean = Lines.clean(typed);
        String best = null; int distance = 3;
        List<String> names = new ArrayList<>(OperationsCommands.NAMES); names.addAll(NAMES);
        for (String name : names) {
            if (!permission.test("connectionguard.command." + name)) continue;
            int d = distance(clean.toLowerCase(Locale.ROOT), name);
            if (d < distance) { distance = d; best = name; }
        }
        reply.accept(Lines.legacy(best == null ? messages.text("command.unknown-subcommand", clean) : messages.text("command.did-you-mean", clean, best)));
    }

    /** Edit distance, capped: short typos only. */
    static int distance(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 2) return 3;
        int[] previous = new int[b.length() + 1], current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++)
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] swap = previous; previous = current; current = swap;
        }
        return previous[b.length()];
    }
}
