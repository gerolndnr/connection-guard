package com.github.gerolndnr.connectionguard.core.update;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** A loopback release host with its own test signing key: serves releases.json, its signature and JARs. */
final class ReleaseFixture implements Closeable {
    final KeyPair key;
    final HttpServer server;
    final Map<String, byte[]> files = new ConcurrentHashMap<>();
    final List<String> requests = Collections.synchronizedList(new ArrayList<String>());

    ReleaseFixture() throws Exception {
        key = keyPair();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath().substring(1);
            requests.add(path);
            byte[] body = files.get(path);
            if (body == null) { exchange.sendResponseHeaders(404, -1); exchange.close(); return; }
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
        });
        server.start();
    }

    String base() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/"; }

    static KeyPair keyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    static String pem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }

    static byte[] sign(PrivateKey key, byte[] data) throws GeneralSecurityException {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(key); signer.update(data);
        return (Base64.getEncoder().encodeToString(signer.sign()) + "\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** Publishes a signed list. */
    void publish(String json) throws GeneralSecurityException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        files.put("releases.json", bytes);
        files.put("releases.json.sig", sign(key.getPrivate(), bytes));
    }

    Path trustFile(Path directory) throws IOException {
        Path file = directory.resolve("trust.pem");
        Files.write(file, pem(key.getPublic()).getBytes(StandardCharsets.US_ASCII));
        return file;
    }

    /** A JAR that looks like Connection Guard to the duplicate check. */
    static byte[] jar(String version) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("plugin.yml"));
            zip.write(("name: ConnectionGuard\nversion: '" + version + "'\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("padding.bin"));
            byte[] padding = new byte[4096]; new Random(version.hashCode()).nextBytes(padding); zip.write(padding);
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    static String sha256(byte[] bytes) { return UpdateDownloader.hex(UpdateDownloader.sha256().digest(bytes)); }

    /** One release entry; extra is spliced in as additional JSON members. */
    static String release(String version, String channel, String severity, byte[] jar, String url, String extra) {
        return "{\"version\":\"" + version + "\",\"channel\":\"" + channel + "\",\"published\":\"2026-12-10\",\"severity\":\"" + severity
                + "\",\"min_java\":8,\"jar\":{\"name\":\"connection-guard-" + version + "-all.jar\",\"size\":" + jar.length + ",\"sha256\":\""
                + sha256(jar) + "\",\"urls\":[\"" + url + "\"]},\"notes\":{\"en\":[\"Note for " + version + "\"],\"de\":[\"Hinweis zu " + version + "\"]}"
                + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    static String index(String issued, String... releases) {
        return "{\"schema\":1,\"issued\":\"" + issued + "\",\"releases\":[" + String.join(",", releases) + "]}";
    }

    @Override public void close() { server.stop(0); }
}
