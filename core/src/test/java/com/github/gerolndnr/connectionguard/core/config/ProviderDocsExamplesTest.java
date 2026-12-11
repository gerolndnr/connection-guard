package com.github.gerolndnr.connectionguard.core.config;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.lookup.DetectionDetails;
import com.github.gerolndnr.connectionguard.core.vpn.VpnProvider;
import com.github.gerolndnr.connectionguard.core.vpn.VpnResult;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.yaml.snakeyaml.Yaml;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.*;
import java.util.regex.*;
import static org.junit.jupiter.api.Assertions.*;

/** The custom provider examples in docs/PROVIDERS.md load and read the answers their services give. */
@Timeout(10)
class ProviderDocsExamplesTest {
    private HttpServer server;
    private final AtomicReference<String> body = new AtomicReference<>("{}");
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> target = new AtomicReference<>();

    @BeforeEach void start() throws Exception {
        Logger logger = Logger.getAnonymousLogger(); logger.setLevel(Level.OFF); ConnectionGuard.setLogger(logger);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            target.set(exchange.getRequestURI().toString());
            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
    }
    @AfterEach void stop() { server.stop(0); }

    /** The yaml blocks of one "### Example:" section, in order. */
    private static List<String> examples(String heading) throws Exception {
        String docs = new String(Files.readAllBytes(Paths.get("..", "docs", "PROVIDERS.md")), StandardCharsets.UTF_8);
        int start = docs.indexOf("### Example: " + heading + "\n");
        assertTrue(start >= 0, "missing example section " + heading);
        int end = docs.indexOf("\n#", start + 1);
        Matcher block = Pattern.compile("```yaml\n(.*?)```", Pattern.DOTALL).matcher(docs.substring(start, end < 0 ? docs.length() : end));
        List<String> result = new ArrayList<>();
        while (block.find()) result.add(block.group(1));
        return result;
    }
    private static Object value(Map<String, Object> map, String path) {
        Object result = map;
        for (String part : path.split("\\.")) result = result instanceof Map ? ((Map<?, ?>) result).get(part) : null;
        return result;
    }

    /** Loads the shipped config.yml with the example's section added, pointed at the loopback server. */
    @SuppressWarnings("unchecked")
    private Map.Entry<ProviderConfiguration, String> load(String example, String host) {
        Map<String, Object> section = (Map<String, Object>) value(new Yaml().load(example), "provider.vpn");
        assertEquals(1, section.size(), "one provider section per example");
        String name = section.keySet().iterator().next();
        Map<String, Object> provider = (Map<String, Object>) section.get(name);
        String url = (String) provider.get("request-url");
        assertTrue(url.startsWith(host), url);
        provider.put("request-url", "http://127.0.0.1:" + server.getAddress().getPort() + url.substring(host.length()));
        Map<String, Object> yaml = new Yaml().load(getClass().getResourceAsStream("/config.yml"));
        ((Map<String, Object>) value(yaml, "provider.vpn")).put(name, provider);
        List<String> keys = new ArrayList<>(((Map<String, Object>) value(yaml, "provider.vpn")).keySet());
        ProviderConfiguration draft = new ProviderConfiguration(path -> value(yaml, path), keys);
        assertTrue(draft.keys.contains(name), name + " is not an active provider");
        return new AbstractMap.SimpleEntry<>(draft, name);
    }
    private VpnResult query(Map.Entry<ProviderConfiguration, String> loaded, String answer) throws Exception {
        body.set(answer);
        VpnProvider provider = loaded.getKey().providers.get(loaded.getKey().keys.indexOf(loaded.getValue()));
        return provider.getVpnResult("192.0.2.1").get(5, TimeUnit.SECONDS).get();
    }
    private static Integer dailyBudget(Map.Entry<ProviderConfiguration, String> loaded) {
        int position = loaded.getKey().keys.indexOf(loaded.getValue());
        return loaded.getKey().dayBudgets.get(ConnectionGuard.providerId(loaded.getKey().providers.get(position), position));
    }
    private static Boolean type(VpnResult result, DetectionDetails.Type type) { return result.getDetails().getClassifications().get(type); }

