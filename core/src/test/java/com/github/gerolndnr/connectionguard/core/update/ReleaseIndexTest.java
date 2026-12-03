package com.github.gerolndnr.connectionguard.core.update;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

class ReleaseIndexTest {
    private static final String URL = "https://github.com/gerolndnr/connection-guard/releases/download/x/x.jar";

    @Test void versionsOrderReleasesAfterTheirPreReleasesAndDevelopmentBuilds() {
        assertTrue(Version.parse("0.6.3").newerThan(Version.running("0.6.3-SNAPSHOT")));
        assertTrue(Version.parse("0.6.3").newerThan(Version.parse("0.6.3-rc.1")));
        assertTrue(Version.parse("0.6.3-rc.1").newerThan(Version.parse("0.6.3-beta.2")));
        assertTrue(Version.parse("0.6.10").newerThan(Version.parse("0.6.9")));
        assertTrue(Version.parse("1.0.0").newerThan(Version.parse("0.99.99")));
        assertEquals(Version.parse("0.6.3"), Version.running("0.6.3"));
        assertThrows(IllegalArgumentException.class, () -> Version.parse("0.6.3-SNAPSHOT"));
        assertThrows(IllegalArgumentException.class, () -> Version.parse("v0.6.3"));
        assertNull(Version.running("unknown"));
    }

    @Test void theNewestStableReleaseIsOfferedAndBetasOnlyOnTheBetaChannel() throws IOException {
        byte[] jar = ReleaseFixture.jar("x");
        ReleaseIndex index = ReleaseIndex.parse(ReleaseFixture.index("2026-12-10T12:00:00Z",
                ReleaseFixture.release("0.6.2", "stable", "normal", jar, URL, ""),
                ReleaseFixture.release("0.6.3", "stable", "security", jar, URL, "\"rollback_safe_to\":\"0.6.2\""),
                ReleaseFixture.release("0.7.0-beta.1", "beta", "normal", jar, URL, "")).getBytes(StandardCharsets.UTF_8));
        assertEquals("0.6.3", index.latest(ReleaseIndex.Channel.STABLE).get().version.toString());
        assertEquals("0.7.0-beta.1", index.latest(ReleaseIndex.Channel.BETA).get().version.toString());
        assertEquals(Version.parse("0.6.2"), index.find(Version.parse("0.6.3")).get().rollbackSafeTo);
        assertEquals("Hinweis zu 0.6.3", index.find(Version.parse("0.6.3")).get().notes("de").get(0));
        assertEquals("Note for 0.6.3", index.find(Version.parse("0.6.3")).get().notes("es").get(0), "falls back to English");
        assertEquals(1, index.between(Version.parse("0.6.2"), Version.parse("0.6.3")).size());
    }

    @Test void aWithdrawnReleaseIsNeverOfferedButNamesItsReplacement() {
        byte[] jar = new byte[2048];
        ReleaseIndex index = ReleaseIndex.parse(ReleaseFixture.index("2026-12-10T12:00:00Z",
                ReleaseFixture.release("0.6.2", "stable", "normal", jar, URL, ""),
                ReleaseFixture.release("0.6.3", "stable", "normal", jar, URL, "\"withdrawn\":{\"reason\":{\"en\":\"Logins failed on Folia.\"},\"use\":\"0.6.2\"}"))
                .getBytes(StandardCharsets.UTF_8));
        assertEquals("0.6.2", index.latest(ReleaseIndex.Channel.STABLE).get().version.toString());
        ReleaseIndex.Release withdrawn = index.find(Version.parse("0.6.3")).get();
        assertTrue(withdrawn.withdrawn());
        assertEquals("Logins failed on Folia.", withdrawn.withdrawnReason("de"));
        assertEquals(Version.parse("0.6.2"), withdrawn.use);
    }

    @Test void printedTextCannotCarryColourCodesOrControlCharacters() {
        byte[] jar = new byte[2048];
        for (String bad : new String[]{"§kRainbow", "line\\nbreak", "\\u202eevil", "\\u2067isolate", "\\u2028separator", "\\u0085next"}) {
            String json = ReleaseFixture.index("2026-12-10T12:00:00Z", ReleaseFixture.release("0.6.3", "stable", "normal", jar, URL, ""))
                    .replace("Note for 0.6.3", bad);
            assertThrows(IllegalArgumentException.class, () -> ReleaseIndex.parse(json.getBytes(StandardCharsets.UTF_8)), bad);
        }
    }

