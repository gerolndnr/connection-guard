package com.github.gerolndnr.connectionguard.core;

import com.github.gerolndnr.connectionguard.core.cache.*;
import com.github.gerolndnr.connectionguard.core.lookup.*;
import com.github.gerolndnr.connectionguard.core.vpn.*;
import com.github.gerolndnr.connectionguard.core.http.ProviderHttp;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ProviderResilienceTest {
    @BeforeEach void setup() {
        ConnectionGuard.configureLookup(new LookupSettings(2000, 1000, 16, 512, 512, 1, 30000));
        ConnectionGuard.setCacheProvider(new MemoryCacheProvider()); ConnectionGuard.setRequiredPositiveFlags(1);
        ConnectionGuard.setVpnProviders(new ArrayList<>());
    }
    @AfterEach void reset() throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!ConnectionGuard.getLookupRuntime().isIdle() && System.nanoTime() < until) Thread.sleep(2);
        assertTrue(ConnectionGuard.getLookupRuntime().isIdle());
        ConnectionGuard.setVpnProviders(new ArrayList<>()); ConnectionGuard.configureLookup(LookupSettings.defaults());
    }
    private CompletableFuture<Optional<VpnResult>> failure(FailureReason reason) {
        CompletableFuture<Optional<VpnResult>> f = new CompletableFuture<>(); f.completeExceptionally(new LookupException(reason)); return f;
    }
    @Test void hedgedChainWaitsOutOneTimeoutNotOnePerHangingSource() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        // Like a real service behind its 1000 ms HTTP timeout: no answer, then a TIMEOUT failure.
        VpnProvider hanging = ip -> { asked.incrementAndGet(); return ProviderHttp.submit(() -> {
            try { Thread.sleep(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new LookupException(FailureReason.TIMEOUT); }); };
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(hanging, hanging, hanging)));
        ConnectionGuard.setFailover(true, 3, 100);
        long start = System.nanoTime();
        VpnResult result = ConnectionGuard.getVpnResult("192.0.2.80").get();
        long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertEquals(ProviderVote.Status.UNKNOWN, result.getStatus()); assertEquals(3, asked.get());
        // One 1000 ms HTTP timeout plus two 100 ms hedge steps; one after another it ran into the 2000 ms deadline.
        assertTrue(took >= 1000 && took < 1600, "took " + took + " ms");
    }
    @Test void hedgedChainUsesTheReadyBackupWhenThePrimaryTimesOut() throws Exception {
        CompletableFuture<Optional<VpnResult>> primary = new CompletableFuture<>();
        CountDownLatch backupStarted = new CountDownLatch(1);
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> primary, ip -> {
            backupStarted.countDown();
            return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, false)));
        })));
        ConnectionGuard.setFailover(true, 3, 100);
        CompletableFuture<VpnResult> check = ConnectionGuard.getVpnResult("192.0.2.81");
        assertTrue(backupStarted.await(1, TimeUnit.SECONDS));
        assertThrows(TimeoutException.class, () -> check.get(150, TimeUnit.MILLISECONDS));
        primary.completeExceptionally(new LookupException(FailureReason.TIMEOUT));

        VpnResult result = check.get(1, TimeUnit.SECONDS);
        assertEquals(ProviderVote.Status.NEGATIVE, result.getStatus());
        assertEquals(2, result.getVotes().size());
        assertEquals(FailureReason.TIMEOUT, result.getVotes().get(0).getReason());
        assertEquals(ProviderVote.Status.NEGATIVE, result.getVotes().get(1).getStatus());
    }
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void hedgedChainUsesProviderOrderForConflictingVotes(boolean primaryPositive) throws Exception {
        String ip = "192.0.2.84";
        CompletableFuture<Optional<VpnResult>> primary = new CompletableFuture<>();
        CountDownLatch backupStarted = new CountDownLatch(1);
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(address -> primary, address -> {
            backupStarted.countDown();
            return CompletableFuture.completedFuture(Optional.of(new VpnResult(address, !primaryPositive, Optional.of("backup"))));
        })));
        ConnectionGuard.setFailover(true, 3, 100);
        CompletableFuture<VpnResult> check = ConnectionGuard.getVpnResult(ip);
        assertTrue(backupStarted.await(1, TimeUnit.SECONDS));
        assertThrows(TimeoutException.class, () -> check.get(150, TimeUnit.MILLISECONDS));
        primary.complete(Optional.of(new VpnResult(ip, primaryPositive, Optional.of("primary"))));

        VpnResult result = check.get(1, TimeUnit.SECONDS);
        assertEquals(primaryPositive, result.isVpn());
        assertEquals(1, result.getVotes().size());
        assertEquals(Optional.of("primary"), result.getVpnProviderName());
        VpnResult cached = ConnectionGuard.getVpnResult(ip).get(1, TimeUnit.SECONDS);
        assertTrue(cached.isFromCache());
        assertEquals(result.getStatus(), cached.getStatus());
    }
    @Test void hedgedChainLeavesTheBackupAloneWhenThePrimaryAnswersInTime() throws Exception {
        AtomicInteger backup = new AtomicInteger();
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> ProviderHttp.submit(() -> {
            try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return Optional.of(new VpnResult(ip, true)); }),
                ip -> { backup.incrementAndGet(); return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, false))); })));
        ConnectionGuard.setFailover(true, 3, 300);
        assertTrue(ConnectionGuard.getVpnResult("192.0.2.82").get().isVpn());
        Thread.sleep(400);
        assertEquals(0, backup.get());
    }
    @Test void hedgedChainStillTriesTheRestAfterTheHedgedSourceFails() throws Exception {
        CompletableFuture<Optional<VpnResult>> primary = new CompletableFuture<>();
        CountDownLatch lastStarted = new CountDownLatch(1);
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> primary, ip -> failure(FailureReason.NETWORK), ip -> {
            lastStarted.countDown();
            return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, true)));
        })));
        ConnectionGuard.setFailover(true, 3, 100);
        CompletableFuture<VpnResult> check = ConnectionGuard.getVpnResult("192.0.2.83");
        assertTrue(lastStarted.await(1, TimeUnit.SECONDS));
        primary.completeExceptionally(new LookupException(FailureReason.NETWORK));
        assertTrue(check.get(1, TimeUnit.SECONDS).isVpn());
    }
    @Test void validNegativeStopsWithoutSendingToBackupAndIsCached() throws Exception {
        AtomicInteger sent = new AtomicInteger(), backup = new AtomicInteger();
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> { sent.incrementAndGet(); return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, false))); },
                ip -> { backup.incrementAndGet(); return failure(FailureReason.NETWORK); })));
        ConnectionGuard.setFailover(true, 3);
        assertEquals(ProviderVote.Status.NEGATIVE, ConnectionGuard.getVpnResult("192.0.2.7").get().getStatus());
        assertTrue(ConnectionGuard.getVpnResult("192.0.2.7").get().isFromCache());
        assertEquals(1, sent.get()); assertEquals(0, backup.get());
    }
    @Test void fourFailuresAdvanceToFirstValidProviderWithoutConsensus() throws Exception {
        for (FailureReason reason : Arrays.asList(FailureReason.TIMEOUT, FailureReason.RATE_LIMIT, FailureReason.INVALID_RESPONSE, FailureReason.NETWORK)) {
            AtomicInteger backup = new AtomicInteger(), last = new AtomicInteger();
            ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> failure(reason), ip -> {
                backup.incrementAndGet(); return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, true))); },
                    ip -> { last.incrementAndGet(); return failure(FailureReason.NETWORK); })));
            ConnectionGuard.setFailover(true, 3);
            VpnResult result = ConnectionGuard.getVpnResult("192.0.2." + (20 + reason.ordinal())).get();
            assertTrue(result.isVpn()); assertEquals(2, result.getVotes().size()); assertEquals(reason, result.getVotes().get(0).getReason());
            assertEquals(1, backup.get()); assertEquals(0, last.get());
        }
    }
    @Test void exhaustedBudgetSkipsPrimaryAndDoctorReportsIt() throws Exception {
        AtomicInteger primary = new AtomicInteger();
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> { primary.incrementAndGet(); return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, false))); },
                ip -> CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, true))))));
        ConnectionGuard.setFailover(true, 3);
        ConnectionGuard.setProviderBudget(ConnectionGuard.providerId(ConnectionGuard.getVpnProviders().get(0), 0), 1, 0);
        ConnectionGuard.getVpnResult("192.0.2.30").get();
        assertTrue(ConnectionGuard.getVpnResult("192.0.2.31").get().isVpn()); assertEquals(1, primary.get());
        assertTrue(com.github.gerolndnr.connectionguard.core.commands.OperationsCommands.doctor().stream().anyMatch(line -> line.contains("BUDGET_EXHAUSTED")));
        assertTrue(ConnectionGuard.providerHealth().values().stream().anyMatch(h -> h.snapshot().lastReason == FailureReason.BUDGET_EXHAUSTED));
    }
    @Test void hundredSharedCallersProduceOneAttemptPerVisitedProvider() throws Exception {
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger(); CountDownLatch called = new CountDownLatch(1);
        CompletableFuture<Optional<VpnResult>> pending = new CompletableFuture<>();
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> { first.incrementAndGet(); called.countDown(); return pending; },
                ip -> { second.incrementAndGet(); return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, true))); })));
        ConnectionGuard.setFailover(true, 3); List<CompletableFuture<VpnResult>> clients = new ArrayList<>();
        for (int i = 0; i < 100; i++) clients.add(ConnectionGuard.getVpnResult(i % 2 == 0 ? "2001:db8::12" : "2001:db8:0:0:0:0:0:12"));
        assertTrue(called.await(1, TimeUnit.SECONDS)); pending.completeExceptionally(new LookupException(FailureReason.NETWORK));
        for (CompletableFuture<VpnResult> client : clients) assertTrue(client.get().isVpn());
        assertEquals(1, first.get()); assertEquals(1, second.get());
    }
    @Test void twoHundredDistinctBurstSubjectsReceiveConcreteChecks() throws Exception {
        AtomicInteger checks = new AtomicInteger();
        ConnectionGuard.setVpnProviders(new ArrayList<>(Collections.singletonList(ip -> ProviderHttp.submit(() -> {
            checks.incrementAndGet(); try { Thread.sleep(30); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return Optional.of(new VpnResult(ip, true));
        }))));
        ConnectionGuard.setFailover(true, 3); List<CompletableFuture<VpnResult>> clients = new ArrayList<>();
        for (int i = 1; i <= 200; i++) clients.add(ConnectionGuard.getVpnResult("198.51.100." + i));
        int concrete = 0; for (CompletableFuture<VpnResult> client : clients) if (client.get().getStatus() == ProviderVote.Status.POSITIVE) concrete++;
        assertEquals(200, concrete); assertEquals(200, checks.get());
    }
    @Test void strictSingleAttemptDoesNotRetryAnActualQuotaDenial() throws Exception {
        AtomicInteger backup = new AtomicInteger();
        ConnectionGuard.setVpnProviders(new ArrayList<>(Arrays.asList(ip -> failure(FailureReason.BUDGET_EXHAUSTED), ip -> {
            backup.incrementAndGet(); return CompletableFuture.completedFuture(Optional.of(new VpnResult(ip, true))); })));
        ConnectionGuard.setFailover(true, 1);
        assertEquals(ProviderVote.Status.UNKNOWN, ConnectionGuard.getVpnResult("192.0.2.210").get().getStatus());
        assertEquals(0, backup.get());
    }

}
