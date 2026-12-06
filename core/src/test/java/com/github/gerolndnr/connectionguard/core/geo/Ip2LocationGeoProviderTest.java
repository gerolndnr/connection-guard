package com.github.gerolndnr.connectionguard.core.geo;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.lookup.FailureReason;
import com.github.gerolndnr.connectionguard.core.lookup.LookupException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(5)
class Ip2LocationGeoProviderTest {
    private HttpServer server;
    private String endpoint;
    private int status = 200;
    private String body = "{\"ip\":\"2001:db8::7\",\"country_code\":\"NL\",\"city_name\":\"Amsterdam\",\"asn\":\"64500\",\"as\":\"Fixture AS\",\"is_proxy\":false}";
    private final AtomicReference<String> query = new AtomicReference<>(), authorization = new AtomicReference<>();

    @BeforeEach void setup() throws Exception {
        Logger logger = Logger.getAnonymousLogger(); logger.setLevel(Level.OFF); ConnectionGuard.setLogger(logger);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            query.set(exchange.getRequestURI().getRawQuery());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }
    @AfterEach void stop() { server.stop(0); }

    private GeoResult lookup(String key) throws Exception {
        return new Ip2LocationGeoProvider(key, endpoint).getGeoResult("2001:db8::7").get(3, TimeUnit.SECONDS).get();
    }
    private FailureReason failure(String key) {
        ExecutionException error = assertThrows(ExecutionException.class, () -> lookup(key));
        return LookupException.reason(error);
    }

    @Test void keylessLookupSendsOnlyTheAddressAndFormat() throws Exception {
        GeoResult result = lookup("");
        assertEquals("NL", result.getCountryName()); assertEquals(Long.valueOf(64500), result.getAsn());
        assertEquals("ip=2001:db8::7&format=json", query.get().replace("%3A", ":"));
        assertNull(authorization.get());
    }
    @Test void aKeyTravelsAsBearerHeaderAndNeverInTheAddress() throws Exception {
        lookup(" synthetic-key ");
        assertEquals("Bearer synthetic-key", authorization.get());
        assertFalse(query.get().contains("synthetic-key")); assertFalse(query.get().contains("key="));
    }
    @Test void keylessDailyQuotaWaitsForTheNextUtcDay() {
        status = 429; body = "{\"error\":{\"error_code\":10007,\"error_message\":\"Daily quota exceeded.\"}}";
        assertEquals(FailureReason.BUDGET_EXHAUSTED, failure(""));
    }
    @Test void anotherRateLimitStaysARateLimit() {
        status = 429; body = "{\"error\":{\"error_code\":10006,\"error_message\":\"Insufficient credits.\"}}";
        assertEquals(FailureReason.RATE_LIMIT, failure("synthetic-key"));
    }
    @Test void anInvalidKeyIsAnAuthenticationFailure() {
        status = 401; body = "{\"error\":{\"error_code\":10000,\"error_message\":\"Invalid API key.\"}}";
        assertEquals(FailureReason.AUTHENTICATION, failure("synthetic-key"));
    }
}
