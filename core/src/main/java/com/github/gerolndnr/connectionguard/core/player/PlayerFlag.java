package com.github.gerolndnr.connectionguard.core.player;

import java.util.Locale;
import java.util.Objects;

/** One finding of a report, e.g. a ban in force on other networks. A hint for staff, never a verdict. */
public final class PlayerFlag {
    /** info: context; notice: worth a look; warning: check before trusting the account. */
    public enum Severity {
        INFO, NOTICE, WARNING;
        public String id() { return name().toLowerCase(Locale.ROOT); }
        /** Null for a severity this plugin does not know yet. */
        public static Severity parse(String id) {
            for (Severity s : values()) if (s.id().equals(id)) return s;
            return null;
        }
    }

    /** Stable machine code such as ban_in_force; new codes appear without a plugin update, so clients show {@link #text}. */
    public final String code;
    public final Severity severity;
    public final String section;
    /** One English sentence from Intel Cloud, already stripped of colour codes. */
    public final String text;

    public PlayerFlag(String code, Severity severity, String section, String text) {
        this.code = Objects.requireNonNull(code); this.severity = Objects.requireNonNull(severity);
        this.section = Objects.requireNonNull(section); this.text = Objects.requireNonNull(text);
    }
}
