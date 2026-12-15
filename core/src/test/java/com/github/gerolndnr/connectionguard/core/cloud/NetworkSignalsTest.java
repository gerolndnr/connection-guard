package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.api.v1.AdmissionObservation;
import com.github.gerolndnr.connectionguard.api.v1.AdmissionResponse;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.*;
import com.github.gerolndnr.connectionguard.api.v1.DetectionMetadata;
import com.github.gerolndnr.connectionguard.api.v1.DetectionObservation;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NetworkSignalsTest {
    private static DecisionObservation login(String ip, UUID uuid, Outcome outcome, Check vpn, List<Rule> rules, List<AdmissionObservation> bans) {
        return new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, IdentityTrust.AUTHENTICATED, uuid, ip, outcome,
                outcome == Outcome.DENY ? Reason.VPN_FLAG : Reason.CHECKS_COMPLETE, vpn, Check.KNOWN, System.currentTimeMillis(), 5, false,
                EnumSet.noneOf(Flag.class), Collections.emptyList(), rules, bans);
    }
    private static DecisionObservation login(String ip, UUID uuid) {
        return login(ip, uuid, Outcome.ALLOW, Check.NEGATIVE, Collections.emptyList(), Collections.emptyList());
    }

    @Test void prefixesAreSlash24AndSlash48AndNeverLocalAddresses() {
        assertEquals("203.0.113.0/24", NetworkSignals.prefix("203.0.113.77"));
        assertEquals("198.51.100.0/24", NetworkSignals.prefix("::ffff:198.51.100.9"));
        assertEquals("2001:db8:1::/48", NetworkSignals.prefix("2001:db8:1:ab::5"));
        assertEquals("2001:db8:0::/48", NetworkSignals.prefix("2001:db8::1"));
        for (String local : new String[] {"127.0.0.1", "10.1.2.3", "192.168.1.5", "100.64.0.1", "fd00::1", "::1", "not-an-ip", null})
            assertNull(NetworkSignals.prefix(local), String.valueOf(local));
    }

    @Test void countsDistinctAccountsOutcomesBansAndAllowancesPerPrefixWithoutIdentifiers() {
        NetworkSignals s = new NetworkSignals();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        s.record(login("203.0.113.5", a));
        s.record(login("203.0.113.9", a));
        s.record(login("203.0.113.200", b, Outcome.DENY, Check.POSITIVE, Collections.emptyList(), Collections.emptyList()));
        s.record(login("203.0.113.7", b, Outcome.DENY, Check.NOT_CHECKED, Collections.emptyList(),
                Collections.singletonList(new AdmissionObservation("libertybans", AdmissionResponse.activeBan(0), 3))));
        s.record(login("198.51.100.1", null, Outcome.ALLOW, Check.EXEMPT,
                Collections.singletonList(new Rule("r1", Scope.VPN, Effect.ALLOW, Match.MATCH, true)), Collections.emptyList()));
        s.record(login("10.0.0.1", a));
        JsonObject window = s.drain();
        JsonArray prefixes = window.getAsJsonArray("prefixes");
        assertEquals(2, prefixes.size());
        JsonObject doc = prefixes.get(1).getAsJsonObject();
        assertEquals("203.0.113.0/24", doc.get("p").getAsString());
        assertEquals(4, doc.get("logins").getAsLong());
        assertEquals(2, doc.get("accounts").getAsLong());
        assertEquals(1, doc.get("vpn").getAsLong());
        assertEquals(2, doc.get("denied").getAsLong());
        assertEquals(1, doc.get("banned").getAsLong());
        JsonObject allowed = prefixes.get(0).getAsJsonObject();
        assertEquals(1, allowed.get("allowed_by_rule").getAsLong());
        assertEquals(0, allowed.get("accounts").getAsLong());
        String text = window.toString();
        assertFalse(text.contains(a.toString()) || text.contains(b.toString()) || text.contains("203.0.113.5") || text.contains("r1"));
        assertEquals(0, s.drain().getAsJsonArray("prefixes").size(), "a drained window starts empty");
    }

    @Test void boundedPrefixesAndRestoreAddsAWindowBack() {
        NetworkSignals s = new NetworkSignals();
        for (int i = 0; i < NetworkSignals.MAX_PREFIXES + 10; i++) s.record(login("198." + (i / 256) + "." + (i % 256) + ".1", UUID.randomUUID()));
        JsonObject first = s.drain();
        assertEquals(NetworkSignals.MAX_PREFIXES, first.getAsJsonArray("prefixes").size());
        assertEquals(10, first.get("overflow").getAsLong());
        s.record(login("203.0.113.1", UUID.randomUUID()));
        s.restore(first);
        JsonObject again = s.drain();
        assertEquals(first.get("overflow").getAsLong() + 1, again.get("overflow").getAsLong(), "the restored window exceeds the bound by one prefix");
        long logins = 0; for (com.google.gson.JsonElement e : again.getAsJsonArray("prefixes")) logins += e.getAsJsonObject().get("logins").getAsLong();
        assertEquals(NetworkSignals.MAX_PREFIXES, again.getAsJsonArray("prefixes").size());
        assertTrue(logins >= NetworkSignals.MAX_PREFIXES);
    }

    private static final long FRESH = System.currentTimeMillis() + 3_600_000L;
    private static DetectionObservation intelSilent(DetectionMetadata.Type known, long validUntil) {
        DetectionMetadata m = known == null ? DetectionMetadata.empty()
                : new DetectionMetadata(Collections.singletonMap(known, true), null, null, null, null, null, null);
        return new DetectionObservation(DetectionObservation.Status.UNKNOWN, DetectionObservation.Reason.NO_EVIDENCE, m, validUntil, null);
    }
    private static Source vpnSource(String id, DetectionObservation answer) { return new Source(id, Scope.VPN, answer, 1, true, false); }
    private static DecisionObservation checked(String ip, Check verdict, List<Rule> rules, Source... sources) {
        return new DecisionObservation(Platform.VELOCITY, Phase.LOGIN, Mode.ENFORCE, IdentityTrust.AUTHENTICATED, UUID.randomUUID(), ip,
                Outcome.ALLOW, Reason.CHECKS_COMPLETE, verdict, Check.KNOWN, System.currentTimeMillis(), 5, false,
                EnumSet.noneOf(Flag.class), Arrays.asList(sources), rules, Collections.emptyList());
    }
    private static DecisionObservation checked(String ip, Check verdict, Source... sources) { return checked(ip, verdict, Collections.emptyList(), sources); }
    private static long count(JsonObject prefix, String field) { return prefix.has(field) ? prefix.get(field).getAsLong() : 0; }

    @Test void comparesIntelWithTheOtherServicesAskedForTheSameLogin() {
        NetworkSignals s = new NetworkSignals();
        DetectionObservation vpn = DetectionObservation.positive(DetectionMetadata.empty());
        DetectionObservation clean = DetectionObservation.negative(DetectionMetadata.empty());
        // Failover: Intel found it and decided; nobody else was asked.
        s.record(checked("203.0.113.1", Check.POSITIVE, vpnSource("connectionguard-intel", vpn)));
        // Failover: Intel had nothing, the next service found a VPN.
        s.record(checked("203.0.113.2", Check.POSITIVE, vpnSource("connectionguard-intel", intelSilent(null, FRESH)), vpnSource("zowi", vpn)));
        // Intel knew the address only as hosting and did not block it; the next service called it VPN.
        s.record(checked("203.0.113.3", Check.POSITIVE, vpnSource("connectionguard-intel", intelSilent(DetectionMetadata.Type.HOSTING, FRESH)),
                vpnSource("blackbox", vpn)));
        // Intel allowed a relay by its settings (a concrete no); in parallel voting another service said VPN.
        s.record(checked("203.0.113.4", Check.POSITIVE, vpnSource("connectionguard-intel", DetectionObservation.negative(
                new DetectionMetadata(Collections.singletonMap(DetectionMetadata.Type.RELAY, true), null, null, null, null, null, null))),
                vpnSource("ipquery", vpn)));
        // Parallel voting: Intel and another service agree; Intel alone against a clean answer.
        s.record(checked("203.0.113.5", Check.POSITIVE, vpnSource("connectionguard-intel", vpn), vpnSource("ipquery", vpn)));
        s.record(checked("203.0.113.6", Check.POSITIVE, vpnSource("connectionguard-intel", vpn), vpnSource("ipquery", clean)));
        // The operator let an Intel VPN login in anyway.
        s.record(checked("203.0.113.7", Check.POSITIVE, Collections.singletonList(new Rule("r1", Scope.VPN, Effect.ALLOW, Match.MATCH, true)),
                vpnSource("connectionguard-intel", vpn)));
        // Not a miss: Intel's lists were missing or stale, or the other source does not vote.
        s.record(checked("203.0.113.8", Check.POSITIVE, vpnSource("connectionguard-intel", intelSilent(null, 0)), vpnSource("zowi", vpn)));
        s.record(checked("203.0.113.9", Check.POSITIVE, vpnSource("connectionguard-intel",
                DetectionObservation.unknown(DetectionObservation.Reason.STALE_DATA)), vpnSource("zowi", vpn)));
        s.record(checked("203.0.113.10", Check.NEGATIVE, vpnSource("connectionguard-intel", intelSilent(null, FRESH)),
                new Source("review", Scope.VPN, vpn, 1, false, false)));
        // Not counted at all: Intel was not asked (off, or a Tor exit list decided first).
        s.record(checked("203.0.113.11", Check.POSITIVE, vpnSource("TorExitList", vpn)));
        // Intel had nothing and the next service agreed: no VPN, nothing to compare.
        s.record(checked("203.0.113.12", Check.NEGATIVE, vpnSource("connectionguard-intel", intelSilent(null, FRESH)), vpnSource("zowi", clean)));

        JsonObject doc = s.drain().getAsJsonArray("prefixes").get(0).getAsJsonObject();
        assertEquals(12, doc.get("logins").getAsLong());
        assertEquals(4, count(doc, "intel_vpn"));
        assertEquals(1, count(doc, "intel_confirmed"));
        assertEquals(1, count(doc, "intel_only"));
        assertEquals(1, count(doc, "intel_allowed_by_rule"));
        assertEquals(1, count(doc, "intel_missed"));
        assertEquals(2, count(doc, "intel_missed_known"));
        assertEquals(1, doc.get("allowed_by_rule").getAsLong());
        assertFalse(doc.toString().contains("zowi") || doc.toString().contains("203.0.113.2\""), "no source or address leaves the server");
    }

    @Test void intelCountsAreSentOnlyWhenNotZeroAndSurviveARestore() {
        NetworkSignals s = new NetworkSignals();
        s.record(login("198.51.100.1", UUID.randomUUID()));
        s.record(checked("203.0.113.1", Check.POSITIVE, vpnSource("connectionguard-intel", DetectionObservation.positive(DetectionMetadata.empty()))));
        JsonObject window = s.drain();
        JsonObject plain = window.getAsJsonArray("prefixes").get(0).getAsJsonObject();
        for (String field : NetworkSignals.INTEL_FIELDS) assertFalse(plain.has(field), field);
        assertEquals(1, count(window.getAsJsonArray("prefixes").get(1).getAsJsonObject(), "intel_vpn"));
        s.restore(window);
        s.restore(window); // a window restored twice adds up
        JsonObject again = s.drain().getAsJsonArray("prefixes").get(1).getAsJsonObject();
        assertEquals(2, count(again, "intel_vpn"));
        // A 0.7.0 window restored without the fields stays valid.
        JsonObject old = new JsonObject(); JsonArray list = new JsonArray(); JsonObject p = plain.deepCopy(); list.add(p);
        old.add("prefixes", list); old.addProperty("overflow", 0);
        s.restore(old);
        assertFalse(s.drain().getAsJsonArray("prefixes").get(0).getAsJsonObject().has("intel_vpn"));
    }
}
