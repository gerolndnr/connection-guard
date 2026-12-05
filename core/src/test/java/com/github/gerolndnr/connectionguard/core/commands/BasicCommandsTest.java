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
        List<String> names = OperationsCommands.suggest(new String[]{""}, permission -> true, online);
        assertTrue(names.containsAll(Arrays.asList("explain", "doctor", "clear", "help")));
        assertFalse(names.contains("info"));
        assertEquals(Collections.singletonList("stats"), OperationsCommands.suggest(new String[]{"st"}, only("stats", "explain"), online));
        assertTrue(OperationsCommands.suggest(new String[]{"stats"}, permission -> false, online).isEmpty());
        assertEquals(Arrays.asList("all", "Alex"), OperationsCommands.suggest(new String[]{"clear", "a"}, permission -> true, online));
        assertEquals(Collections.singletonList("full"), OperationsCommands.suggest(new String[]{"doctor", ""}, permission -> true, online));
        assertEquals(Arrays.asList("add", "list", "remove"), OperationsCommands.suggest(new String[]{"deny", ""}, permission -> true, online));
        assertEquals(Collections.singletonList("Steve"), OperationsCommands.suggest(new String[]{"allow", "add", "s"}, permission -> true, online));
        assertEquals(Arrays.asList("vpn", "geo", "all"), OperationsCommands.suggest(new String[]{"allow", "add", "Steve", ""}, permission -> true, online));
        assertTrue(OperationsCommands.suggest(new String[]{"allow", "add", "Steve", "vpn", ""}, permission -> true, online).contains("7d"));
        assertTrue(OperationsCommands.suggest(new String[]{"deny", ""}, only("allow"), online).isEmpty());
    }
}
