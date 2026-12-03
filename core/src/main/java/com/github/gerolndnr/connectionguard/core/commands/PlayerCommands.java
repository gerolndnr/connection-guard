package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.player.PlayerFlag;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUnavailable;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelligence;
import com.github.gerolndnr.connectionguard.core.player.PlayerReport;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** /cg player status | /cg player &lt;name|UUID&gt;: read-only; a report informs staff and never changes access. */
public final class PlayerCommands {
    public static final String PERMISSION = "connectionguard.command.player";
    static final int SHOWN_ENTRIES = 5, SHOWN_NAMES = 8;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
    private PlayerCommands() { }

    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("player")) return false;
        MessageCatalog messages = ConnectionGuard.getMessages();
        if (!permission.test(PERMISSION)) { reply.accept(com.github.gerolndnr.connectionguard.core.messages.Lines.denied(messages)); return true; }
        if (args.length != 2) { reply.accept(messages.getString("ops.player-usage")); return true; }
        if (args[1].equalsIgnoreCase("status")) {
            reply.accept(PlayerIntelligence.describe());
            reply.accept(com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads.describe());
            return true;
        }
        if (!PlayerIntelligence.enabled()) { reply.accept(messages.getString("ops.player-off")); return true; }
        Optional<UUID> target = parse(args[1]);
        boolean byName = !target.isPresent();
        if (byName) target = PlayerIntelligence.recent(args[1]);
        if (!target.isPresent()) { reply.accept(messages.getString("ops.player-unknown")); return true; }
        UUID uuid = target.get();
        if (uuid.version() != 4) { reply.accept(messages.getString("ops.player-uncheckable")); return true; }
        if (!PlayerIntelligence.ready()) { reply.accept(messages.getString("ops.player-not-linked")); return true; }
        String label = byName ? args[1] : uuid.toString();
        PlayerIntelligence.lookupFull(uuid).whenComplete((report, error) -> {
            if (error != null) { reply.accept(unavailable(messages, PlayerIntelUnavailable.kind(error))); return; }
            for (String line : lines(messages, label, report)) reply.accept(line);
        });
        return true;
    }

    static String unavailable(MessageCatalog messages, PlayerIntelUnavailable.Kind kind) {
        switch (kind) {
            case NOT_LINKED: return messages.getString("ops.player-not-linked");
            case AGREEMENT_REQUIRED: return messages.getString("ops.player-agreement");
            case OUTDATED: return messages.getString("ops.player-outdated");
            default: return messages.text("ops.player-unavailable", kind.id());
        }
    }

    static List<String> lines(MessageCatalog messages, String label, PlayerReport report) {
        List<String> out = new ArrayList<>();
        out.add(messages.text("ops.player-header", label));
        if (report.flags.isEmpty()) out.add(messages.getString("ops.player-no-flags"));
        for (PlayerFlag flag : report.flags) out.add(messages.text("ops.player-flag", flag.severity.id(), flag.text));
        Set<String> sources = new LinkedHashSet<>();
        for (String id : PlayerReport.SECTIONS) {
            JsonObject section = report.section(id);
            if (section == null) continue;
            for (JsonElement source : array(section, "sources")) {
                String name = text(source.getAsJsonObject(), "name");
                if (name != null) sources.add(name);
            }
            String status = report.status.get(id);
            String title = messages.getString("ops.player-label-" + id);
            if ("pending".equals(status)) out.add(messages.text("ops.player-pending", title, report.retryIn > 0 ? report.retryIn : 30));
            else if ("unavailable".equals(status)) out.add(messages.text("ops.player-missing", title));
            if ("unavailable".equals(status)) continue;
            switch (id) {
                case "punishments": punishments(messages, section, out); break;
                case "account": account(messages, section, out); break;
                case "gameplay": gameplay(messages, section, out); break;
                case "alts": alts(messages, section, out); break;
                default: servers(messages, section, out); break;
            }
        }
        if (!sources.isEmpty()) out.add(messages.text("ops.player-sources", String.join(", ", sources)));
        out.add(messages.getString("ops.player-not-proof"));
        return out;
    }

    private static void punishments(MessageCatalog messages, JsonObject s, List<String> out) {
        JsonObject inForce = object(s, "in_force"), totals = object(s, "totals");
        out.add(messages.text("ops.player-punishments", number(inForce, "bans"), number(inForce, "mutes"), number(totals, "bans"),
                number(s, "networks"), number(s, "last_30d")));
        int shown = 0;
        for (JsonElement element : array(s, "entries")) {
            if (shown++ >= SHOWN_ENTRIES) break;
            JsonObject entry = element.getAsJsonObject();
            String where = text(entry, "list_name");
            if (where == null) where = "crowd".equals(text(entry, "origin")) ? messages.getString("ops.player-crowd") : text(entry, "source");
            out.add(messages.text("ops.player-punishment", text(entry, "type"), text(entry, "category"), where == null ? "-" : where,
                    day(entry, "issued_at"), day(entry, "expires_at"),
                    has(entry, "revoked_at") ? messages.getString("ops.player-revoked") : bool(entry, "active") ? messages.getString("ops.player-active") : ""));
        }
    }

    private static void account(MessageCatalog messages, JsonObject s, List<String> out) {
        out.add(messages.text("ops.player-account", day(s, "first_seen"), day(object(s, "estimated_age"), "at_least_since"), number(s, "name_changes")));
        List<String> names = new ArrayList<>();
        for (JsonElement element : array(s, "names")) {
            String name = text(element.getAsJsonObject(), "name");
            if (name != null && name.matches("[A-Za-z0-9_]{1,16}") && names.size() < SHOWN_NAMES) names.add(name);
        }
        if (!names.isEmpty()) out.add(messages.text("ops.player-names", String.join(", ", names)));
        JsonObject reactivated = object(s, "reactivated");
        if (reactivated != null) out.add(messages.text("ops.player-reactivated", day(reactivated, "at"), number(reactivated, "gap_days")));
    }

    private static void gameplay(MessageCatalog messages, JsonObject s, List<String> out) {
        JsonObject hypixel = object(s, "hypixel"), wynncraft = object(s, "wynncraft");
        if (hypixel != null) out.add(messages.text("ops.player-hypixel", decimal(hypixel, "level"), day(hypixel, "first_login"),
                decimal(object(hypixel, "bedwars"), "fkdr"), decimal(object(hypixel, "skywars"), "kdr")));
        if (wynncraft != null) out.add(messages.text("ops.player-wynncraft", day(wynncraft, "first_join"), decimal(wynncraft, "playtime_hours")));
        if (has(s, "crowd_playtime_30d")) out.add(messages.text("ops.player-playtime", number(s, "crowd_playtime_30d")));
        for (JsonElement element : array(s, "anomalies")) {
            String text = text(element.getAsJsonObject(), "text");
            if (text != null) out.add(messages.text("ops.player-anomaly", clean(text)));
        }
    }

    private static void alts(MessageCatalog messages, JsonObject s, List<String> out) {
        JsonObject shared = object(s, "shared_address");
        out.add(messages.text("ops.player-alts", array(s, "listed").size(), number(s, "evasion_networks"), number(s, "bot_networks"),
                shared == null ? "0" : number(shared, "accounts")));
    }

    private static void servers(MessageCatalog messages, JsonObject s, List<String> out) {
        out.add(messages.text("ops.player-servers", number(s, "networks"), number(s, "known_days"), number(s, "active_days_30d"), number(s, "public_servers")));
    }

    // ---- defensive JSON reads: a missing or odd field shows "-" instead of failing the command -----------------

    private static boolean has(JsonObject o, String key) { return o != null && o.has(key) && !o.get(key).isJsonNull(); }
    private static JsonObject object(JsonObject o, String key) { return has(o, key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null; }
    private static JsonArray array(JsonObject o, String key) { return has(o, key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray(); }
    private static String text(JsonObject o, String key) {
        return has(o, key) && o.get(key).isJsonPrimitive() ? clean(o.get(key).getAsString()) : null;
    }
    private static boolean bool(JsonObject o, String key) { return has(o, key) && o.get(key).isJsonPrimitive() && o.get(key).getAsBoolean(); }
    private static String number(JsonObject o, String key) {
        try { return has(o, key) ? String.valueOf(o.get(key).getAsLong()) : "-"; } catch (RuntimeException odd) { return "-"; }
    }
    private static String decimal(JsonObject o, String key) {
        try {
            if (!has(o, key)) return "-";
            double value = o.get(key).getAsDouble();
            return value == Math.rint(value) ? String.valueOf((long) value) : String.format(Locale.ROOT, "%.2f", value);
        } catch (RuntimeException odd) { return "-"; }
    }
    private static String day(JsonObject o, String key) {
        try { return has(o, key) ? DAY.format(Instant.ofEpochMilli(o.get(key).getAsLong())) : "-"; } catch (RuntimeException odd) { return "-"; }
    }
    private static String clean(String text) {
        String plain = text.replaceAll("[\\p{Cntrl}§]", "").replace('&', '+').trim();
        return plain.length() > 240 ? plain.substring(0, 240) : plain;
    }

    static Optional<UUID> parse(String text) {
        try {
            if (text.matches("[0-9a-fA-F]{32}"))
                text = text.substring(0, 8) + "-" + text.substring(8, 12) + "-" + text.substring(12, 16) + "-" + text.substring(16, 20) + "-" + text.substring(20);
            return text.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}") ? Optional.of(UUID.fromString(text)) : Optional.empty();
        } catch (IllegalArgumentException invalid) { return Optional.empty(); }
    }
}
