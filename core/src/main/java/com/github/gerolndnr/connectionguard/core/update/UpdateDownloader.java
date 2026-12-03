package com.github.gerolndnr.connectionguard.core.update;

import okhttp3.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Fetches the release list and a release JAR. Every hop, redirects included, must stay on an allowed HTTPS host;
 * a JAR is kept only if its size and SHA-256 equal the signed release list. Nothing half-written ever lands in plugins/.
 */
final class UpdateDownloader {
    static final long MAX_BYTES = 64L * 1024 * 1024;
    static final Set<String> DOWNLOAD_HOSTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com", "cdn.modrinth.com")));
    private final OkHttpClient client;
    private final Set<String> hosts;
    private final boolean loopback;
    private final String userAgent;

    UpdateDownloader(Set<String> hosts, boolean loopback, String userAgent) {
        this.hosts = hosts; this.loopback = loopback; this.userAgent = userAgent;
        this.client = new OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(180, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(false)
                .addNetworkInterceptor(chain -> {
                    if (!allowed(chain.request().url())) throw new UpdateProblem("update.problem.host", chain.request().url().host());
                    return chain.proceed(chain.request());
                }).build();
    }

    boolean allowed(HttpUrl url) {
        if (loopback) return url.scheme().equals("http") && url.host().equals("127.0.0.1");
        return url.scheme().equals("https") && hosts.contains(url.host()) && url.username().isEmpty() && url.password().isEmpty();
    }

    /** A small file (the release list or its signature), bounded. */
    byte[] small(HttpUrl url, int limit) throws IOException {
        if (!allowed(url)) throw new UpdateProblem("update.problem.host", url.host());
        try (Response response = client.newCall(new Request.Builder().url(url).header("User-Agent", userAgent).build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new UpdateProblem("update.problem.http", url.host(), response.code());
            if (response.body().contentLength() > limit) throw new UpdateProblem("update.problem.too-large");
            return read(response.body().byteStream(), limit);
        }
    }

    /** Downloads the JAR into {@code directory}; returns the verified file, named after its SHA-256. */
    Path jar(ReleaseIndex.Jar jar, Path directory) throws IOException {
        IOException last = new UpdateProblem("update.problem.host", "-");
        for (String address : jar.urls) {
            HttpUrl url = HttpUrl.parse(address);
            if (url == null || !allowed(url)) { last = new UpdateProblem("update.problem.host", url == null ? "-" : url.host()); continue; }
            try { return attempt(url, jar, directory); }
            catch (Mismatch mismatch) { throw mismatch; }
            catch (IOException failed) { last = failed; }
        }
        throw last;
    }

    static final class Mismatch extends IOException { Mismatch(String message) { super(message); } }

    private Path attempt(HttpUrl url, ReleaseIndex.Jar jar, Path directory) throws IOException {
        Files.createDirectories(directory);
        Path part = Files.createTempFile(directory, ".cg-download-", ".part");
        try (Response response = client.newCall(new Request.Builder().url(url).header("User-Agent", userAgent).build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new UpdateProblem("update.problem.http", url.host(), response.code());
            long announced = response.body().contentLength();
            if (announced >= 0 && announced != jar.size) throw new Mismatch("The download has a different size than the signed release list.");
            MessageDigest digest = sha256();
            long total = 0;
            try (InputStream in = response.body().byteStream(); OutputStream out = Files.newOutputStream(part, StandardOpenOption.TRUNCATE_EXISTING)) {
                byte[] buffer = new byte[65536]; int count;
                while ((count = in.read(buffer)) != -1) {
                    total += count;
                    if (total > jar.size) throw new Mismatch("The download is larger than the signed release list.");
                    digest.update(buffer, 0, count); out.write(buffer, 0, count);
                }
            }
            if (total != jar.size) throw new Mismatch("The download is smaller than the signed release list.");
            if (!hex(digest.digest()).equals(jar.sha256)) throw new Mismatch("The download does not match the signed SHA-256.");
            Path verified = directory.resolve(jar.sha256 + ".jar");
            Files.move(part, verified, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return verified;
        } finally { Files.deleteIfExists(part); }
    }

    static String sha256(Path file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[65536]; int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        return hex(digest.digest());
    }

    static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable."); }
    }

    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return out.toString();
    }

    private static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int count;
        while ((count = input.read(buffer)) != -1) {
            if (count > limit - out.size()) throw new UpdateProblem("update.problem.too-large");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }
}
