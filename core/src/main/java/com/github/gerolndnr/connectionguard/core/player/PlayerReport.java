package com.github.gerolndnr.connectionguard.core.player;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.*;
import java.util.regex.Pattern;

/**
 * One player's report from Intel Cloud (protocol 1): flags for staff and the sections they come from. The plugin keeps
 * reports in memory only. Unknown fields, sections and flag codes are kept or skipped, so a newer Intel Cloud does not
 * need a plugin update.
 */
public final class PlayerReport {
    public static final List<String> SECTIONS = Collections.unmodifiableList(Arrays.asList("punishments", "account", "gameplay", "alts", "servers"));
    public static final List<String> STATUSES = Collections.unmodifiableList(Arrays.asList("ok", "partial", "pending", "unavailable"));
    static final int MAX_PLAYERS = 100, MAX_FLAGS = 32;
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9_]{0,47}");

    public final UUID uuid;
    public final long generatedAt;
    /** When this plugin received it. */
    public final long receivedAt;
    public final List<PlayerFlag> flags;
    /** Section id to status (ok, partial, pending, unavailable), for the sections the report has, in protocol order. */
    public final Map<String, String> status;
    /** Seconds until pending sections are worth asking for again; -1 when nothing is pending. */
    public final int retryIn;
    private final JsonObject sections;

    PlayerReport(UUID uuid, long generatedAt, long receivedAt, List<PlayerFlag> flags, Map<String, String> status, int retryIn, JsonObject sections) {
        this.uuid = uuid; this.generatedAt = generatedAt; this.receivedAt = receivedAt;
        this.flags = Collections.unmodifiableList(new ArrayList<>(flags));
        this.status = Collections.unmodifiableMap(new LinkedHashMap<>(status));
        this.retryIn = retryIn; this.sections = sections;
    }

    /** A copy of one section as Intel Cloud sent it, or null when the report has none. */
    public JsonObject section(String id) {
        JsonElement value = sections.get(id);
        return value != null && value.isJsonObject() ? value.getAsJsonObject().deepCopy() : null;
    }

    public boolean pending() { return status.containsValue("pending"); }

    /** Flags at or above {@code minimum}, in the order Intel Cloud ranked them. */
    public List<PlayerFlag> flagsAtLeast(PlayerFlag.Severity minimum) {
        List<PlayerFlag> out = new ArrayList<>();
        for (PlayerFlag flag : flags) if (flag.severity.compareTo(minimum) >= 0) out.add(flag);
        return out;
    }

    /**
     * Reads an IntelLookupResponse. Only the players that were asked for are taken; anything malformed fails the whole
     * answer with {@link PlayerIntelUnavailable.Kind#FAILED}, because a half-read report could hide a warning.
     */
    public static PlayerIntelSource.Result parse(JsonObject body, Collection<UUID> asked, long receivedAt) {
        try {
            if (body == null || !body.has("players") || !body.get("players").isJsonArray()) throw invalid();
            JsonArray players = body.getAsJsonArray("players");
            if (players.size() > MAX_PLAYERS) throw invalid();
            int retryIn = -1;
            JsonElement retry = body.get("retry_in");
            if (retry != null && !retry.isJsonNull()) {
                retryIn = retry.getAsInt();
                if (retryIn < 1 || retryIn > 3600) throw invalid();
            }
            Set<UUID> wanted = new HashSet<>(asked);
            List<PlayerReport> out = new ArrayList<>();
            Set<UUID> seen = new HashSet<>();
            for (JsonElement element : players) {
                PlayerReport report = player(element.getAsJsonObject(), retryIn, receivedAt);
                if (wanted.contains(report.uuid) && seen.add(report.uuid)) out.add(report);
            }
            return new PlayerIntelSource.Result(out, retryIn);
        } catch (PlayerIntelUnavailable invalid) {
            throw invalid;
        } catch (RuntimeException malformed) {
            throw invalid();
        }
    }

    private static PlayerReport player(JsonObject player, int retryIn, long receivedAt) {
        String id = player.get("uuid").getAsString();
        if (!UUID_TEXT.matcher(id).matches()) throw invalid();
        UUID uuid = UUID.fromString(id);
        long generatedAt = player.get("generated_at").getAsLong();
        JsonArray rawFlags = player.getAsJsonArray("flags");
        if (rawFlags.size() > MAX_FLAGS) throw invalid();
        List<PlayerFlag> flags = new ArrayList<>();
        for (JsonElement element : rawFlags) {
            JsonObject flag = element.getAsJsonObject();
            String code = flag.get("code").getAsString(), section = flag.get("section").getAsString();
            String text = clean(flag.get("text").getAsString());
            PlayerFlag.Severity severity = PlayerFlag.Severity.parse(flag.get("severity").getAsString());
            if (!CODE.matcher(code).matches() || !CODE.matcher(section).matches() || text.isEmpty()) throw invalid();
            if (severity != null) flags.add(new PlayerFlag(code, severity, section, text));
        }
        JsonObject sections = player.getAsJsonObject("sections");
        Map<String, String> status = new LinkedHashMap<>();
        for (String name : SECTIONS) {
            JsonElement section = sections.get(name);
            if (section == null || section.isJsonNull()) continue;
            String value = section.getAsJsonObject().get("status").getAsString();
            if (!STATUSES.contains(value)) throw invalid();
            status.put(name, value);
        }
        return new PlayerReport(uuid, generatedAt, receivedAt, flags, status, status.containsValue("pending") ? retryIn : -1, sections.deepCopy());
    }

    /** Server text goes into chat: no control characters and no colour codes, at most 240 characters. */
    static String clean(String text) {
        String plain = text.replaceAll("[\\p{Cntrl}§]", "").replace('&', '+').trim();
        return plain.length() > 240 ? plain.substring(0, 240) : plain;
    }

    private static PlayerIntelUnavailable invalid() { return new PlayerIntelUnavailable(PlayerIntelUnavailable.Kind.FAILED, 0); }
}
