package com.github.gerolndnr.connectionguard.core.probe;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Cipher;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/**
 * Experimental, observe-only session check (part of the connection probe on Velocity). After the proxy has authenticated
 * a player with Mojang, it asks Mojang's session server once more, this time with the address the player connects from:
 * the request Velocity itself makes with {@code prevent-client-proxy-connections}. When the join was registered from
 * another network than the game connection comes from, the game traffic took another path than the launcher's request
 * to Mojang: a SOCKS or game proxy, bots behind proxy lists, or a service that joins on the player's behalf. A VPN for
 * the whole device does not show, because both go through it. It never blocks a login and never changes a verdict.
 *
 * <p>Whether Mojang answers a second request for the same join is not documented, so every result is unambiguous:
 * {@link Result#MATCH} needs a profile for the request with the address; {@link Result#MISMATCH} needs a refusal with
 * the address and then a profile without it; two refusals are {@link Result#UNKNOWN} (the join was used up or expired).
 * At most {@link #PER_MINUTE} checks a minute, one at a time, and any error, refusal by rate limit or server error pauses
 * the check (doubling up to six hours), so it never competes with the proxy's own logins for Mojang's limits.</p>
 */
public final class SessionCheck {
    public enum Result { MATCH, MISMATCH, UNKNOWN, ERROR, SKIPPED, ENFORCED }

    public static final String DEFAULT_URL = "https://sessionserver.mojang.com/session/minecraft/hasJoined";
    public static final int PER_MINUTE = 60, BURST = 10;
    static final long FIRST_PAUSE_MILLIS = 10 * 60_000L, MAX_PAUSE_MILLIS = 6 * 3_600_000L;
    private static final int TIMEOUT_MILLIS = 5_000, MAX_BODY = 16 * 1024;

    private final String url, userAgent;
    private final DoubleSupplier share;
    private final ExecutorService executor;
    private final Map<Result, AtomicLong> results = new EnumMap<>(Result.class);
    private final Object bucketLock = new Object();
    private double tokens = BURST;
    private long refilledAt = System.nanoTime();
    private volatile long pausedUntil;
    private long pause = FIRST_PAUSE_MILLIS;
    private volatile String lastError;

