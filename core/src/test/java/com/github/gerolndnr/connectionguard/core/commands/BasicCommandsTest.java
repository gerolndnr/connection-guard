package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.messages.Lines;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.function.Predicate;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(5)
class BasicCommandsTest {
    private static List<String> run(Predicate<String> permission, String... args) {
        List<String> replies = new ArrayList<>();
        OperationsCommands.handle(args, permission, replies::add, false);
        List<String> plain = new ArrayList<>();
        for (String reply : replies) plain.add(Lines.plain(reply));
        return plain;
    }
    private static Predicate<String> only(String... names) {
        Set<String> allowed = new HashSet<>();
        for (String name : names) allowed.add("connectionguard.command." + name);
        return allowed::contains;
    }

    @Test void helpShowsOnlyWhatThePlayerMayUseInGroups() {
        List<String> limited = run(only("help", "explain", "stats"));
        assertEquals("⛨ Connection Guard · Commands", limited.get(0));
        assertEquals("Check", limited.get(1));
        assertTrue(limited.get(2).startsWith("  /cg explain <player|IP|code>"));
        assertTrue(limited.get(3).startsWith("  /cg stats"));
        assertEquals("Only commands you may use are shown.", limited.get(4));
        assertEquals(5, limited.size());
        List<String> all = run(permission -> true, "help");
        for (String group : Arrays.asList("Check", "Rules", "Setup", "Maintenance")) assertTrue(all.contains(group), group);
        assertTrue(all.stream().anyMatch(line -> line.startsWith("  /cg clear <player|IP> · /cg clear all")));
        assertFalse(all.stream().anyMatch(line -> line.contains("/cg info")), "info is folded into explain");
    }
    @Test void withoutHelpPermissionTheReplyIsTheOnePermissionText() {
        assertEquals(Collections.singletonList("⛨ You don't have permission to use this command."), run(permission -> false));
        assertEquals(Collections.singletonList("⛨ You don't have permission to use this command."), run(permission -> false, "reload"));
    }
    @Test void typosGetASuggestionOnlyForPermittedCommands() {
        assertEquals(Collections.singletonList("⛨ /cg doctr doesn't exist. Did you mean /cg doctor?"), run(permission -> true, "doctr"));
        assertEquals(Collections.singletonList("⛨ /cg doctr doesn't exist. All commands: /cg help"), run(only("help"), "doctr"));
        assertEquals(Collections.singletonList("⛨ /cg xyzzy doesn't exist. All commands: /cg help"), run(permission -> true, "§kxyzzy"));
        assertEquals(2, BasicCommands.distance("relaod", "reload"));
        assertEquals(3, BasicCommands.distance("a", "providers"));
    }
    @Test void chatRepliesStartWithTheShieldConsoleRepliesDoNot() {
        List<String> chat = run(permission -> true, "help");
        assertTrue(chat.get(0).startsWith("⛨ "), chat.get(0));
        assertTrue(chat.stream().skip(1).noneMatch(line -> line.contains("⛨")));
        List<String> console = new ArrayList<>();
        OperationsCommands.handle(new String[]{"help"}, permission -> true, console::add, true);
        assertTrue(console.stream().noneMatch(line -> line.contains("⛨")), console.get(0));
    }
    @Test void clearWithoutTargetExplainsInsteadOfClearingEverything() {
        List<String> replies = run(permission -> true, "clear");
        assertEquals(1, replies.size());
        assertTrue(replies.get(0).contains("/cg clear all"));
    }
    @Test void explainAndInfoWithoutTargetShowUsage() {
        assertEquals(run(permission -> true, "explain"), run(permission -> true, "info"));
        assertTrue(run(permission -> true, "explain").get(0).contains("/cg explain"));
    }
    @Test void suggestionsFollowPermissionsAndArguments() {
        Collection<String> online = Arrays.asList("Steve", "Alex");
        Collection<String> ids = Collections.singletonList("8667ba71-b85a-4004-af54-457a9734eed7");
        List<String> names = OperationsCommands.suggest(new String[]{""}, permission -> true, online, ids);
        assertTrue(names.containsAll(Arrays.asList("explain", "doctor", "clear", "help")));
        assertFalse(names.contains("info"));
        assertEquals(Collections.singletonList("stats"), OperationsCommands.suggest(new String[]{"st"}, only("stats", "explain"), online, ids));
        assertTrue(OperationsCommands.suggest(new String[]{"stats"}, permission -> false, online, ids).isEmpty());
        assertEquals(Arrays.asList("all", "Alex"), OperationsCommands.suggest(new String[]{"clear", "a"}, permission -> true, online, ids));
        assertEquals(Collections.singletonList("full"), OperationsCommands.suggest(new String[]{"doctor", ""}, permission -> true, online, ids));
        assertEquals(Arrays.asList("add", "list", "remove"), OperationsCommands.suggest(new String[]{"deny", ""}, permission -> true, online, ids));
        assertEquals(Arrays.asList("vpn", "geo", "all"), OperationsCommands.suggest(new String[]{"allow", "add", "asn:15169", ""}, permission -> true, online, ids));
        assertTrue(OperationsCommands.suggest(new String[]{"allow", "add", "asn:15169", "vpn", ""}, permission -> true, online, ids).contains("7d"));
        assertTrue(OperationsCommands.suggest(new String[]{"deny", ""}, only("allow"), online, ids).isEmpty());
    }
    @Test void ruleTargetSuggestionsAreOnlyFormsTheRuleAccepts() {
        Collection<String> online = Arrays.asList("Steve", "Alex");
        Collection<String> ids = Collections.singletonList("8667ba71-b85a-4004-af54-457a9734eed7");
        for (String rule : Arrays.asList("allow", "deny", "exempt")) {
            List<String> targets = OperationsCommands.suggest(new String[]{rule, "add", ""}, permission -> true, online, ids);
            assertEquals(Arrays.asList("asn:", "isp:", "operator:", "country:", "type:", "risk:", "confidence:", "8667ba71-b85a-4004-af54-457a9734eed7"), targets);
            assertFalse(targets.contains("Steve"));
        }
        assertTrue(OperationsCommands.suggest(new String[]{"allow", "add", "s"}, permission -> true, online, ids).isEmpty());
        assertEquals(Arrays.asList("country:", "confidence:"), OperationsCommands.suggest(new String[]{"deny", "add", "co"}, permission -> true, online, ids));
        assertEquals(Collections.singletonList("country:"), OperationsCommands.suggest(new String[]{"deny", "add", "cou"}, permission -> true, online, ids));
        assertEquals(Collections.singletonList("8667ba71-b85a-4004-af54-457a9734eed7"), OperationsCommands.suggest(new String[]{"exempt", "add", "86"}, permission -> true, online, ids));
        List<String> types = OperationsCommands.suggest(new String[]{"deny", "add", "type:"}, permission -> true, online, ids);
        assertEquals(Arrays.asList("type:vpn", "type:proxy", "type:tor", "type:relay", "type:hosting"), types);
        assertEquals(Collections.singletonList("type:tor"), OperationsCommands.suggest(new String[]{"deny", "add", "TYPE:T"}, permission -> true, online, ids));
        // Every suggestion that is a whole target must pass the rule's own validation.
        for (String target : types) new com.github.gerolndnr.connectionguard.core.rules.AccessRule("t", com.github.gerolndnr.connectionguard.core.rules.AccessRule.Effect.DENY,
                com.github.gerolndnr.connectionguard.core.rules.AccessRule.Scope.ALL, target, 0, "test");
        new com.github.gerolndnr.connectionguard.core.rules.AccessRule("t", com.github.gerolndnr.connectionguard.core.rules.AccessRule.Effect.ALLOW,
                com.github.gerolndnr.connectionguard.core.rules.AccessRule.Scope.ALL, ids.iterator().next(), 0, "test");
    }
}
