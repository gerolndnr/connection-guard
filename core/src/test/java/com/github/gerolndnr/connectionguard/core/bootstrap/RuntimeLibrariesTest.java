package com.github.gerolndnr.connectionguard.core.bootstrap;

import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLHandshakeException;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeLibrariesTest {
    private static final String FILE = "connection-guard-0.7.0-libraries.jar";
    private static final String URL = "https://github.com/gerolndnr/connection-guard/releases/download/0.7.0/" + FILE;
    private static final Path ARCHIVE = Paths.get("plugins", "ConnectionGuard", "runtime", FILE);

    @Test
    void everyLanguageHasEveryText() {
        for (String language : Arrays.asList("en", "de", "es")) {
            MessageCatalog messages = MessageCatalog.defaults(language);
            for (String key : RuntimeLibraries.keys()) {
                assertFalse(messages.getString("startup.libraries." + key).isEmpty(), language + " " + key);
            }
        }
    }

    @Test
    void blockIsAlignedLikeTheStartupConsole() {
        List<String> lines = RuntimeLibraries.lines("en", FILE, ARCHIVE, URL,
                new RuntimeLibraries.Problem("startup.libraries.cause-unreachable", "github.com"));
        assertEquals(Arrays.asList(
                "Connection Guard 0.7.0 did not start: it could not load its library file.",
                "Logins are not checked until this is fixed.",
                "  Cause   github.com could not be reached",
                "  Fix     Download " + FILE + " into plugins/ConnectionGuard/runtime/ and restart:",
                "          " + URL,
                "  Or      Use connection-guard-0.7.0-all.jar instead: it contains the libraries and needs no download."), lines);
    }

    @Test
    void labelsAlignInEveryLanguage() {
        for (String language : Arrays.asList("de", "es")) {
            List<String> lines = RuntimeLibraries.lines(language, FILE, ARCHIVE, URL,
                    new RuntimeLibraries.Problem("startup.libraries.cause-http", "github.com", 503));
            int column = lines.get(4).length() - URL.length();
            for (String row : lines.subList(2, lines.size())) {
                assertTrue(row.startsWith("  "), row);
                assertFalse(Character.isWhitespace(row.charAt(column)), language + ": " + row);
                assertTrue(row.substring(column - 3, column).trim().isEmpty(), language + ": " + row);
            }
        }
        assertEquals("  Ursache   github.com hat mit HTTP 503 geantwortet", RuntimeLibraries.lines("de", FILE, ARCHIVE, URL,
                new RuntimeLibraries.Problem("startup.libraries.cause-http", "github.com", 503)).get(2));
    }

    @Test
    void developmentBuildAsksForTheFileAndDamagedJarForAReinstall() {
        List<String> offline = RuntimeLibraries.lines("en", "connection-guard-0.7.0-SNAPSHOT-libraries.jar",
                ARCHIVE.resolveSibling("connection-guard-0.7.0-SNAPSHOT-libraries.jar"), "",
                new RuntimeLibraries.Problem("startup.libraries.cause-offline"));
        assertEquals("Connection Guard 0.7.0-SNAPSHOT did not start: it could not load its library file.", offline.get(0));
        assertEquals("  Fix     Put connection-guard-0.7.0-SNAPSHOT-libraries.jar from the same build into plugins/ConnectionGuard/runtime/, then restart.",
                offline.get(3));
        assertEquals(5, offline.size());

        // A release candidate is not downloaded either: it is measured before its release exists.
        List<String> candidate = RuntimeLibraries.lines("en", "connection-guard-0.7.0-rc.1-libraries.jar",
                ARCHIVE.resolveSibling("connection-guard-0.7.0-rc.1-libraries.jar"), "",
                new RuntimeLibraries.Problem("startup.libraries.cause-offline"));
        assertEquals("Connection Guard 0.7.0-rc.1 did not start: it could not load its library file.", candidate.get(0));
        assertEquals("  Or      Use connection-guard-0.7.0-rc.1-all.jar instead: it contains the libraries and needs no download.",
                candidate.get(4));

        List<String> damaged = RuntimeLibraries.lines("en", null, null, null, new RuntimeLibraries.Problem("startup.libraries.cause-damaged"));
        assertEquals(Arrays.asList(
                "Connection Guard did not start: it could not load its library file.",
                "Logins are not checked until this is fixed.",
                "  Cause   This JAR is damaged: its library list cannot be read",
                "  Fix     Download the plugin JAR again, replace it and restart."), damaged);
    }

    @Test
    void networkFailuresAreNamedForTheOperator() {
        assertCause("startup.libraries.cause-timeout", new SocketTimeoutException("Read timed out"), "github.com", 5);
        assertCause("startup.libraries.cause-slow", new RuntimeLibraries.TooSlow(), "github.com", 20);
        assertCause("startup.libraries.cause-unreachable", new UnknownHostException("github.com"), "github.com");
        assertCause("startup.libraries.cause-unreachable", new ConnectException("Connection refused"), "github.com");
        assertCause("startup.libraries.cause-tls", new SSLHandshakeException("PKIX path building failed"), "github.com");
        assertCause("startup.libraries.cause-other", new FileNotFoundException("x"), "FileNotFoundException");
        // A broken connection: before the answer the host was not reached, afterwards the file stayed incomplete.
        assertCause("startup.libraries.cause-unreachable", new SocketException("Can't connect to SOCKS proxy"), "github.com");
        assertCause("startup.libraries.cause-unreachable", new SocketException("Connection reset"), "github.com");
        assertEquals("startup.libraries.cause-interrupted", RuntimeLibraries.named(new SocketException("Connection reset"), "github.com", true).key);
        assertEquals("startup.libraries.cause-interrupted", RuntimeLibraries.named(new IOException("Premature EOF"), "github.com", true).key);
        assertEquals("startup.libraries.cause-interrupted", RuntimeLibraries.named(new EOFException(), "github.com", true).key);
    }

    private static void assertCause(String key, IOException failure, Object... args) {
        RuntimeLibraries.Problem problem = RuntimeLibraries.named(failure, "github.com", false);
        assertEquals(key, problem.key);
        assertEquals(Arrays.asList(args), Arrays.asList(problem.args));
    }

    @Test
    void languageIsReadWithoutYaml(@TempDir Path data) throws IOException {
        assertEquals("en", RuntimeLibraries.language(data));
        Files.write(data.resolve("config.yml"), Arrays.asList("# message-language: es", "message-language: 'de' # en, de, es"));
        assertEquals("de", RuntimeLibraries.language(data));
        Files.write(data.resolve("config.yml"), Arrays.asList("message-language: es"));
        assertEquals("es", RuntimeLibraries.language(data));
        // An unknown language falls back to English instead of failing the explanation.
        assertEquals("Connection Guard did not start: it could not load its library file.",
                RuntimeLibraries.lines("xx", null, null, null, new RuntimeLibraries.Problem("startup.libraries.cause-damaged")).get(0));
    }

    @Test
    void onlyTheRunningVersionsArchiveStays(@TempDir Path runtime) throws IOException {
        for (String name : Arrays.asList(FILE, "connection-guard-0.6.9-libraries.jar", "connection-guard-0.7.0-SNAPSHOT-libraries.jar",
                "libraries-1.part", "libraries-2.part", "notes.txt")) {
            Files.write(runtime.resolve(name), new byte[] {1});
        }
        Files.setLastModifiedTime(runtime.resolve("libraries-1.part"),
                FileTime.fromMillis(System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)));

        RuntimeLibraries.cleanup(runtime, FILE);
        assertEquals(Arrays.asList(FILE, "libraries-2.part", "notes.txt"), names(runtime));

        RuntimeLibraries.cleanup(runtime, null);
        assertEquals(Arrays.asList("libraries-2.part", "notes.txt"), names(runtime));
        Files.delete(runtime.resolve("libraries-2.part"));
        Files.delete(runtime.resolve("notes.txt"));
        Files.write(runtime.resolve(FILE), new byte[] {1});
        RuntimeLibraries.cleanup(runtime, null);
        assertFalse(Files.exists(runtime));
    }

    private static List<String> names(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(file -> file.getFileName().toString()).sorted().collect(Collectors.toList());
        }
    }
}
