package com.github.gerolndnr.connectionguard.core.update;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * The signed list of releases (releases.json). Only read after its signature was verified; still bounded and checked
 * field by field, because a server must never print or download something the format does not allow.
 * Unknown fields are ignored, so a later plugin can add fields without breaking older ones.
 */
public final class ReleaseIndex {
    public static final int MAX_BYTES = 262144;
    public enum Channel { STABLE, BETA }
    /** How loudly a release asks to be installed. */
    public enum Severity { NORMAL, RECOMMENDED, SECURITY, CRITICAL;
        public boolean urgent() { return this == SECURITY || this == CRITICAL; } }

    public static final class Jar {
        public final String name, sha256;
        public final long size;
        public final List<String> urls;
        Jar(String name, long size, String sha256, List<String> urls) { this.name = name; this.size = size; this.sha256 = sha256; this.urls = urls; }
    }

    public static final class ConfigChange {
        public final String key, defaultValue;
        final Map<String, String> note;
        ConfigChange(String key, String defaultValue, Map<String, String> note) { this.key = key; this.defaultValue = defaultValue; this.note = note; }
        public String note(String language) { return localized(note, language); }
    }

    public static final class Release {
        public final Version version;
        public final Channel channel;
        public final String published;
        public final Severity severity;
        public final int minJava;
        public final Jar jar;
        /** Going back from this release to that version or newer keeps local data readable; null: not declared. */
        public final Version rollbackSafeTo;
        /** Non-null when this release was withdrawn; then {@link #use} names the version to install instead. */
        final Map<String, String> withdrawnReason;
        public final Version use;
        final Map<String, List<String>> notes;
        public final List<ConfigChange> config;
        Release(Version version, Channel channel, String published, Severity severity, int minJava, Jar jar, Version rollbackSafeTo,
                Map<String, String> withdrawnReason, Version use, Map<String, List<String>> notes, List<ConfigChange> config) {
            this.version = version; this.channel = channel; this.published = published; this.severity = severity; this.minJava = minJava;
            this.jar = jar; this.rollbackSafeTo = rollbackSafeTo; this.withdrawnReason = withdrawnReason; this.use = use; this.notes = notes; this.config = config;
        }
        public boolean withdrawn() { return withdrawnReason != null; }
        public String withdrawnReason(String language) { return localized(withdrawnReason, language); }
        public List<String> notes(String language) {
            List<String> chosen = notes.get(language);
            return chosen != null ? chosen : notes.getOrDefault("en", Collections.<String>emptyList());
        }
    }

    public final long issued;
    public final List<Release> releases;

    private ReleaseIndex(long issued, List<Release> releases) { this.issued = issued; this.releases = releases; }

    public Optional<Release> find(Version version) {
        for (Release release : releases) if (release.version.equals(version)) return Optional.of(release);
        return Optional.empty();
    }

    /** The newest release on this channel (beta also sees stable) that is not withdrawn. */
    public Optional<Release> latest(Channel channel) {
        Release best = null;
        for (Release release : releases) {
            if (release.withdrawn() || channel == Channel.STABLE && release.channel != Channel.STABLE) continue;
            if (best == null || release.version.newerThan(best.version)) best = release;
        }
        return Optional.ofNullable(best);
    }

    /** Releases after {@code from} up to and including {@code to}, oldest first. */
    public List<Release> between(Version from, Version to) {
        List<Release> result = new ArrayList<>();
        for (Release release : releases) if (release.version.newerThan(from) && !release.version.newerThan(to)) result.add(release);
        result.sort(Comparator.comparing(release -> release.version));
        return result;
    }

