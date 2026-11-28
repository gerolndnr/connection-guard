package com.github.gerolndnr.connectionguard.core.player;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Sorts the reason a moderator typed into a punishment category. Only the category leaves the server, never the text.
 * The rules ship with the plugin (player-intel/punishment-reasons.json) and come from the cloud protocol package, where
 * Intel Cloud uses the same rules for public sources; both classifiers read a reason exactly alike:
 * <ol>
 *   <li>the first 512 UTF-16 units, Minecraft colour codes removed;</li>
 *   <li>lower case (locale-independent), then ß→ss, ı→i, ł→l, ø→o, æ→ae, œ→oe, đ→d;</li>
 *   <li>Unicode NFKD with all combining marks removed;</li>
 *   <li>tokens split at every character that is neither a letter nor a digit.</li>
 * </ol>
 * A reason without tokens or one that is exactly a stock text is {@code unknown}; otherwise the first rule with a
 * matching term wins, and a reason no rule matches is {@code other}.
 */
public final class PunishmentReasons {
    static final String RESOURCE = "/player-intel/punishment-reasons.json";
    public static final Set<String> CATEGORIES = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "cheating", "evasion", "chat", "griefing", "exploit", "bot", "scam", "harassment", "other", "unknown")));
    private static final Pattern COLOUR = Pattern.compile("(?i)[&§](?:#[0-9a-f]{6}|[0-9a-fk-orx])");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static volatile PunishmentReasons rules;

    private final int version;
    private final Set<String> unknown;
    private final List<String> categories;
    private final List<List<Part[]>> terms;

    private PunishmentReasons(int version, Set<String> unknown, List<String> categories, List<List<Part[]>> terms) {
        this.version = version; this.unknown = unknown; this.categories = categories; this.terms = terms;
    }

    /** The category of a reason with the shipped rules; null, empty and stock reasons are "unknown". */
    public static String classify(String reason) { return shipped().category(reason); }

    /** Version of the shipped rules, shown in diagnostics. */
    public static int version() { return shipped().version; }

    static PunishmentReasons shipped() {
        PunishmentReasons loaded = rules;
        if (loaded != null) return loaded;
        synchronized (PunishmentReasons.class) {
            if (rules != null) return rules;
            try (InputStream in = PunishmentReasons.class.getResourceAsStream(RESOURCE)) {
                if (in == null) throw new IllegalStateException("Punishment reason rules missing from the plugin JAR.");
                rules = read(new InputStreamReader(in, StandardCharsets.UTF_8));
            } catch (IOException unreadable) { throw new IllegalStateException("Punishment reason rules unreadable.", unreadable); }
            return rules;
        }
    }

    static PunishmentReasons read(Reader json) {
        JsonObject root = JsonParser.parseReader(json).getAsJsonObject();
        int version = root.get("version").getAsInt();
        Set<String> unknown = new HashSet<>();
        for (JsonElement e : root.getAsJsonArray("unknown")) unknown.add(e.getAsString());
        List<String> categories = new ArrayList<>();
        List<List<Part[]>> terms = new ArrayList<>();
        for (JsonElement r : root.getAsJsonArray("rules")) {
            JsonObject rule = r.getAsJsonObject();
            String category = rule.get("category").getAsString();
            if (!CATEGORIES.contains(category)) throw new IllegalArgumentException("Unknown punishment category in the rules.");
            List<Part[]> parsed = new ArrayList<>();
            JsonArray list = rule.getAsJsonArray("terms");
            for (JsonElement t : list) {
                String[] words = t.getAsString().split(" ");
                Part[] parts = new Part[words.length];
                for (int i = 0; i < words.length; i++) parts[i] = new Part(words[i]);
                parsed.add(parts);
            }
            categories.add(category);
            terms.add(parsed);
        }
        return new PunishmentReasons(version, Collections.unmodifiableSet(unknown), Collections.unmodifiableList(categories), terms);
    }

    String category(String reason) {
        if (reason == null) return "unknown";
        List<String> tokens = normalize(reason);
        if (tokens.isEmpty() || unknown.contains(String.join(" ", tokens))) return "unknown";
        for (int r = 0; r < categories.size(); r++)
            for (Part[] term : terms.get(r)) if (matches(tokens, term)) return categories.get(r);
        return "other";
    }

    /** The tokens of a reason, exactly as the TypeScript classifier reads it (normalizeReason). */
    static List<String> normalize(String text) {
        String head = text.length() > 512 ? text.substring(0, 512) : text;
        String lower = COLOUR.matcher(head).replaceAll(" ").toLowerCase(Locale.ROOT);
        StringBuilder folded = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            switch (c) {
                case 'ß': folded.append("ss"); break;
                case 'ı': folded.append('i'); break;
                case 'ł': folded.append('l'); break;
                case 'ø': folded.append('o'); break;
                case 'æ': folded.append("ae"); break;
                case 'œ': folded.append("oe"); break;
                case 'đ': folded.append('d'); break;
                default: folded.append(c);
            }
        }
        String plain = MARKS.matcher(Normalizer.normalize(folded, Normalizer.Form.NFKD)).replaceAll("");
        List<String> tokens = new ArrayList<>();
        for (String token : SPLIT.split(plain)) if (!token.isEmpty()) tokens.add(token);
        return tokens;
    }

    private static boolean matches(List<String> tokens, Part[] term) {
        for (int i = 0; i + term.length <= tokens.size(); i++) {
            boolean all = true;
            for (int j = 0; j < term.length && all; j++) all = term[j].matches(tokens.get(i + j));
            if (all) return true;
        }
        return false;
    }

    private static final class Part {
        final String text;
        final boolean prefix, suffix;
        Part(String word) {
            prefix = word.endsWith("*"); suffix = word.startsWith("*");
            String text = suffix ? word.substring(1) : word;
            this.text = prefix && text.endsWith("*") ? text.substring(0, text.length() - 1) : text;
        }
        boolean matches(String token) {
            if (prefix && suffix) return token.contains(text);
            if (prefix) return token.startsWith(text);
            if (suffix) return token.endsWith(text);
            return token.equals(text);
        }
    }
}
