package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.lookup.LookupSettings;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(5)
class RulesCommandsTest {
    @TempDir Path directory;
    @BeforeEach void setup() { ConnectionGuard.configureLookup(LookupSettings.defaults()); ConnectionGuard.initializeRules(directory); }
    @Test void deniedPermissionCannotWriteOrReadRules() {
        List<String> messages = new ArrayList<>();
        assertTrue(RulesCommands.handle(new String[]{"deny", "add", "192.0.2.1", "all", "1h", "Fixture"}, permission -> false, messages::add));
        assertEquals(1, messages.size()); assertTrue(messages.get(0).contains("permission"));
        assertTrue(ConnectionGuard.getRuleStore().snapshot().isEmpty());
        assertFalse(java.nio.file.Files.exists(directory.resolve("access-rules.json")));
    }
    @Test void oneWordReasonIsAcceptedAndPersistedAsynchronously() throws Exception {
        CountDownLatch reply = new CountDownLatch(1);
        RulesCommands.handle(new String[]{"allow", "add", "192.0.2.1", "vpn", "15m", "Fixture"}, permission -> true, text -> reply.countDown());
        assertTrue(reply.await(2, TimeUnit.SECONDS));
        assertEquals(1, ConnectionGuard.getRuleStore().snapshot().size());
        assertEquals("Fixture", ConnectionGuard.getRuleStore().snapshot().get(0).getReason());
        assertTrue(ConnectionGuard.getRuleStore().snapshot().get(0).getExpiresAt() > System.currentTimeMillis());
    }
    @Test void invalidTargetsAndDurationsDoNotCreateFiles() {
        List<String> replies = new ArrayList<>();
        RulesCommands.handle(new String[]{"exempt", "add", "Admin", "all", "1h", "Fixture"}, permission -> true, replies::add);
        RulesCommands.handle(new String[]{"exempt", "add", "192.0.2.1", "all", "999999d", "Fixture"}, permission -> true, replies::add);
        assertEquals(2, replies.size()); assertTrue(ConnectionGuard.getRuleStore().snapshot().isEmpty());
        assertFalse(java.nio.file.Files.exists(directory.resolve("access-rules.json")));
    }
    @Test void multiwordOperatorTargetIsNotConfusedWithScopeOrReason() throws Exception {
        CountDownLatch reply = new CountDownLatch(1);
        RulesCommands.handle(new String[]{"deny", "add", "operator:Fixture", "VPN", "Company", "vpn", "15m", "Synthetic", "rule"}, permission -> true, text -> reply.countDown());
        assertTrue(reply.await(2, TimeUnit.SECONDS));
        assertEquals("operator:Fixture VPN Company", ConnectionGuard.getRuleStore().snapshot().get(0).getTarget());
        assertEquals("Synthetic rule", ConnectionGuard.getRuleStore().snapshot().get(0).getReason());
    }
    @Test void theReasonIsOptional() throws Exception {
        CountDownLatch stored = new CountDownLatch(4);
        List<String> replies = Collections.synchronizedList(new ArrayList<>());
        RulesCommands.handle(new String[]{"allow", "add", "192.0.2.7", "vpn", "7d"}, permission -> true, text -> { replies.add(text); stored.countDown(); });
        // The staff line's Allow button suggests the command with a trailing space; sent as is, that is an empty word.
        RulesCommands.handle(new String[]{"allow", "add", "192.0.2.8", "vpn", "7d", ""}, permission -> true, text -> { replies.add(text); stored.countDown(); });
        assertTrue(stored.await(2, TimeUnit.SECONDS), replies.toString());
        assertTrue(replies.stream().anyMatch(text -> text.startsWith("Allowed 192.0.2.7")), replies.toString());
        assertEquals(2, ConnectionGuard.getRuleStore().snapshot().size());
        for (com.github.gerolndnr.connectionguard.core.rules.AccessRule rule : ConnectionGuard.getRuleStore().snapshot())
            assertEquals("no reason given", rule.getReason());
        List<String> usage = new ArrayList<>();
        RulesCommands.handle(new String[]{"allow", "add", "192.0.2.9", "vpn"}, permission -> true, usage::add);
        assertTrue(usage.get(0).contains("<time> [reason]"), usage.toString());
    }
    @Test void anAddressRuleIsShownAndRemovedByTheAddressAsTyped() throws Exception {
        List<String> added = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch stored = new CountDownLatch(2);
        RulesCommands.handle(new String[]{"deny", "add", "198.51.100.1", "all", "permanent", "Fixture"}, permission -> true, text -> { added.add(text); stored.countDown(); });
        assertTrue(stored.await(2, TimeUnit.SECONDS));
        assertEquals("198.51.100.1/32", ConnectionGuard.getRuleStore().snapshot().get(0).getTarget());
        assertTrue(added.get(0).startsWith("Refusing 198.51.100.1 from now on"), added.get(0));
        assertTrue(com.github.gerolndnr.connectionguard.core.messages.Lines.plain(added.get(1)).trim().equals("Undo: /cg deny remove 198.51.100.1"), added.get(1));
        List<String> listed = new ArrayList<>();
        RulesCommands.handle(new String[]{"deny", "list"}, permission -> true, listed::add);
        assertFalse(String.join("\n", listed).contains("/32"));
        CountDownLatch removed = new CountDownLatch(1); List<String> reply = new ArrayList<>();
        RulesCommands.handle(new String[]{"deny", "remove", "198.51.100.1"}, permission -> true, text -> { reply.add(text); removed.countDown(); });
        assertTrue(removed.await(2, TimeUnit.SECONDS));
        assertEquals("Removed the deny rule for 198.51.100.1.", reply.get(0));
        assertTrue(ConnectionGuard.getRuleStore().snapshot().isEmpty());
        List<String> missing = new ArrayList<>();
        RulesCommands.handle(new String[]{"deny", "remove", "198.51.100.1"}, permission -> true, missing::add);
        assertEquals(Collections.singletonList("No deny rule matches 198.51.100.1."), missing);
    }
    @Test void displayDropsOnlyTheSingleAddressPrefix() {
        assertEquals("192.0.2.1", RulesCommands.display("192.0.2.1/32"));
        assertEquals("192.0.2.0/24", RulesCommands.display("192.0.2.0/24"));
        assertEquals("2001:db8::1", RulesCommands.display("2001:db8::1/128"));
        assertEquals("operator:Fixture VPN", RulesCommands.display("operator:Fixture VPN"));
        assertTrue(RulesCommands.sameTarget("192.0.2.1/32", "192.0.2.1"));
        assertFalse(RulesCommands.sameTarget("192.0.2.0/24", "192.0.2.1"));
    }
}
