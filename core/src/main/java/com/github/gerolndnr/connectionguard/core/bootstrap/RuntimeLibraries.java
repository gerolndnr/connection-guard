package com.github.gerolndnr.connectionguard.core.bootstrap;

import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prepares the thin distribution's libraries before any code that needs them is initialized. Uses only the JDK: nothing
 * else is on the classpath yet. Keeps exactly the archive of the running version in {@code runtime/}.
 */
public final class RuntimeLibraries {
    private static final String MANIFEST = "/META-INF/connection-guard/runtime-libraries.properties";
    private static final int SOCKET_TIMEOUT_MILLIS = 5000;
    static final int DOWNLOAD_TIMEOUT_SECONDS = 20;
    private static final int MAX_REDIRECTS = 3;
    private static final Pattern ARCHIVE = Pattern.compile("connection-guard-(\\d+\\.\\d+\\.\\d+(?:-SNAPSHOT|-(?:beta|rc)\\.\\d+)?)-libraries\\.jar");
    private static final Pattern PARTIAL = Pattern.compile("libraries-.*\\.part");
    /** A download of another start still in progress is younger than this; older partial files are leftovers. */
    private static final long PARTIAL_MAX_AGE_MILLIS = TimeUnit.MINUTES.toMillis(10);
    private static final Pattern LANGUAGE = Pattern.compile("message-language:\\s*['\"]?([A-Za-z_-]{2,16})['\"]?\\s*(#.*)?");

    private RuntimeLibraries() { }

    /**
     * The plugin cannot start without its libraries. Carries the console lines that say why and what to do, in the
     * server's language; the platform logs them as an error and leaves the plugin off, without a stack trace.
     */
    public static final class Unavailable extends IllegalStateException {
        private final List<String> lines;

        Unavailable(List<String> lines, Throwable cause) {
            super(String.join(System.lineSeparator(), lines), cause);
            this.lines = Collections.unmodifiableList(new ArrayList<>(lines));
        }

        public List<String> lines() { return lines; }
    }

    /** A failure named for the operator: a message key (startup.libraries.cause-*) and its arguments. */
    static final class Problem extends IOException {
        final String key;
        final transient Object[] args;

        Problem(String key, Object... args) {
            super(key);
            this.key = key; this.args = args;
        }
    }

    /** Returns a verified archive, or {@code null} for the all-in-one distribution. */
    public static Path prepare(Path dataDirectory) {
        Properties manifest = new Properties();
        try (InputStream input = RuntimeLibraries.class.getResourceAsStream(MANIFEST)) {
            if (input == null) {
                // The standalone JAR carries the libraries; archives left from a thin build are no longer used.
                cleanup(dataDirectory.resolve("runtime"), null);
                return null;
            }
            manifest.load(input);
        } catch (IOException | IllegalArgumentException invalid) {
            throw unavailable(dataDirectory, null, null, null, new Problem("startup.libraries.cause-damaged"));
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
            if (!ARCHIVE.matcher(file).matches() || size <= 0 || checksum.length != 32) {
                throw new IllegalArgumentException("Invalid runtime archive metadata");
            }
        } catch (IllegalArgumentException invalid) {
            throw unavailable(dataDirectory, null, null, null, new Problem("startup.libraries.cause-damaged"));
        }

        Path archive = dataDirectory.resolve("runtime").resolve(file);
        String url = manifest.getProperty("url", "");
        try {
            if (Files.isRegularFile(archive) && Files.size(archive) == size) {
                try (InputStream input = Files.newInputStream(archive)) {
                    if (verify(input, null, size, checksum, 0)) {
                        cleanup(archive.getParent(), file);
                        return archive;
                    }
                }
            }
            if (url.isEmpty()) throw new Problem("startup.libraries.cause-offline");
            URL source;
            try { source = new URL(url); }
            catch (java.net.MalformedURLException malformed) { throw new Problem("startup.libraries.cause-damaged"); }
            download(source, archive, size, checksum);
            cleanup(archive.getParent(), file);
            return archive;
        } catch (IOException failure) {
            throw unavailable(dataDirectory, file, archive, url, failure);
        }
    }

