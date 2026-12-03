package com.github.gerolndnr.connectionguard.core.update;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/**
 * config.yml is never rewritten, so new options of an update stay invisible in it. config.reference.yml shows every
 * option of the running version with its default and explanation, refreshed on each start and never read.
 */
final class ConfigReference {
    static final String FILE = "config.reference.yml";
    private ConfigReference() { }

    static void write(Path dataDir, String version) {
        try (InputStream in = ConfigReference.class.getResourceAsStream("/config.yml")) {
            if (in == null) return;
            ByteArrayOutputStream bundled = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int count;
            while ((count = in.read(buffer)) != -1) { if (bundled.size() > 1_000_000) return; bundled.write(buffer, 0, count); }
            String header = "# Reference only, never read: every option of Connection Guard " + version + " with its default.\n"
                    + "# Your settings live in config.yml, which updates never change. Copy what you need from here.\n\n";
            byte[] content = (header + new String(bundled.toByteArray(), StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
            Path target = dataDir.resolve(FILE);
            if (Files.isSymbolicLink(target)) return;
            if (Files.isRegularFile(target) && java.util.Arrays.equals(Files.readAllBytes(target), content)) return;
            Files.createDirectories(dataDir);
            Path temp = Files.createTempFile(dataDir, ".cg-reference-", ".tmp");
            try {
                Files.write(temp, content, StandardOpenOption.TRUNCATE_EXISTING);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException | RuntimeException unwritable) { /* A reference file is a convenience; never fail a start over it. */ }
    }
}