    /**
     * @param url the hasJoined endpoint; the proxy's own {@code mojang.sessionserver} property, so a server with another
     *            session server is checked against the same one
     * @param share the share of logins to check (0..1), from the cloud; anything else counts as 1
     */
    public SessionCheck(String url, String userAgent, DoubleSupplier share) {
        this.url = url; this.userAgent = userAgent; this.share = share;
        this.executor = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), work -> {
            Thread thread = new Thread(work, "ConnectionGuard-probe-session"); thread.setDaemon(true); return thread;
        });
        for (Result result : Result.values()) results.put(result, new AtomicLong());
    }

    /** The URL Velocity uses: {@code -Dmojang.sessionserver} or Mojang's. */
    public static String proxyUrl() {
        try { return System.getProperty("mojang.sessionserver", DEFAULT_URL); } catch (SecurityException denied) { return DEFAULT_URL; }
    }

    /** The server hash both sides send to Mojang: SHA-1 over the shared secret and the proxy's public key, as signed hex. */
    public static String serverId(byte[] sharedSecret, PublicKey key) throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        digest.update(sharedSecret);
        digest.update(key.getEncoded());
        return signedHex(digest.digest());
    }
    /** Minecraft's notation: the digest as a signed big-endian number in hex ("-7c9d…" for a negative one). */
    static String signedHex(byte[] digest) { return new BigInteger(digest).toString(16); }

    /** Decrypts the client's shared secret with the proxy's key pair, hashes it and wipes it. */
    public static String serverId(KeyPair keys, byte[] encryptedSecret) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("RSA");
        cipher.init(Cipher.DECRYPT_MODE, keys.getPrivate());
        byte[] secret = cipher.doFinal(encryptedSecret);
        try { return serverId(secret, keys.getPublic()); } finally { Arrays.fill(secret, (byte) 0); }
    }

    /** Records a result that needed no request (the proxy enforces the check itself). */
    public void count(Result result) { results.get(result).incrementAndGet(); }

    /** Queues one check; {@code done} gets the result on the check's thread, or at once when it is skipped. */
    public void submit(String username, String serverId, String ip, UUID expected, Consumer<Result> done) {
        long now = System.currentTimeMillis();
        double wanted = share.getAsDouble();
        if (!(wanted >= 0 && wanted <= 1)) wanted = 1;
        if (now < pausedUntil || wanted < 1 && ThreadLocalRandom.current().nextDouble() >= wanted || !token()) { finish(Result.SKIPPED, done); return; }
        try { executor.execute(() -> finish(check(username, serverId, ip, expected), done)); }
        catch (RejectedExecutionException full) { finish(Result.SKIPPED, done); }
    }

    private void finish(Result result, Consumer<Result> done) {
        results.get(result).incrementAndGet();
        try { done.accept(result); } catch (RuntimeException ignored) { /* the probe forgot the login */ }
    }

    private boolean token() {
        synchronized (bucketLock) {
            long now = System.nanoTime();
            tokens = Math.min(BURST, tokens + (now - refilledAt) / 60e9 * PER_MINUTE);
            refilledAt = now;
            if (tokens < 1) return false;
            tokens--;
            return true;
        }
    }

    Result check(String username, String serverId, String ip, UUID expected) {
        try {
            Reply withAddress = get(username, serverId, ip);
            if (withAddress.failed()) return failed(withAddress);
            if (withAddress.profile != null) { succeeded(); return expected.equals(withAddress.profile) ? Result.MATCH : Result.UNKNOWN; }
            Reply without = get(username, serverId, null);
            if (without.failed()) return failed(without);
            succeeded();
            return without.profile != null && expected.equals(without.profile) ? Result.MISMATCH : Result.UNKNOWN;
        } catch (IOException | RuntimeException unreachable) {
            return failed(new Reply(-1, null, null, unreachable.getClass().getSimpleName()));
        }
    }

    private void succeeded() { synchronized (bucketLock) { pause = FIRST_PAUSE_MILLIS; } }

    private Result failed(Reply reply) {
        long wait;
        synchronized (bucketLock) {
            wait = reply.retryAfterMillis != null ? Math.min(MAX_PAUSE_MILLIS, Math.max(reply.retryAfterMillis, FIRST_PAUSE_MILLIS)) : pause;
            pause = Math.min(MAX_PAUSE_MILLIS, Math.max(pause, wait) * 2);
        }
        pausedUntil = System.currentTimeMillis() + wait;
        lastError = (reply.status < 0 ? reply.error : "HTTP " + reply.status) + ", paused " + wait / 60_000 + " min";
        return Result.ERROR;
    }

    private Reply get(String username, String serverId, String ip) throws IOException {
        String query = "?username=" + encode(username) + "&serverId=" + encode(serverId) + (ip == null ? "" : "&ip=" + encode(ip));
        HttpURLConnection connection = (HttpURLConnection) new URL(url + query).openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MILLIS);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", userAgent);
            int status = connection.getResponseCode();
            if (status == 204) return new Reply(status, null, null, null);
            if (status != 200) return new Reply(status, null, retryAfter(connection.getHeaderField("Retry-After")), null);
            String body = read(connection.getInputStream());
            if (body.trim().isEmpty()) return new Reply(204, null, null, null);
            JsonObject profile = JsonParser.parseString(body).getAsJsonObject();
            return new Reply(status, uuid(profile.get("id").getAsString()), null, null);
        } finally {
            connection.disconnect();
        }
    }

    private static String encode(String value) throws IOException { return URLEncoder.encode(value, "UTF-8"); }
    private static String read(InputStream in) throws IOException {
        try (InputStream input = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) > 0; ) {
                if (out.size() + n > MAX_BODY) throw new IOException("response too large");
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
    static UUID uuid(String undashed) {
        String id = undashed.replace("-", "");
        if (!id.matches("[0-9a-fA-F]{32}")) throw new IllegalArgumentException("not a profile id");
        return new UUID(Long.parseUnsignedLong(id.substring(0, 16), 16), Long.parseUnsignedLong(id.substring(16), 16));
    }
    static Long retryAfter(String header) {
        if (header == null || !header.trim().matches("\\d{1,7}")) return null;
        return Long.parseLong(header.trim()) * 1000;
    }

    public boolean paused() { return System.currentTimeMillis() < pausedUntil; }
    public long total(Result result) { return results.get(result).get(); }

    public String describe() {
        StringBuilder line = new StringBuilder("Session check (asks Mojang once more, with the player's address):");
        results.forEach((result, n) -> line.append(' ').append(result.name().toLowerCase(Locale.ROOT)).append('=').append(n.get()));
        double wanted = share.getAsDouble();
        if (wanted >= 0 && wanted < 1) line.append(" share=").append(String.format(Locale.ROOT, "%.2f", wanted));
        if (paused()) line.append(" paused for ").append((pausedUntil - System.currentTimeMillis() + 59_999) / 60_000).append(" min");
        if (lastError != null) line.append(" (last error: ").append(lastError).append(')');
        return line.toString();
    }

    public void close() { executor.shutdownNow(); }

    private static final class Reply {
        final int status; final UUID profile; final Long retryAfterMillis; final String error;
        Reply(int status, UUID profile, Long retryAfterMillis, String error) {
            this.status = status; this.profile = profile; this.retryAfterMillis = retryAfterMillis; this.error = error;
        }
        boolean failed() { return status != 200 && status != 204; }
    }
}
