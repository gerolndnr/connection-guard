package com.github.gerolndnr.connectionguard.core.startup;

import java.util.*;

/** One console line as styled spans. Platforms print {@link #legacy()}; logs and tests use {@link #plain()}. */
public final class ConsoleLine {
    /** One accent (BRAND, LINK) on white and grey: calm, readable on dark and light consoles. */
    public enum Style { BRAND, STRONG, TEXT, MUTED, LINK, ATTENTION }

    public static final class Span {
        public final String text;
        public final Style style;
        Span(String text, Style style) { this.text = text; this.style = style; }
    }

    public final List<Span> spans;
    private ConsoleLine(List<Span> spans) { this.spans = Collections.unmodifiableList(spans); }

    static ConsoleLine blank() { return new ConsoleLine(Collections.<Span>emptyList()); }
    static Builder line() { return new Builder(); }

    static final class Builder {
        private final List<Span> spans = new ArrayList<>();
        Builder add(String text, Style style) {
            // Text from the dashboard or a translation must never carry its own colour codes into the console.
            if (!text.isEmpty()) spans.add(new Span(text.replace('§', ' '), style));
            return this;
        }
        ConsoleLine build() { return new ConsoleLine(new ArrayList<>(spans)); }
    }

    public String plain() {
        StringBuilder out = new StringBuilder();
        for (Span span : spans) out.append(span.text);
        return out.toString();
    }

    /** Section-sign colour codes; Bukkit, BungeeCord and Velocity (legacy serializer) turn them into console colours. */
    public String legacy() {
        StringBuilder out = new StringBuilder();
        for (Span span : spans) out.append(code(span.style)).append(span.text).append("§r");
        return out.toString();
    }

    private static String code(Style style) {
        switch (style) {
            case BRAND: return "§b§l";
            case STRONG: return "§f§l";
            case TEXT: return "§f";
            case LINK: return "§b§n";
            case ATTENTION: return "§e";
            default: return "§7";
        }
    }

    @Override public String toString() { return plain(); }
}
