package com.github.gerolndnr.connectionguard.core.lookup;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProviderHealthRecoveryTest {
    @Test void timeoutsPauseAtTheFailureThresholdAndLateSuccessCannotReopen() {
        ProviderHealth h = new ProviderHealth(); long now = System.currentTimeMillis();
        assertEquals(FailureReason.NONE, h.reserve(now));
        // Since 0.6.2 one slow answer no longer pauses the source; three in a row (the default) do.
        h.record(FailureReason.TIMEOUT, new LookupException(FailureReason.TIMEOUT), LookupSettings.defaults());
        h.record(FailureReason.TIMEOUT, new LookupException(FailureReason.TIMEOUT), LookupSettings.defaults());
        assertEquals(FailureReason.NONE, h.reserve(now + 50));
        h.record(FailureReason.TIMEOUT, new LookupException(FailureReason.TIMEOUT), LookupSettings.defaults());
        assertEquals(FailureReason.CIRCUIT_OPEN, h.reserve(now + 100));
        h.record(FailureReason.NONE, null, LookupSettings.defaults()); // An already-running request finishes late.
        assertEquals(FailureReason.CIRCUIT_OPEN, h.reserve(now + 200));
        assertEquals(FailureReason.TIMEOUT, h.snapshot().lastReason);
        assertEquals(FailureReason.NONE, h.reserve(System.currentTimeMillis() + 31000));
        assertEquals(FailureReason.CIRCUIT_OPEN, h.reserve(System.currentTimeMillis() + 31000));
    }
    @Test void configuredPauseHasOneHalfOpenProbeWithoutHiddenShortening() {
        ProviderHealth h = new ProviderHealth(); LookupSettings settings = new LookupSettings(5000, 1000, 8, 64, 128, 1, 30000);
        long now = System.currentTimeMillis(); assertEquals(FailureReason.NONE, h.reserve(now));
        h.record(FailureReason.NETWORK, new LookupException(FailureReason.NETWORK), settings);
        assertEquals(FailureReason.CIRCUIT_OPEN, h.reserve(now + 100));
        assertEquals(FailureReason.CIRCUIT_OPEN, h.reserve(System.currentTimeMillis() + 1100));
        assertEquals(FailureReason.NONE, h.reserve(System.currentTimeMillis() + 31000));
        assertEquals(FailureReason.CIRCUIT_OPEN, h.reserve(System.currentTimeMillis() + 31000));
        h.record(FailureReason.NONE, null, settings); assertEquals(FailureReason.NONE, h.reserve(System.currentTimeMillis() + 31000));
    }
    @Test void retryAfterPreventsEarly429ProbeAndQuotaIsVisible() {
        ProviderHealth h = new ProviderHealth(); h.reserve(System.currentTimeMillis());
        h.record(FailureReason.RATE_LIMIT, new LookupException(FailureReason.RATE_LIMIT, 60000), LookupSettings.defaults());
        assertEquals(FailureReason.CIRCUIT_OPEN, h.reserve(System.currentTimeMillis() + 2000));
        h.resetFailures(); h.budgets(1, 0);
        assertEquals(FailureReason.BUDGET_EXHAUSTED, h.reserve(System.currentTimeMillis()));
        assertEquals(FailureReason.BUDGET_EXHAUSTED, h.snapshot().lastReason);
    }
    @Test void anOutageIsClaimedOnceAndItsRecoveryOnce() throws Exception {
        ProviderHealth h = new ProviderHealth(); LookupSettings settings = new LookupSettings(5000, 1000, 8, 64, 128, 2, 50);
        long now = System.currentTimeMillis();
        h.reserve(now); h.record(FailureReason.NETWORK, new LookupException(FailureReason.NETWORK), settings);
        assertFalse(h.claimOutage(System.currentTimeMillis()), "one failure is no outage");
        assertEquals(0, h.claimRecovery(System.currentTimeMillis()), "nothing to recover from");
        h.record(FailureReason.NETWORK, new LookupException(FailureReason.NETWORK), settings);
        long down = System.currentTimeMillis();
        assertTrue(h.claimOutage(down));
        assertFalse(h.claimOutage(down + 10), "later failures of the same outage stay quiet");
        assertEquals(0, h.claimRecovery(down + 10), "still paused");
        Thread.sleep(80);
        h.record(FailureReason.NONE, null, settings);
        long out = h.claimRecovery(System.currentTimeMillis());
        assertTrue(out >= 50, Long.toString(out));
        assertEquals(0, h.claimRecovery(System.currentTimeMillis()), "recovery is reported once");
    }
    @Test void aUsedUpDailyBudgetIsAnOutageAndResetForgetsIt() {
        ProviderHealth h = new ProviderHealth(); h.budgets(1, 0);
        long now = System.currentTimeMillis();
        assertEquals(FailureReason.NONE, h.reserve(now));
        assertEquals(FailureReason.BUDGET_EXHAUSTED, h.reserve(now));
        assertTrue(h.claimOutage(now)); assertFalse(h.claimOutage(now + 1));
        h.resetFailures(); h.budgets(0, 0);
        assertEquals(0, h.claimRecovery(now + 2));
    }
}
