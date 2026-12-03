package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Reason;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RecentDecisionsTest {
    @TempDir Path directory;
    @BeforeEach @AfterEach void forget() { RecentDecisions.reset(); }

    private static RecentDecision refuse(long at, String name, String ip) {
        return RecentDecisions.record(at, name, ip, Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED, RecentDecision.Kind.VPN, "Fixture VPN", null);
    }

    @Test void codesAreFourUnambiguousCharactersAndResolveCaseInsensitively() {
        long now = System.currentTimeMillis();
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            RecentDecision decision = refuse(now, "Player" + i, "192.0.2." + (i % 250));
            assertTrue(decision.code.matches("[A-HJKMNP-Z2-9]{4}"), decision.code);
            assertTrue(RecentDecisions.looksLikeCode(decision.code));
            codes.add(decision.code);
        }
        assertEquals(500, codes.size());
        String code = codes.iterator().next();
        assertTrue(RecentDecisions.byCode(code.toLowerCase(Locale.ROOT)).isPresent());
        assertFalse(RecentDecisions.looksLikeCode("AB1C"));
        assertFalse(RecentDecisions.looksLikeCode("ABCDE"));
        assertFalse(RecentDecisions.looksLikeCode(null));
    }
    @Test void latestFindsTheNewestDecisionByNameOrAddress() {
        long now = System.currentTimeMillis();
        refuse(now - 2000, "Steve", "192.0.2.1");
        RecentDecision newer = refuse(now - 1000, "Steve", "192.0.2.2");
        assertEquals(newer.code, RecentDecisions.latest("steve").get().code);
        assertEquals("192.0.2.1", RecentDecisions.latest("192.0.2.1").get().ip);
        assertFalse(RecentDecisions.latest("Alex").isPresent());
        assertEquals(2, RecentDecisions.lastDay().size());
    }
    @Test void entriesOlderThanADayAreGone() {
        long now = System.currentTimeMillis();
        RecentDecision old = refuse(now - RecentDecisions.KEEP_MILLIS - 1000, "Old", "192.0.2.9");
        RecentDecision fresh = refuse(now, "Fresh", "192.0.2.10");
        assertFalse(RecentDecisions.byCode(old.code).isPresent());
        assertTrue(RecentDecisions.byCode(fresh.code).isPresent());
        assertEquals(1, RecentDecisions.lastDay().size());
    }
    @Test void codesSurviveARestartAndTheFileIsPrivate() throws Exception {
        RecentDecision before = refuse(System.currentTimeMillis(), "Steve", "192.0.2.1");
        RecentDecisions.open(directory);
        RecentDecision after = RecentDecisions.record(System.currentTimeMillis(), null, "198.51.100.4", Reason.GEO_FLAG,
                RecentDecision.Outcome.WOULD_REFUSE, null, null, "DE");
        RecentDecisions.close();
        Path file = directory.resolve(RecentDecisions.FILE);
        assertTrue(Files.exists(file));
        try { assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file))); }
        catch (UnsupportedOperationException notPosix) { /* Windows */ }
        RecentDecisions.reset();
        assertFalse(RecentDecisions.byCode(before.code).isPresent());
        RecentDecisions.open(directory);
        assertEquals("Steve", RecentDecisions.byCode(before.code).get().name);
        RecentDecision restored = RecentDecisions.byCode(after.code).get();
        assertNull(restored.name); assertEquals("DE", restored.country); assertEquals(RecentDecision.Outcome.WOULD_REFUSE, restored.outcome);
    }
    @Test void aDamagedFileStartsAnEmptyDayAndBadEntriesAreSkipped() throws Exception {
        long now = System.currentTimeMillis();
        String json = "{\"version\":1,\"decisions\":[{\"code\":\"ABCD\",\"at\":" + now + ",\"ip\":\"192.0.2.1\",\"reason\":\"VPN_FLAG\",\"outcome\":\"REFUSED\"},"
                + "{\"code\":\"NOPE1\",\"at\":" + now + ",\"ip\":\"192.0.2.2\",\"reason\":\"VPN_FLAG\",\"outcome\":\"REFUSED\"},"
                + "{\"code\":\"EFGH\",\"at\":" + now + ",\"ip\":\"192.0.2.3\",\"reason\":\"NOT_A_REASON\",\"outcome\":\"REFUSED\"}]}";
        Files.write(directory.resolve(RecentDecisions.FILE), json.getBytes(StandardCharsets.UTF_8));
        RecentDecisions.open(directory);
        assertTrue(RecentDecisions.byCode("ABCD").isPresent());
        assertEquals(1, RecentDecisions.lastDay().size());
        RecentDecisions.reset();
        Files.write(directory.resolve(RecentDecisions.FILE), "{not json".getBytes(StandardCharsets.UTF_8));
        RecentDecisions.open(directory);
        assertTrue(RecentDecisions.lastDay().isEmpty());
    }
}
