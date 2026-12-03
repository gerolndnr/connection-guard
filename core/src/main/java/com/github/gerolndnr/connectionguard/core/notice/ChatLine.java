package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.core.messages.Lines;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A chat line with buttons, built once in core and drawn by each platform (Adventure on Velocity, BungeeCord chat on
 * BungeeCord and Bukkit). Commands are stored without the slash: Bukkit behind a proxy prefixes its own namespace.
 */
public final class ChatLine {
    public enum Kind { PREFIX, TEXT, BUTTON }

    public static final class Part {
        public final Kind kind;
        /** Section-sign codes allowed in TEXT; plain for PREFIX and BUTTON. */
        public final String text;
        /** Shown on hover; null for none. */
        public final String hover;
        /** Command without the leading slash; null for none. */
        public final String command;
        /** True: the command is put into the chat box to finish and send; false: it runs on click. */
        public final boolean suggest;
        Part(Kind kind, String text, String hover, String command, boolean suggest) {
            this.kind = kind; this.text = text; this.hover = hover; this.command = command; this.suggest = suggest;
        }
    }

    public final List<Part> parts;
    private ChatLine(List<Part> parts) { this.parts = Collections.unmodifiableList(parts); }

    /** The line without buttons, for consoles and logs. */
    public String plain() {
        StringBuilder out = new StringBuilder();
        for (Part part : parts) if (part.kind != Kind.BUTTON) out.append(Lines.plain(part.text));
        return out.toString().trim();
    }

    static Builder builder() { return new Builder(); }

    static final class Builder {
        private final List<Part> parts = new ArrayList<>();
        Builder prefix(String text) { parts.add(new Part(Kind.PREFIX, text, null, null, false)); return this; }
        Builder text(String legacy, String hover) { parts.add(new Part(Kind.TEXT, legacy, hover, null, false)); return this; }
        Builder run(String label, String hover, String command) { parts.add(new Part(Kind.BUTTON, label, hover, command, false)); return this; }
        Builder suggest(String label, String hover, String command) { parts.add(new Part(Kind.BUTTON, label, hover, command, true)); return this; }
        ChatLine build() { return new ChatLine(new ArrayList<>(parts)); }
    }
}
