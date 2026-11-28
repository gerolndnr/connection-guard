package com.github.gerolndnr.connectionguard.core.probe;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class SessionCheckTest {
    private static final UUID STEVE = UUID.fromString("8667ba71-b85a-4004-af54-457a9734eed7");
    private HttpServer server;
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private volatile Function<String, Integer> answer = query -> 200;
    private volatile String retryAfter;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/session/minecraft/hasJoined", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            queries.add(query);
            int status = answer.apply(query);
            if (retryAfter != null) exchange.getResponseHeaders().add("Retry-After", retryAfter);
            if (status == 200) {
                byte[] body = ("{\"id\":\"" + STEVE.toString().replace("-", "") + "\",\"name\":\"Steve\",\"properties\":[]}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } else {
                exchange.sendResponseHeaders(status, -1);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach void stop() { server.stop(0); }

    private SessionCheck check(double share) {
        return new SessionCheck("http://127.0.0.1:" + server.getAddress().getPort() + "/session/minecraft/hasJoined", "ConnectionGuard-test", () -> share);
    }

    @Test void serverIdsUseMinecraftsSignedHex() throws Exception {
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        assertEquals("4ed1f46bbe04bc756bcb17c0c7ce3e4632f06a48", SessionCheck.signedHex(sha1.digest("Notch".getBytes(StandardCharsets.US_ASCII))));
        assertEquals("-7c9d5b0044c130109a5d7b5fb5c317c02b4e28c1", SessionCheck.signedHex(sha1.digest("jeb_".getBytes(StandardCharsets.US_ASCII))));
        assertEquals("88e16a1019277b15d58faf0541e11910eb756f6", SessionCheck.signedHex(sha1.digest("simon".getBytes(StandardCharsets.US_ASCII))));
    }

    @Test void theServerIdComesFromTheEncryptedSecretAndTheProxysKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        KeyPair keys = generator.generateKeyPair();
        byte[] secret = new byte[16];
        new SecureRandom().nextBytes(secret);
        Cipher cipher = Cipher.getInstance("RSA");
        cipher.init(Cipher.ENCRYPT_MODE, keys.getPublic());
        byte[] encrypted = cipher.doFinal(secret);
        assertEquals(SessionCheck.serverId(secret, keys.getPublic()), SessionCheck.serverId(keys, encrypted));
    }

    @Test void aProfileForTheRequestWithTheAddressIsAMatch() {
        SessionCheck check = check(1);
        assertEquals(SessionCheck.Result.MATCH, check.check("Steve", "-1a2b", "2001:db8::1", STEVE));
        assertEquals(1, queries.size());
        assertEquals("username=Steve&serverId=-1a2b&ip=2001%3Adb8%3A%3A1", queries.get(0));
        check.close();
    }

    @Test void aRefusalWithTheAddressAndAProfileWithoutItIsAMismatch() {
        answer = query -> query.contains("&ip=") ? 204 : 200;
        SessionCheck check = check(1);
        assertEquals(SessionCheck.Result.MISMATCH, check.check("Steve", "4ed1", "192.0.2.10", STEVE));
        assertEquals(Arrays.asList("username=Steve&serverId=4ed1&ip=192.0.2.10", "username=Steve&serverId=4ed1"), queries);
        check.close();
    }

    @Test void twoRefusalsAreUnknownBecauseTheJoinMayBeUsedUp() {
        answer = query -> 204;
        SessionCheck check = check(1);
        assertEquals(SessionCheck.Result.UNKNOWN, check.check("Steve", "4ed1", "192.0.2.10", STEVE));
        assertFalse(check.paused());
        // Another account's profile is not this player's join.
        answer = query -> 200;
        assertEquals(SessionCheck.Result.UNKNOWN, check.check("Steve", "4ed1", "192.0.2.10", UUID.randomUUID()));
        check.close();
    }

    @Test void aRateLimitPausesTheCheckAndLaterLoginsAreSkipped() throws Exception {
        answer = query -> 429;
        retryAfter = "1200";
        SessionCheck check = check(1);
        assertEquals(SessionCheck.Result.ERROR, check.check("Steve", "4ed1", "192.0.2.10", STEVE));
        assertTrue(check.paused());
        assertTrue(check.describe().contains("paused for 20 min"), check.describe());
        assertTrue(check.describe().contains("HTTP 429"), check.describe());
        queries.clear();
        assertEquals(SessionCheck.Result.SKIPPED, submit(check));
        assertTrue(queries.isEmpty(), "a paused check asks nobody");
        check.close();
    }

    @Test void anUnreachableServerIsAnErrorAndPausesToo() {
        SessionCheck check = new SessionCheck("http://127.0.0.1:1/session/minecraft/hasJoined", "ConnectionGuard-test", () -> 1);
        assertEquals(SessionCheck.Result.ERROR, check.check("Steve", "4ed1", "192.0.2.10", STEVE));
        assertTrue(check.paused());
        check.close();
    }

    @Test void theCloudsShareAndTheMinuteBudgetLimitTheRequests() throws Exception {
        SessionCheck none = check(0);
        assertEquals(SessionCheck.Result.SKIPPED, submit(none));
        assertTrue(queries.isEmpty());
        none.close();
        SessionCheck check = check(1);
        List<SessionCheck.Result> results = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(SessionCheck.BURST + 2);
        for (int i = 0; i < SessionCheck.BURST + 2; i++)
            check.submit("Steve", "4ed1", "192.0.2.10", STEVE, result -> { results.add(result); done.countDown(); });
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(SessionCheck.BURST, results.stream().filter(r -> r == SessionCheck.Result.MATCH).count());
        assertTrue(results.stream().filter(r -> r != SessionCheck.Result.MATCH).allMatch(r -> r == SessionCheck.Result.SKIPPED));
        assertEquals(SessionCheck.BURST, check.total(SessionCheck.Result.MATCH));
        assertTrue(check.describe().contains("match=" + SessionCheck.BURST), check.describe());
        check.close();
    }

    @Test void parsesProfileIdsAndRetryAfter() {
        assertEquals(STEVE, SessionCheck.uuid("8667ba71b85a4004af54457a9734eed7"));
        assertThrows(IllegalArgumentException.class, () -> SessionCheck.uuid("not-a-uuid"));
        assertEquals(120_000L, SessionCheck.retryAfter("120"));
        assertNull(SessionCheck.retryAfter("Wed, 21 Oct 2026 07:28:00 GMT"));
        assertNull(SessionCheck.retryAfter(null));
    }

    private static SessionCheck.Result submit(SessionCheck check) throws InterruptedException {
        List<SessionCheck.Result> out = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        check.submit("Steve", "4ed1", "192.0.2.10", STEVE, result -> { out.add(result); done.countDown(); });
        assertTrue(done.await(10, TimeUnit.SECONDS));
        return out.get(0);
    }
}
