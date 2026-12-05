package com.github.gerolndnr.connectionguard.core.messages;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The look of every command reply, taken from the startup console: the verdict first, one accent colour, grey labels,
 * white values, the next command right there. Replies carry section-sign codes; each platform turns them into colours
 * in chat and console. Values from players, rules, providers or translations never carry their own codes.
 */
public final class Lines {
    public static final String BRAND = "§b§l", STRONG = "§f§l", TEXT = "§f", MUTED = "§7", COMMAND = "§b", ATTENTION = "§e", PROBLEM = "§c", RESET = "§r";
    /** Console labels are padded to this width so values line up, as in the startup block. */
    static final int LABEL_WIDTH = 12;
    private Lines() { }

    /** A value from outside (player name, rule reason, provider answer) as one line without colour codes. */
    public static String clean(String text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§') { if (i + 1 < text.length()) i++; continue; }
            out.append(Character.isISOControl(c) ? ' ' : c);
        }
        return out.toString();
    }

    /**
     * Operator texts use {@code &} codes, as in translation/*.yml; replies use section signs. A hex colour, {@code &#rrggbb}
     * or {@code &x&r&r&g&g&b&b}, becomes {@code §x§r§r§g§g§b§b}, the form Bukkit 1.16+, BungeeCord and Velocity read; on a
     * server without hex colours ({@link #hexColours(boolean)}) the nearest of the 16 named colours.
     */
    public static String legacy(String ampersand) {
        if (ampersand == null) return "";
        StringBuilder out = new StringBuilder(ampersand.length());
        for (int i = 0; i < ampersand.length(); i++) {
            char c = ampersand.charAt(i);
            int rgb = c == '&' ? hexAt(ampersand, i) : -1;
            if (rgb >= 0) {
                out.append(hexColours ? hex(rgb) : "§" + nearest(rgb));
                i += ampersand.charAt(i + 1) == '#' ? 7 : 13;
            } else if (c == '&' && i + 1 < ampersand.length() && "0123456789abcdefklmnorABCDEFKLMNOR".indexOf(ampersand.charAt(i + 1)) >= 0) {
                out.append('§').append(Character.toLowerCase(ampersand.charAt(++i)));
            } else out.append(c == '§' ? ' ' : c);
        }
        return out.toString();
    }

    /** Text without colour codes, for logs, webhooks and tests. */
    public static String plain(String legacy) {
        if (legacy == null) return "";
        return HEX.matcher(legacy).replaceAll("").replaceAll("§[0-9a-fk-or]", "").replace("§", "");
    }

    private static final String HEX_DIGITS = "0123456789abcdefABCDEF";
    private static final Pattern HEX = Pattern.compile("§x((?:§[0-9a-f]){6})");
    /** Whether the server shows hex colours. Bukkit before 1.16 does not; its adapter switches this off at startup. */
    private static volatile boolean hexColours = true;

    public static void hexColours(boolean supported) { hexColours = supported; }

    /**
     * Hex colours as the nearest of the 16 named colours, for a client or server that has only those. The same choice
     * as Adventure's {@code NamedTextColor.nearestTo}, which Velocity uses for clients before 1.16, so every platform
     * shows an old client the same colour.
     */
    public static String downsample(String legacy) {
        if (legacy == null) return "";
        if (legacy.indexOf("§x") < 0) return legacy;
        Matcher m = HEX.matcher(legacy);
        StringBuffer out = new StringBuffer(legacy.length());
        while (m.find()) m.appendReplacement(out, "§" + nearest(Integer.parseInt(m.group(1).replace("§", ""), 16)));
        m.appendTail(out);
        return out.toString();
    }

    /** The colour of a hex code starting at {@code at} ({@code &#rrggbb} or {@code &x&r&r&g&g&b&b}), or -1 for none. */
    private static int hexAt(String text, int at) {
        if (at + 1 >= text.length()) return -1;
        char kind = text.charAt(at + 1);
        StringBuilder digits = new StringBuilder(6);
        if (kind == '#' && at + 8 <= text.length()) digits.append(text, at + 2, at + 8);
        else if ((kind == 'x' || kind == 'X') && at + 14 <= text.length()) {
            for (int k = at + 2; k < at + 14; k += 2) {
                if (text.charAt(k) != '&') return -1;
                digits.append(text.charAt(k + 1));
            }
        } else return -1;
        for (int k = 0; k < 6; k++) if (HEX_DIGITS.indexOf(digits.charAt(k)) < 0) return -1;
        return Integer.parseInt(digits.toString(), 16);
    }

    private static String hex(int rgb) {
        String digits = String.format(Locale.ROOT, "%06x", rgb);
        StringBuilder out = new StringBuilder("§x");
        for (int k = 0; k < 6; k++) out.append('§').append(digits.charAt(k));
        return out.toString();
    }

    /** The 16 named colours in Minecraft's order, with their codes. */
    private static final int[] NAMED = {0x000000, 0x0000aa, 0x00aa00, 0x00aaaa, 0xaa0000, 0xaa00aa, 0xffaa00, 0xaaaaaa,
            0x555555, 0x5555ff, 0x55ff55, 0x55ffff, 0xff5555, 0xff55ff, 0xffff55, 0xffffff};
    private static final String NAMED_CODES = "0123456789abcdef";

    /** Nearest named colour by Adventure's measure: hue weighted three times, in HSV; the first wins a tie. */
    static char nearest(int rgb) {
        float[] want = hsv(rgb);
        int best = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < NAMED.length; i++) {
            float[] named = hsv(NAMED[i]);
            float hue = 3 * Math.min(Math.abs(want[0] - named[0]), 1f - Math.abs(want[0] - named[0]));
            float saturation = want[1] - named[1], value = want[2] - named[2];
            float distance = hue * hue + saturation * saturation + value * value;
            if (distance < bestDistance) { best = i; bestDistance = distance; }
            if (distance == 0) break;
        }
        return NAMED_CODES.charAt(best);
    }

    private static float[] hsv(int rgb) {
        float r = ((rgb >> 16) & 0xff) / 255.0f, g = ((rgb >> 8) & 0xff) / 255.0f, b = (rgb & 0xff) / 255.0f;
        float min = Math.min(r, Math.min(g, b)), max = Math.max(r, Math.max(g, b)), delta = max - min;
        float s = max != 0 ? delta / max : 0;
        if (s == 0) return new float[]{0, s, max};
        float h = r == max ? (g - b) / delta : g == max ? 2 + (b - r) / delta : 4 + (r - g) / delta;
        h *= 60;
        if (h < 0) h += 360;
        return new float[]{h / 360.0f, s, max};
    }

    /** The shield every chat notice and reply starts with. Consoles do not get it: not every console font has it. */
    public static final String SHIELD = "⛨";

    /** A reply for the chat: its first line starts with the shield. */
    public static Consumer<String> marked(Consumer<String> reply) {
        java.util.concurrent.atomic.AtomicBoolean first = new java.util.concurrent.atomic.AtomicBoolean(true);
        return line -> reply.accept(first.compareAndSet(true, false) ? COMMAND + SHIELD + " " + RESET + line : line);
    }

    /** "Connection Guard · topic", the first line of a reply. */
    public static String title(MessageCatalog messages, String topic) {
        return BRAND + messages.getString("startup.name") + RESET + MUTED + " · " + TEXT + topic;
    }

    /** The reply a player gets without the permission for a command. */
    public static String denied(MessageCatalog messages) { return legacy(messages.getString("command.no-permission")); }

    /** Date and time in the server's zone, in the reply's language: "3 Dec 2027, 14:02". */
    public static String date(MessageCatalog messages, long epochMillis) {
        Locale locale = Locale.forLanguageTag(messages.language().replace('_', '-'));
        DateTimeFormatter format = DateTimeFormatter.ofPattern(messages.getString("time.pattern"), locale).withZone(ZoneId.systemDefault());
        return format.format(Instant.ofEpochMilli(epochMillis));
    }

    /** "12 s", "4 min", "3 h", "2 days": how long, rounded down to the largest unit. */
    public static String span(MessageCatalog messages, long millis) {
        long seconds = Math.max(0, millis) / 1000;
        if (seconds < 60) return messages.text("time.seconds", seconds);
        if (seconds < 3600) return messages.text("time.minutes", seconds / 60);
        if (seconds < 172800) return messages.text("time.hours", seconds / 3600);
        return messages.text("time.days", seconds / 86400);
    }

    /** "4 min ago". */
    public static String ago(MessageCatalog messages, long epochMillis, long now) {
        return now - epochMillis < 5000 ? messages.getString("time.just-now") : messages.text("time.ago", span(messages, now - epochMillis));
    }

    /** "until 10 Dec 2026, 14:02 (in 7 days)", or "permanently". */
    public static String until(MessageCatalog messages, long expiresAt, long now) {
        if (expiresAt == 0) return messages.getString("time.permanent");
        return messages.text("time.until", date(messages, expiresAt), span(messages, expiresAt - now));
    }

    /** Writes one reply: a title, aligned label rows and hints. Console rows are padded; chat uses a proportional font. */
    public static final class Out {
        private final Consumer<String> reply;
        private final boolean console;
        public Out(Consumer<String> reply, boolean console) { this.reply = reply; this.console = console; }
        public Out title(MessageCatalog messages, String topic) { reply.accept(Lines.title(messages, topic)); return this; }
        public Out line(String text) { reply.accept(text); return this; }
        /** "  Label       value"; an empty label continues the row above. */
        public Out row(String label, String value) {
            String padded = console ? pad(label, LABEL_WIDTH) : label.isEmpty() ? "  " : label + "  ";
            reply.accept("  " + MUTED + padded + TEXT + value);
            return this;
        }
        /** A muted hint line, usually naming the next command. */
        public Out hint(String text) { reply.accept("  " + MUTED + text); return this; }
        static String pad(String label, int width) {
            StringBuilder out = new StringBuilder(label);
            while (out.length() < width) out.append(' ');
            return out.append(label.length() >= width ? " " : "").toString();
        }
    }
}
