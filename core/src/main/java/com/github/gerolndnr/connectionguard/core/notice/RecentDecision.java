package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Reason;

/**
 * One refused, would-be-refused or flagged login, kept for a day under a short code. The player sees the code on the
 * kick screen; staff resolve it with /cg explain. Only what staff need: when, who, from where, why.
 */
public final class RecentDecision {
    public enum Outcome { REFUSED, WOULD_REFUSE, LET_IN }
    /** What a VPN-type flag found; null for other reasons. */
    public enum Kind { TOR, VPN, PROXY, RELAY, HOSTING, UNSPECIFIED }

    public final String code;
    public final long at;
    /** The reported login name; null before the name is known. */
    public final String name;
    public final String ip;
    public final Reason reason;
    public final Outcome outcome;
    public final Kind kind;
    /** VPN operator ("Mullvad") or country (ISO code or the provider's name); null when not known. */
    public final String operator, country;

    public RecentDecision(String code, long at, String name, String ip, Reason reason, Outcome outcome, Kind kind, String operator, String country) {
        if (code == null || ip == null || reason == null || outcome == null) throw new IllegalArgumentException("Incomplete decision.");
        this.code = code; this.at = at; this.name = blank(name); this.ip = ip; this.reason = reason; this.outcome = outcome;
        this.kind = kind; this.operator = blank(operator); this.country = blank(country);
    }

    private static String blank(String value) {
        if (value == null) return null;
        String clean = com.github.gerolndnr.connectionguard.core.messages.Lines.clean(value).trim();
        return clean.isEmpty() || clean.length() > 64 || clean.equalsIgnoreCase("unknown") ? null : clean;
    }

    /** "Steve (203.0.113.7)", or the address alone. */
    public String who() { return name == null ? ip : name + " (" + ip + ")"; }
}
