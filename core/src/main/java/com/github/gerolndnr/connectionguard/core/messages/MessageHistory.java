package com.github.gerolndnr.connectionguard.core.messages;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Every default text a released version shipped (translation/history/<lang>.properties, written by ci/messages.py).
 * A value in an operator's file that equals one of them was never changed by the operator, so it follows the current
 * default instead of keeping an outdated text. List values (older help pages) are kept under "key[]", lines joined.
 */
final class MessageHistory {
    private static final Map<String, Map<String, Set<String>>> LOADED = new HashMap<>();
    private MessageHistory() { }

    /** The history of a bundled language; other names use English, as their missing texts do. */
    static String language(String selected) {
        String lower = selected.toLowerCase(Locale.ROOT);
        return lower.equals("de") || lower.equals("es") ? lower : "en";
    }

    /** True when the value is a default text of an earlier release for this key. */
    static boolean released(String language, String key, Object value) {
        if (value instanceof String) return contains(language, key, (String) value);
        if (value instanceof List) {
            StringBuilder joined = new StringBuilder();
            for (Object line : (List<?>) value) { if (joined.length() > 0) joined.append('\n'); joined.append(line); }
            return contains(language, key + "[]", joined.toString());
        }
        return false;
    }

    /** Keys that had a default in an earlier release, including removed ones ("key[]" for lists, without the suffix). */
    static Set<String> keys(String language) {
        Set<String> keys = new TreeSet<>();
        for (String key : of(language).keySet()) keys.add(key.endsWith("[]") ? key.substring(0, key.length() - 2) : key);
        return keys;
    }

    private static boolean contains(String language, String key, String value) {
        Set<String> values = of(language).get(key);
        return values != null && values.contains(value);
    }

    private static synchronized Map<String, Set<String>> of(String language) {
        Map<String, Set<String>> found = LOADED.get(language);
        if (found != null) return found;
        found = new HashMap<>();
        try (InputStream stream = MessageHistory.class.getResourceAsStream("/translation/history/" + language + ".properties")) {
            if (stream != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
                for (String line; (line = reader.readLine()) != null; ) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    int split = separator(line);
                    if (split < 0) continue;
                    found.computeIfAbsent(unescape(line.substring(0, split)), key -> new HashSet<>()).add(unescape(line.substring(split + 1)));
                }
            }
        } catch (IOException unreadable) { found = new HashMap<>(); /* without history every value counts as the operator's own */ }
        Map<String, Set<String>> frozen = Collections.unmodifiableMap(found);
        LOADED.put(language, frozen);
        return frozen;
    }

    private static int separator(String line) {
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == '\\') { i++; continue; }
            if (line.charAt(i) == '=') return i;
        }
        return -1;
    }

    static String unescape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 >= text.length()) { out.append(c); continue; }
            char next = text.charAt(++i);
            switch (next) {
                case 'n': out.append('\n'); break;
                case 't': out.append('\t'); break;
                case 'r': out.append('\r'); break;
                case 'f': out.append('\f'); break;
                case 'u': out.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16)); i += 4; break;
                default: out.append(next);
            }
        }
        return out.toString();
    }
}
