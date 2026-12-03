package com.github.gerolndnr.connectionguard.core.messages;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;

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

    /** Operator texts use {@code &} codes, as in translation/*.yml; replies use section signs. */
    public static String legacy(String ampersand) {
        if (ampersand == null) return "";
        StringBuilder out = new StringBuilder(ampersand.length());
        for (int i = 0; i < ampersand.length(); i++) {
            char c = ampersand.charAt(i);
            if (c == '&' && i + 1 < ampersand.length() && "0123456789abcdefklmnorABCDEFKLMNOR".indexOf(ampersand.charAt(i + 1)) >= 0) {
                out.append('§').append(Character.toLowerCase(ampersand.charAt(++i)));
            } else out.append(c == '§' ? ' ' : c);
        }
        return out.toString();
    }

    /** Text without colour codes, for logs, webhooks and tests. */
    public static String plain(String legacy) {
        if (legacy == null) return "";
        return legacy.replaceAll("§[0-9a-fk-or]", "").replace("§", "");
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
