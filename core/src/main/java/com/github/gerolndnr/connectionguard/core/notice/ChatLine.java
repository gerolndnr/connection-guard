package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A chat line with buttons, built once in core and drawn by each platform (Adventure on Velocity, BungeeCord chat on
 * BungeeCord and Bukkit). It starts with Connection Guard's shield; a button is its label in grey brackets, two spaces
 * after the text and one after another button. Commands are stored without the slash: Bukkit behind a proxy prefixes
 * its own namespace.
 */
public final class ChatLine {
    /** The shield every chat notice and command reply starts with, in {@link Lines#COMMAND}. */
    public static final String SHIELD = Lines.SHIELD;
    /** The shield and its space; {@link #INDENT} is as wide, for the lines below it. */
    public static final String MARK = SHIELD + " ", INDENT = "   ";
    public static final String OPEN = "[", CLOSE = "]";

    public enum Kind { PREFIX, TEXT, BUTTON }

    public static final class Part {
        public final Kind kind;
        /** Section-sign codes allowed in TEXT; plain for PREFIX and BUTTON. */
        public final String text;
        /** Shown on hover; null for none. Lines are separated by \n. */
        public final String hover;
        /** Command without the leading slash, run or suggested on click; null for none. */
        public final String command;
        /** True: the command is put into the chat box to finish and send; false: it runs on click. */
        public final boolean suggest;
        /** A web address opened on click instead of a command; null for none. */
        public final String url;
        Part(Kind kind, String text, String hover, String command, boolean suggest, String url) {
            this.kind = kind; this.text = text; this.hover = hover; this.command = command; this.suggest = suggest; this.url = url;
        }
    }

    public final List<Part> parts;
    private ChatLine(List<Part> parts) { this.parts = Collections.unmodifiableList(parts); }

    /** The line without buttons, for consoles and logs. */
    public String plain() {
        StringBuilder out = new StringBuilder();
        for (Part part : parts) if (part.kind == Kind.TEXT) out.append(Lines.plain(part.text));
        return out.toString().trim();
    }

    /** The spaces drawn before part {@code index}: two before a button after text, one between buttons. */
    public String gapBefore(int index) {
        if (parts.get(index).kind != Kind.BUTTON || index == 0) return "";
        Kind previous = parts.get(index - 1).kind;
        return previous == Kind.BUTTON ? " " : previous == Kind.PREFIX ? "" : "  ";
    }

    /** How wide the line is in the chat, in GUI pixels; {@link ChatWidth#CHAT} or less fits on one line. */
    public int width() {
        int total = 0;
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            total += ChatWidth.width(gapBefore(i));
            total += ChatWidth.width(part.kind == Kind.BUTTON ? OPEN + part.text + CLOSE : part.text);
        }
        return total;
    }

    public static Builder builder() { return new Builder(); }

    /** An operator template with its placeholders replaced by values without colour codes, then in section signs. */
    public static String fill(String template, Map<String, String> values) {
        String out = template;
        for (Map.Entry<String, String> value : values.entrySet()) out = out.replace(value.getKey(), Lines.clean(value.getValue()));
        return Lines.legacy(out);
    }

    /**
     * {@link #fill} with the values of {@code shrink} shortened with "…", in that order, until the text is at most
     * {@code room} pixels wide. Texts the operator made too long by themselves stay as they are.
     */
    public static String fitted(String template, Map<String, String> values, int room, String... shrink) {
        Map<String, String> current = new HashMap<>(values);
        String text = fill(template, current);
        for (String key : shrink) {
            int uses = template.split(Pattern.quote(key), -1).length - 1;
            String value = Lines.clean(current.get(key));
            for (int round = 0; round < 64 && uses > 0 && ChatWidth.width(text) > room && !value.isEmpty() && !value.equals(ChatWidth.ELLIPSIS); round++) {
                int over = ChatWidth.width(text) - room;
                String shorter = ChatWidth.fit(value, Math.max(0, ChatWidth.width(value) - (over + uses - 1) / uses));
                value = shorter.equals(value) ? ChatWidth.fit(value, ChatWidth.width(value) - 1) : shorter;
                current.put(key, value);
                text = fill(template, current);
            }
        }
        return text;
    }

    public static final class Builder {
        private final List<Part> parts = new ArrayList<>();
        /** The shield. */
        public Builder mark() { parts.add(new Part(Kind.PREFIX, MARK, null, null, false, null)); return this; }
        /** As wide as the shield, for a line below a marked one. */
        public Builder indent() { parts.add(new Part(Kind.PREFIX, INDENT, null, null, false, null)); return this; }
        public Builder text(String legacy) { return text(legacy, null, null); }
        public Builder text(String legacy, String hover) { return text(legacy, hover, null); }
        /** Text that runs {@code command} on click. */
        public Builder text(String legacy, String hover, String command) { parts.add(new Part(Kind.TEXT, legacy, hover, command, false, null)); return this; }
        public Builder run(String label, String hover, String command) { parts.add(new Part(Kind.BUTTON, label, hover, command, false, null)); return this; }
        public Builder suggest(String label, String hover, String command) { parts.add(new Part(Kind.BUTTON, label, hover, command, true, null)); return this; }
        public Builder open(String label, String hover, String url) { parts.add(new Part(Kind.BUTTON, label, hover, null, false, url)); return this; }
        /** Width so far, buttons with their gaps. */
        public int width() { return new ChatLine(new ArrayList<>(parts)).width(); }
        public ChatLine build() { return new ChatLine(new ArrayList<>(parts)); }
    }
}