    /**
     * Deletes library archives of other versions ({@code keep} null: all of them) and partial downloads that no start
     * is still writing. Best effort: a file that cannot be deleted stays and is tried again at the next start.
     */
    static void cleanup(Path runtime, String keep) {
        if (!Files.isDirectory(runtime)) return;
        long now = System.currentTimeMillis();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(runtime)) {
            for (Path candidate : files) {
                String name = candidate.getFileName().toString();
                try {
                    if (ARCHIVE.matcher(name).matches() && !name.equals(keep)) Files.deleteIfExists(candidate);
                    else if (PARTIAL.matcher(name).matches()
                            && now - Files.getLastModifiedTime(candidate).toMillis() > PARTIAL_MAX_AGE_MILLIS) Files.deleteIfExists(candidate);
                } catch (IOException | SecurityException ignored) {
                    // Left for the next start.
                }
            }
        } catch (IOException | SecurityException ignored) {
            return;
        }
        if (keep == null) {
            try { Files.deleteIfExists(runtime); }
            catch (IOException | SecurityException notEmpty) { /* other files are the operator's */ }
        }
    }

    private static void download(URL url, Path archive, long size, byte[] checksum) throws IOException {
        Path partial;
        try {
            Files.createDirectories(archive.getParent());
            partial = Files.createTempFile(archive.getParent(), "libraries-", ".part");
        } catch (FileSystemException unwritable) {
            throw new Problem("startup.libraries.cause-file", display(archive.getParent()));
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DOWNLOAD_TIMEOUT_SECONDS);
        try {
            fetch(url, partial, size, checksum, deadline);
            try {
                Files.move(partial, archive, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(partial, archive, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (FileSystemException unwritable) {
            throw new Problem("startup.libraries.cause-file", display(archive.getParent()));
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    private static void fetch(URL url, Path partial, long size, byte[] checksum, long deadline) throws IOException {
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null) throw new Problem("startup.libraries.cause-https");
            String host = url.getHost();
            boolean receiving = false;
            try {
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
                    if (status != 200) throw new Problem("startup.libraries.cause-http", host, status);
                    long length = connection.getContentLengthLong();
                    if (length >= 0 && length != size) throw new Problem("startup.libraries.cause-mismatch");
                    receiving = true;
                    try (InputStream input = connection.getInputStream(); OutputStream output = Files.newOutputStream(partial)) {
                        if (!verify(input, output, size, checksum, deadline)) throw new Problem("startup.libraries.cause-mismatch");
                    }
                    return;
                } finally {
                    connection.disconnect();
                }
            } catch (Problem named) {
                throw named;
            } catch (FileSystemException unwritable) {
                throw unwritable;
            } catch (IOException failed) {
                throw named(failed, host, receiving);
            }
        }
        throw new Problem("startup.libraries.cause-redirects", url.getHost());
    }

    /**
     * Network failures by what the operator can do about them; the Java message is not shown. {@code receiving}: the
     * host had answered and the file was coming in.
     */
    static Problem named(IOException failed, String host, boolean receiving) {
        if (failed instanceof TooSlow) return new Problem("startup.libraries.cause-slow", host, DOWNLOAD_TIMEOUT_SECONDS);
        if (failed instanceof SocketTimeoutException) return new Problem("startup.libraries.cause-timeout", host, SOCKET_TIMEOUT_MILLIS / 1000);
        if (failed instanceof SSLException) return new Problem("startup.libraries.cause-tls", host);
        if (failed instanceof UnknownHostException || failed instanceof ConnectException || failed instanceof NoRouteToHostException)
            return new Problem("startup.libraries.cause-unreachable", host);
        // A connection that breaks: before an answer the host was not reached (a proxy, a firewall), afterwards the
        // file stayed incomplete ("Premature EOF" is a plain IOException).
        if (failed instanceof SocketException || failed instanceof EOFException || failed.getClass() == IOException.class)
            return new Problem(receiving ? "startup.libraries.cause-interrupted" : "startup.libraries.cause-unreachable", host);
        return new Problem("startup.libraries.cause-other", failed.getClass().getSimpleName());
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
        if (System.nanoTime() - deadline >= 0) throw new TooSlow();
    }

    /** The whole download took longer than {@link #DOWNLOAD_TIMEOUT_SECONDS}, although the host kept answering. */
    static final class TooSlow extends SocketTimeoutException {
        TooSlow() { super("Library download timed out."); }
    }

    // ---- what the operator reads ---------------------------------------------------------------------------------

    private static Unavailable unavailable(Path dataDirectory, String file, Path archive, String url, IOException failure) {
        Problem problem = failure instanceof Problem ? (Problem) failure
                : failure instanceof FileSystemException && archive != null ? new Problem("startup.libraries.cause-file", display(archive.getParent()))
                : named(failure, url == null || url.isEmpty() ? "github.com" : host(url), false);
        return new Unavailable(lines(language(dataDirectory), file, archive, url, problem), failure);
    }

    /**
     * The block, aligned like the startup console:
     * <pre>
     * Connection Guard 0.7.0 did not start: it could not load its library file.
     * Logins are not checked until this is fixed.
     *   Cause   github.com could not be reached
     *   Fix     Download connection-guard-0.7.0-libraries.jar into plugins/ConnectionGuard/runtime/ and restart:
     *           https://github.com/gerolndnr/connection-guard/releases/download/0.7.0/connection-guard-0.7.0-libraries.jar
     *   Or      Use connection-guard-0.7.0-all.jar instead: it contains the libraries and needs no download.
     * </pre>
     */
    static List<String> lines(String language, String file, Path archive, String url, Problem problem) {
        MessageCatalog messages;
        try { messages = MessageCatalog.defaults(language); }
        catch (RuntimeException unknown) { messages = MessageCatalog.defaults("en"); }
        String version = null;
        if (file != null) {
            Matcher matcher = ARCHIVE.matcher(file);
            if (matcher.matches()) version = matcher.group(1);
        }
        List<String> out = new ArrayList<>();
        out.add(messages.text("startup.libraries.headline", version == null ? "" : " " + version));
        out.add(messages.getString("startup.libraries.unprotected"));
        String cause = messages.text(problem.key, problem.args);
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {messages.getString("startup.libraries.label-cause"), cause});
        if (version == null) {
            rows.add(new String[] {messages.getString("startup.libraries.label-fix"), messages.getString("startup.libraries.fix-reinstall")});
        } else {
            String folder = display(archive.getParent());
            if (url == null || url.isEmpty()) {
                rows.add(new String[] {messages.getString("startup.libraries.label-fix"), messages.text("startup.libraries.fix-copy", file, folder)});
            } else {
                rows.add(new String[] {messages.getString("startup.libraries.label-fix"), messages.text("startup.libraries.fix-download", file, folder)});
                rows.add(new String[] {"", url});
            }
            rows.add(new String[] {messages.getString("startup.libraries.label-or"),
                    messages.text("startup.libraries.or-standalone", "connection-guard-" + version + "-all.jar")});
        }
        int width = 0;
        for (String[] row : rows) width = Math.max(width, row[0].length());
        for (String[] row : rows) {
            StringBuilder line = new StringBuilder("  ").append(row[0]);
            for (int n = row[0].length(); n < width + 3; n++) line.append(' ');
            out.add(line.append(row[1]).toString());
        }
        return out;
    }

    /** message-language from config.yml, read as plain text: YAML is one of the libraries that are missing. */
    static String language(Path dataDirectory) {
        Path config = dataDirectory.resolve("config.yml");
        if (!Files.isRegularFile(config)) return "en";
        try (BufferedReader reader = Files.newBufferedReader(config, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = LANGUAGE.matcher(line);
                if (matcher.matches()) return matcher.group(1);
            }
        } catch (IOException | RuntimeException unreadable) {
            return "en";
        }
        return "en";
    }

    /** The folder as the operator finds it: relative to the server directory when it lies inside it, with a slash. */
    static String display(Path folder) {
        Path shown = folder;
        try {
            Path server = real(Paths.get("").toAbsolutePath().normalize());
            Path absolute = real(folder.toAbsolutePath().normalize());
            if (absolute.startsWith(server) && !absolute.equals(server)) shown = server.relativize(absolute);
        } catch (RuntimeException unknown) {
            shown = folder;
        }
        String text = shown.toString().replace('\\', '/');
        return text.endsWith("/") ? text : text + "/";
    }

    /** Resolves links in the part that exists (e.g. /var to /private/var on macOS); the folder may not exist yet. */
    private static Path real(Path path) {
        Path existing = path;
        while (existing != null && !Files.exists(existing)) existing = existing.getParent();
        if (existing == null) return path;
        try { return existing.toRealPath().resolve(existing.relativize(path)); }
        catch (IOException | SecurityException unknown) { return path; }
    }

    private static String host(String url) {
        try { return new URL(url).getHost(); }
        catch (IOException malformed) { return "github.com"; }
    }

    static List<String> keys() {
        return Arrays.asList("headline", "unprotected", "label-cause", "label-fix", "label-or", "fix-download", "fix-copy",
                "fix-reinstall", "or-standalone", "cause-timeout", "cause-slow", "cause-unreachable", "cause-tls", "cause-http", "cause-mismatch",
                "cause-https", "cause-redirects", "cause-file", "cause-offline", "cause-damaged", "cause-interrupted", "cause-other");
    }
}
