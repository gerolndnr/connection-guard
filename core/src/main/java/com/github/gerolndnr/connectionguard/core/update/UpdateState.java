package com.github.gerolndnr.connectionguard.core.update;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/**
 * Local update state in plugins/ConnectionGuard/updates/state.json: the newest release list seen (a server never goes
 * back to an older list), the version that ran last (to say "updated from"), a prepared update, the operator's choice
 * for automatic preparation, and which staff member saw which notice (hashed, never the UUID).
 */
final class UpdateState {
    static final int MAX_STAFF = 4096;
    enum Auto { OFF, SECURITY, ALL }

    static final class Staged {
        final String version, sha256, from;
        final long at;
        final boolean rollback;
        Staged(String version, String sha256, String from, long at, boolean rollback) {
            this.version = version; this.sha256 = sha256; this.from = from; this.at = at; this.rollback = rollback;
        }
    }

    private final Path file;
    long issued;
    String lastRun;
    Staged staged;
    Auto auto;
    final Map<String, String> staff = new TreeMap<>();

    UpdateState(Path directory) { file = directory.resolve("state.json"); }

    synchronized void load() throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isSymbolicLink(file) || Files.size(file) > 600_000) throw new IOException("Update state is invalid.");
        try {
            JsonObject json = JsonParser.parseString(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)).getAsJsonObject();
            if (json.get("version").getAsInt() != 1) throw new IllegalArgumentException();
            issued = json.has("issued") ? json.get("issued").getAsLong() : 0;
            lastRun = json.has("last_run") ? version(json.get("last_run").getAsString()) : null;
            auto = json.has("auto") ? Auto.valueOf(json.get("auto").getAsString()) : null;
            if (json.has("staged")) {
                JsonObject s = json.getAsJsonObject("staged");
                String sha = s.get("sha256").getAsString();
                if (!sha.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
                staged = new Staged(version(s.get("version").getAsString()), sha, version(s.get("from").getAsString()), s.get("at").getAsLong(),
                        s.has("rollback") && s.get("rollback").getAsBoolean());
            }
            if (json.has("staff")) for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject("staff").entrySet()) {
                if (!entry.getKey().matches("[a-f0-9]{64}") || staff.size() >= MAX_STAFF) throw new IllegalArgumentException();
                String value = entry.getValue().getAsString();
                if (!value.matches("[0-9A-Za-z.-]{1,24}\\|[0-9]{1,6}")) throw new IllegalArgumentException();
                staff.put(entry.getKey(), value);
            }
        } catch (RuntimeException invalid) {
            throw new IOException("Update state is invalid; it starts fresh.");
        }
    }

    synchronized void save() throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("version", 1);
        json.addProperty("issued", issued);
        if (lastRun != null) json.addProperty("last_run", lastRun);
        if (auto != null) json.addProperty("auto", auto.name());
        if (staged != null) {
            JsonObject s = new JsonObject();
            s.addProperty("version", staged.version); s.addProperty("sha256", staged.sha256); s.addProperty("from", staged.from);
            s.addProperty("at", staged.at); if (staged.rollback) s.addProperty("rollback", true);
            json.add("staged", s);
        }
        JsonObject seen = new JsonObject();
        for (Map.Entry<String, String> entry : staff.entrySet()) seen.addProperty(entry.getKey(), entry.getValue());
        json.add("staff", seen);
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".cg-state-", ".tmp");
        try {
            Files.write(temp, json.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
    }

    /** Once per version, and once a day while the notice is urgent. */
    synchronized boolean reserveStaff(UUID uuid, String version, boolean daily, long day) {
        String key = hash(uuid), previous = staff.get(key);
        if (previous != null) {
            int bar = previous.indexOf('|');
            boolean sameVersion = previous.substring(0, bar).equals(version);
            if (sameVersion && (!daily || Long.parseLong(previous.substring(bar + 1)) >= day)) return false;
        } else if (staff.size() >= MAX_STAFF) return false;
        staff.put(key, version + "|" + day);
        return true;
    }

    private static String version(String value) {
        if (value == null || !value.matches("[0-9A-Za-z.-]{1,24}")) throw new IllegalArgumentException();
        return value;
    }

    private static String hash(UUID uuid) {
        MessageDigest digest = UpdateDownloader.sha256();
        return UpdateDownloader.hex(digest.digest(("cg-update-notice-v1:" + uuid).getBytes(StandardCharsets.UTF_8)));
    }
}