    // Answer shapes recorded from api.ip2location.io (keyless, 10 Dec 2026) and its documented Plus/Security
    // answer; addresses and networks replaced with documentation values.
    private static final String IP2LOCATION_FREE = "{\"ip\":\"192.0.2.1\",\"country_code\":\"DE\",\"country_name\":\"Germany\","
            + "\"asn\":\"64500\",\"as\":\"Example Network\",\"is_proxy\":true,\"message\":\"Limit to 1,000 queries per day.\"}";
    private static final String IP2LOCATION_SECURITY = "{\"ip\":\"192.0.2.1\",\"country_code\":\"SE\",\"asn\":\"64501\","
            + "\"as\":\"Example Hosting\",\"is_proxy\":true,\"proxy\":{\"last_seen\":3,\"proxy_type\":\"VPN\",\"is_vpn\":true,"
            + "\"is_tor\":false,\"is_data_center\":true,\"is_public_proxy\":false,\"provider\":\"Example VPN\"}}";
    // Shapes of api.vpndetection.io: its documented free answer and the paid fields from its homepage example.
    private static final String VPNDETECTION_FREE = "{\"ip\":\"192.0.2.1\",\"is_bogon\":false,\"is_vpn\":true,\"is_relay\":false,"
            + "\"is_tor\":false,\"is_anycast\":false,\"relay\":{},\"tor\":{},\"location\":{\"continent\":\"EU\",\"country\":\"SE\"},"
            + "\"asn\":{\"asn\":64502,\"name\":\"Example Hosting\",\"prefix\":\"192.0.2.0/24\"},\"cap_reached\":false}";
    private static final String VPNDETECTION_PAID = "{\"ip\":\"192.0.2.1\",\"is_vpn\":true,\"is_relay\":false,\"is_tor\":false,"
            + "\"is_hosting\":true,\"vpn\":{\"provider\":\"examplevpn\",\"provider_name\":\"Example VPN\",\"confidence\":\"high\"},"
            + "\"location\":{\"country\":\"SE\"},\"asn\":{\"asn\":64502,\"name\":\"Example Hosting\"}}";
    private static final String VPNDETECTION_RELAY = "{\"ip\":\"192.0.2.1\",\"is_vpn\":false,\"is_relay\":true,\"is_tor\":false,"
            + "\"relay\":{\"provider\":\"apple_private_relay\"},\"location\":{\"country\":\"DE\"},\"asn\":{\"asn\":64503,\"name\":\"Example CDN\"}}";

    @Test void ip2locationFreeKeyExampleReadsOpenProxiesAndNetworkData() throws Exception {
        List<String> blocks = examples("IP2Location.io");
        assertEquals(2, blocks.size());
        Map.Entry<ProviderConfiguration, String> free = load(blocks.get(0), "https://api.ip2location.io");
        assertEquals(Integer.valueOf(1600), dailyBudget(free));
        VpnResult result = query(free, IP2LOCATION_FREE);
        assertTrue(result.isVpn());
        assertEquals("/?ip=192.0.2.1", target.get());
        assertEquals("Bearer YOUR_API_KEY", authorization.get());
        assertEquals(Boolean.TRUE, type(result, DetectionDetails.Type.PROXY));
        assertEquals(Long.valueOf(64500), result.getDetails().getAsn());
        assertEquals("Example Network", result.getDetails().getIsp());
        assertEquals("DE", result.getDetails().getCountry());
        assertFalse(query(free, IP2LOCATION_FREE.replace("\"is_proxy\":true", "\"is_proxy\":false")).isVpn());
    }

    @Test void ip2locationPlusExampleReadsTheProxyObjectAndFailsWithoutIt() throws Exception {
        Map.Entry<ProviderConfiguration, String> plus = load(examples("IP2Location.io").get(1), "https://api.ip2location.io");
        VpnResult result = query(plus, IP2LOCATION_SECURITY);
        assertTrue(result.isVpn());
        assertEquals(Boolean.TRUE, type(result, DetectionDetails.Type.VPN));
        assertEquals(Boolean.FALSE, type(result, DetectionDetails.Type.TOR));
        assertEquals(Boolean.FALSE, type(result, DetectionDetails.Type.PROXY));
        assertEquals(Boolean.TRUE, type(result, DetectionDetails.Type.HOSTING));
        assertEquals(Long.valueOf(64501), result.getDetails().getAsn());
        // The documented warning: a free-plan answer has no proxy object, so the lookup fails instead of counting as clean.
        assertThrows(ExecutionException.class, () -> query(plus, IP2LOCATION_FREE));
    }

    @Test void vpndetectionExampleReadsFreeAndPaidAnswersAndLetsRelaysIn() throws Exception {
        List<String> blocks = examples("VPNDetection");
        assertEquals(1, blocks.size());
        Map.Entry<ProviderConfiguration, String> loaded = load(blocks.get(0), "https://api.vpndetection.io");
        assertEquals(Integer.valueOf(1600), dailyBudget(loaded));
        VpnResult free = query(loaded, VPNDETECTION_FREE);
        assertTrue(free.isVpn());
        assertEquals("/192.0.2.1", target.get());
        assertEquals("Bearer YOUR_API_KEY", authorization.get());
        assertEquals(Boolean.TRUE, type(free, DetectionDetails.Type.VPN));
        assertEquals(Boolean.FALSE, type(free, DetectionDetails.Type.RELAY));
        assertNull(type(free, DetectionDetails.Type.HOSTING), "paid-only field stays unknown on the free plan");
        assertNull(free.getDetails().getOperator());
        assertEquals(Long.valueOf(64502), free.getDetails().getAsn());
        assertEquals("Example Hosting", free.getDetails().getIsp());
        assertEquals("SE", free.getDetails().getCountry());

        VpnResult paid = query(loaded, VPNDETECTION_PAID);
        assertEquals(Boolean.TRUE, type(paid, DetectionDetails.Type.HOSTING));
        assertEquals("Example VPN", paid.getDetails().getOperator());

        VpnResult relay = query(loaded, VPNDETECTION_RELAY);
        assertFalse(relay.isVpn());
        assertEquals(Boolean.TRUE, type(relay, DetectionDetails.Type.RELAY));
    }
}
