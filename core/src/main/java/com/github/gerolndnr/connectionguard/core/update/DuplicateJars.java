package com.github.gerolndnr.connectionguard.core.update;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Other Connection Guard JARs next to the running one. With two, Paper loads only one of them ("Ambiguous plugin
 * name") and not necessarily the newer; proxies refuse the duplicate id. Reads only the small descriptor entries.
 */
final class DuplicateJars {
    private DuplicateJars() { }

    static List<String> find(Path running) {
        if (running == null || running.getParent() == null) return Collections.emptyList();
        List<String> found = new ArrayList<>();
        try (DirectoryStream<Path> jars = Files.newDirectoryStream(running.getParent(), "*.jar")) {
            int scanned = 0;
            for (Path jar : jars) {
                if (++scanned > 400) break;
                if (jar.toAbsolutePath().normalize().equals(running) || !Files.isRegularFile(jar, LinkOption.NOFOLLOW_LINKS)) continue;
                if (isConnectionGuard(jar)) found.add(jar.getFileName().toString());
            }
        } catch (IOException | RuntimeException unreadable) { return Collections.emptyList(); }
        Collections.sort(found);
        return found;
    }

    static boolean isConnectionGuard(Path jar) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            String velocity = entry(zip, "velocity-plugin.json");
            if (velocity != null && velocity.replace(" ", "").contains("\"id\":\"connectionguard\"")) return true;
            for (String descriptor : new String[]{"plugin.yml", "paper-plugin.yml", "bungee.yml"}) {
                String text = entry(zip, descriptor);
                if (text == null) continue;
                for (String line : text.split("\n"))
                    if (line.trim().matches("name:\\s*['\"]?ConnectionGuard['\"]?")) return true;
            }
            return false;
        } catch (IOException | RuntimeException notAJar) { return false; }
    }

    private static String entry(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.getSize() > 65536) return null;
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int count;
            while ((count = in.read(buffer)) != -1) { if (out.size() + count > 65536) return null; out.write(buffer, 0, count); }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