    public static ReleaseIndex parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("Release list is empty or too large.");
        try {
            JsonObject json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            if (integer(json, "schema", 1, 1000) < 1) throw new IllegalArgumentException();
            long issued = instant(text(json, "issued", 40));
            JsonArray array = json.getAsJsonArray("releases");
            if (array == null || array.size() > 500) throw new IllegalArgumentException();
            List<Release> releases = new ArrayList<>();
            Set<Version> seen = new HashSet<>();
            for (JsonElement element : array) {
                Release release = release(element.getAsJsonObject());
                if (!seen.add(release.version)) throw new IllegalArgumentException();
                releases.add(release);
            }
            return new ReleaseIndex(issued, Collections.unmodifiableList(releases));
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Release list is invalid.");
        }
    }

    private static Release release(JsonObject json) {
        Version version = Version.parse(text(json, "version", 24));
        Channel channel = Channel.valueOf(text(json, "channel", 10).toUpperCase(Locale.ROOT));
        if (channel == Channel.STABLE == version.prerelease()) throw new IllegalArgumentException();
        String published = text(json, "published", 10);
        if (!published.matches("20[0-9]{2}-[01][0-9]-[0-3][0-9]")) throw new IllegalArgumentException();
        Severity severity = Severity.valueOf(text(json, "severity", 12).toUpperCase(Locale.ROOT));
        int minJava = integer(json, "min_java", 8, 99);
        JsonObject jar = json.getAsJsonObject("jar");
        String name = text(jar, "name", 80);
        if (!name.matches("[A-Za-z0-9._-]+\\.jar")) throw new IllegalArgumentException();
        long size = jar.get("size").getAsLong();
        if (size < 1024 || size > UpdateDownloader.MAX_BYTES) throw new IllegalArgumentException();
        String sha256 = text(jar, "sha256", 64);
        if (!sha256.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
        JsonArray urlArray = jar.getAsJsonArray("urls");
        if (urlArray == null || urlArray.size() == 0 || urlArray.size() > 4) throw new IllegalArgumentException();
        List<String> urls = new ArrayList<>();
        for (JsonElement url : urlArray) urls.add(clean(url.getAsString(), 400));
        Version rollback = json.has("rollback_safe_to") ? Version.parse(text(json, "rollback_safe_to", 24)) : null;
        Map<String, String> withdrawn = null; Version use = null;
        if (json.has("withdrawn")) {
            JsonObject w = json.getAsJsonObject("withdrawn");
            withdrawn = languages(w.getAsJsonObject("reason"), 240);
            use = w.has("use") ? Version.parse(text(w, "use", 24)) : null;
        }
        Map<String, List<String>> notes = new HashMap<>();
        JsonObject noteJson = json.getAsJsonObject("notes");
        if (noteJson == null || !noteJson.has("en")) throw new IllegalArgumentException();
        for (Map.Entry<String, JsonElement> entry : noteJson.entrySet()) {
            if (!entry.getKey().matches("[a-z]{2}")) throw new IllegalArgumentException();
            JsonArray lines = entry.getValue().getAsJsonArray();
            if (lines.size() == 0 || lines.size() > 6) throw new IllegalArgumentException();
            List<String> list = new ArrayList<>();
            for (JsonElement line : lines) list.add(clean(line.getAsString(), 200));
            notes.put(entry.getKey(), Collections.unmodifiableList(list));
        }
        List<ConfigChange> config = new ArrayList<>();
        if (json.has("config")) {
            JsonArray changes = json.getAsJsonArray("config");
            if (changes.size() > 12) throw new IllegalArgumentException();
            for (JsonElement element : changes) {
                JsonObject change = element.getAsJsonObject();
                String key = text(change, "key", 120);
                if (!key.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)*")) throw new IllegalArgumentException();
                config.add(new ConfigChange(key, text(change, "default", 60), change.has("note") ? languages(change.getAsJsonObject("note"), 200) : Collections.<String, String>emptyMap()));
            }
        }
        return new Release(version, channel, published, severity, minJava, new Jar(name, size, sha256, Collections.unmodifiableList(urls)),
                rollback, withdrawn, use, Collections.unmodifiableMap(notes), Collections.unmodifiableList(config));
    }

    private static Map<String, String> languages(JsonObject json, int max) {
        if (json == null || !json.has("en")) throw new IllegalArgumentException();
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            if (!entry.getKey().matches("[a-z]{2}")) throw new IllegalArgumentException();
            result.put(entry.getKey(), clean(entry.getValue().getAsString(), max));
        }
        return Collections.unmodifiableMap(result);
    }

    static String localized(Map<String, String> values, String language) {
        if (values == null || values.isEmpty()) return "";
        String chosen = values.get(language);
        return chosen != null ? chosen : values.getOrDefault("en", "");
    }

    private static String text(JsonObject json, String key, int max) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
        return clean(value.getAsString(), max);
    }

    private static int integer(JsonObject json, String key, int min, int max) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException();
        int number = value.getAsInt();
        if (number < min || number > max) throw new IllegalArgumentException();
        return number;
    }

    /** Printed text: bounded, single line, no colour codes, control, line-separator or bidirectional formatting characters. */
    static String clean(String value, int max) {
        if (value.isEmpty() || value.length() > max) throw new IllegalArgumentException();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c >= 0x7f && c < 0xa0 || c == '§' || c == 0x200e || c == 0x200f || c == 0x2028 || c == 0x2029
                    || c >= 0x202a && c <= 0x202e || c >= 0x2066 && c <= 0x2069) throw new IllegalArgumentException();
        }
        return value;
    }

    private static long instant(String value) {
        try { return Instant.parse(value).toEpochMilli(); }
        catch (DateTimeParseException invalid) { throw new IllegalArgumentException(); }
    }
}
