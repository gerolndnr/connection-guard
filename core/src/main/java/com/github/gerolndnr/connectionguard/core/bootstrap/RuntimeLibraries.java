package com.github.gerolndnr.connectionguard.core.bootstrap;

import javax.net.ssl.HttpsURLConnection;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/** Prepares the thin distribution's libraries before any code that needs them is initialized. */
public final class RuntimeLibraries {
    private static final String MANIFEST = "/META-INF/connection-guard/runtime-libraries.properties";
    private static final int SOCKET_TIMEOUT_MILLIS = 5000;
    private static final int DOWNLOAD_TIMEOUT_SECONDS = 20;
    private static final int MAX_REDIRECTS = 3;

    private RuntimeLibraries() { }

    /** Returns a verified archive, or {@code null} for the all-in-one distribution. */
    public static Path prepare(Path dataDirectory) {
        Properties manifest = new Properties();
        try (InputStream input = RuntimeLibraries.class.getResourceAsStream(MANIFEST)) {
            if (input == null) return null;
            manifest.load(input);
        } catch (IOException | IllegalArgumentException invalid) {
            throw new IllegalStateException("Cannot read the Connection Guard library manifest. Reinstall the plugin JAR.", invalid);
        }
        return prepare(dataDirectory, manifest);
    }

    private static Path prepare(Path dataDirectory, Properties manifest) {
        String file = manifest.getProperty("file", "");
        long size;
        byte[] checksum;
        try {
            size = Long.parseLong(manifest.getProperty("size", ""));
            checksum = Base64.getDecoder().decode(manifest.getProperty("sha256", ""));
            if (!file.matches("connection-guard-\\d+\\.\\d+\\.\\d+(?:-SNAPSHOT)?-libraries\\.jar") ||
                    size <= 0 || checksum.length != 32) {
                throw new IllegalArgumentException("Invalid runtime archive metadata");
            }
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("Invalid Connection Guard library manifest. Reinstall the plugin JAR.", invalid);
        }

        Path archive = dataDirectory.resolve("runtime").resolve(file);
        try {
            if (Files.isRegularFile(archive) && Files.size(archive) == size) {
                try (InputStream input = Files.newInputStream(archive)) {
                    if (verify(input, null, size, checksum, 0)) return archive;
                }
            }
            String url = manifest.getProperty("url", "");
            if (url.isEmpty()) throw new IOException("This build has no automatic library download.");
            download(new URL(url), archive, size, checksum);
            return archive;
        } catch (IOException failure) {
            throw new IllegalStateException("Connection Guard could not load its runtime libraries: " + failure.getMessage()
                    + " Install the matching " + file + " at " + archive + " and restart.", failure);
        }
    }

    private static void download(URL url, Path archive, long size, byte[] checksum) throws IOException {
        Files.createDirectories(archive.getParent());
        Path partial = Files.createTempFile(archive.getParent(), "libraries-", ".part");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DOWNLOAD_TIMEOUT_SECONDS);
        try {
            fetch(url, partial, size, checksum, deadline);
            try {
                Files.move(partial, archive, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(partial, archive, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    private static void fetch(URL url, Path partial, long size, byte[] checksum, long deadline) throws IOException {
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null) {
                throw new IOException("Library downloads and redirects require HTTPS.");
            }
            checkDeadline(deadline);
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(SOCKET_TIMEOUT_MILLIS);
            connection.setReadTimeout(SOCKET_TIMEOUT_MILLIS);
            try {
                int status = connection.getResponseCode();
                String location = connection.getHeaderField("Location");
                if (status >= 300 && status < 400 && location != null) {
                    url = new URL(url, location);
                    continue;
                }
                if (status != 200) throw new IOException("Library download returned HTTP " + status + ".");
                long length = connection.getContentLengthLong();
                if (length >= 0 && length != size) throw new IOException("Library download has the wrong size.");
                try (InputStream input = connection.getInputStream(); OutputStream output = Files.newOutputStream(partial)) {
                    if (!verify(input, output, size, checksum, deadline)) {
                        throw new IOException("Library download failed its size or SHA-256 check.");
                    }
                }
                return;
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many library download redirects.");
    }

    private static boolean verify(InputStream input, OutputStream copy, long size, byte[] checksum, long deadline) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        byte[] buffer = new byte[8192];
        long read = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (deadline != 0) checkDeadline(deadline);
            read += count;
            if (read > size) return false;
            digest.update(buffer, 0, count);
            if (copy != null) copy.write(buffer, 0, count);
        }
        if (deadline != 0) checkDeadline(deadline);
        return read == size && MessageDigest.isEqual(checksum, digest.digest());
    }

    private static void checkDeadline(long deadline) throws SocketTimeoutException {
        if (System.nanoTime() - deadline >= 0) throw new SocketTimeoutException("Library download timed out.");
    }
}