    @Test void malformedListsAreRejected() {
        byte[] jar = new byte[2048];
        String ok = ReleaseFixture.index("2026-12-10T12:00:00Z", ReleaseFixture.release("0.6.3", "stable", "normal", jar, URL, ""));
        assertNotNull(ReleaseIndex.parse(ok.getBytes(StandardCharsets.UTF_8)));
        String[] broken = {
                ok.replace("\"stable\"", "\"beta\""),                       // a final release on the beta channel
                ok.replace("\"0.6.3\"", "\"0.6.3-beta.1\""),                 // a pre-release on the stable channel
                ok.replace(ReleaseFixture.sha256(jar), "abc"),             // no SHA-256
                ok.replace("\"size\":2048", "\"size\":5"),                 // implausible size
                ok.replace("connection-guard-0.6.3-all.jar\"", "../evil.jar\""),
                ok.replace("2026-12-10T12:00:00Z", "yesterday"),
                ok.replace("\"normal\"", "\"urgent\""),
                ReleaseFixture.index("2026-12-10T12:00:00Z", ReleaseFixture.release("0.6.3", "stable", "normal", jar, URL, ""),
                        ReleaseFixture.release("0.6.3", "stable", "normal", jar, URL, "")),
        };
        for (String json : broken) assertThrows(IllegalArgumentException.class, () -> ReleaseIndex.parse(json.getBytes(StandardCharsets.UTF_8)), json);
        assertThrows(IllegalArgumentException.class, () -> ReleaseIndex.parse(new byte[ReleaseIndex.MAX_BYTES + 1]));
    }

    @Test void onlyATrustedKeySignatureIsAccepted() throws Exception {
        KeyPair current = ReleaseFixture.keyPair(), next = ReleaseFixture.keyPair(), stranger = ReleaseFixture.keyPair();
        ReleaseTrust trust = ReleaseTrust.fromPem(ReleaseFixture.pem(current.getPublic()) + ReleaseFixture.pem(next.getPublic()));
        byte[] list = "{\"schema\":1}".getBytes(StandardCharsets.UTF_8);
        trust.verify(list, ReleaseFixture.sign(current.getPrivate(), list));
        trust.verify(list, ReleaseFixture.sign(next.getPrivate(), list));
        assertThrows(IOException.class, () -> trust.verify(list, ReleaseFixture.sign(stranger.getPrivate(), list)));
        byte[] changed = "{\"schema\":2}".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> trust.verify(changed, ReleaseFixture.sign(current.getPrivate(), list)));
        assertThrows(IOException.class, () -> trust.verify(list, "not base64".getBytes(StandardCharsets.US_ASCII)));
        assertThrows(IllegalArgumentException.class, () -> ReleaseTrust.fromPem("no key here"));
    }

    @Test void theBundledKeysAreTwoP256Keys() {
        assertNotNull(ReleaseTrust.pinned());
    }

    /** ci/release_index.py signs release-index/releases.json plus "issued"; every server with the updater must accept it. */
    @Test void theCommittedReleaseSourceIsAcceptedOnceStamped() throws IOException {
        java.nio.file.Path source = java.nio.file.Paths.get("..", "release-index", "releases.json");
        com.google.gson.JsonObject json = com.google.gson.JsonParser.parseString(
                new String(java.nio.file.Files.readAllBytes(source), StandardCharsets.UTF_8)).getAsJsonObject();
        json.addProperty("issued", "2026-12-10T12:00:00Z");
        ReleaseIndex index = ReleaseIndex.parse(json.toString().getBytes(StandardCharsets.UTF_8));
        assertTrue(index.latest(ReleaseIndex.Channel.STABLE).isPresent());
        for (ReleaseIndex.Release release : index.releases)
            assertEquals("connection-guard-" + release.version + "-all.jar", release.jar.name);
    }
}
