package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Reason;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.lookup.DetectionDetails;
import com.github.gerolndnr.connectionguard.core.lookup.ProviderVote;
import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.vpn.VpnResult;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * What a refusal looks like to each audience. The player gets a short kick screen with one next step and the code.
 * Staff with the notify permission get one chat line with the reason and buttons. The console gets one line per
 * refusal. When the same player retries, the repeats within two minutes are folded into one later line.
 */
public final class LoginNotices {
    static final long REPEAT_WINDOW = TimeUnit.MINUTES.toMillis(2);
    static final int CONSOLE_PER_MINUTE = 30;
    private static final Repeats CONSOLE = new Repeats(), STAFF = new Repeats();
    private static final Object BURST = new Object();
    private static long burstMinute; // guarded by BURST
    private static int burstLines, burstSkipped;
    private static boolean summaryScheduled;
    private LoginNotices() { }

    /** What a VPN-type flag found, from the sources that voted for it: Tor before VPN before proxy, relay, hosting. */
    public static RecentDecision.Kind kind(VpnResult vpn) {
        if (vpn == null) return RecentDecision.Kind.UNSPECIFIED;
        EnumSet<DetectionDetails.Type> found = EnumSet.noneOf(DetectionDetails.Type.class);
        for (ProviderVote vote : vpn.getVotes()) if (vote.getStatus() == ProviderVote.Status.POSITIVE)
            vote.getDetails().getClassifications().forEach((type, yes) -> { if (Boolean.TRUE.equals(yes)) found.add(type); });
        for (DetectionDetails.Type type : new DetectionDetails.Type[]{DetectionDetails.Type.TOR, DetectionDetails.Type.VPN,
                DetectionDetails.Type.PROXY, DetectionDetails.Type.RELAY, DetectionDetails.Type.HOSTING})
            if (found.contains(type)) return RecentDecision.Kind.valueOf(type.name());
        return RecentDecision.Kind.UNSPECIFIED;
    }

    /** The VPN operator a source named ("Mullvad"), or null. */
    public static String operator(VpnResult vpn) {
        if (vpn == null) return null;
        for (ProviderVote vote : vpn.getVotes())
            if (vote.getStatus() == ProviderVote.Status.POSITIVE && vote.getDetails().getOperator() != null) return vote.getDetails().getOperator();
        return null;
    }

    /** A country in the reply's language when it is an ISO code ("DE" → "Germany"); provider names stay as they are. */
    public static String country(MessageCatalog messages, String country) {
        if (country == null) return messages.getString("reason.unknown-country");
        String clean = Lines.clean(country).trim();
        if (clean.matches("[A-Za-z]{2}")) {
            String name = new Locale("", clean.toUpperCase(Locale.ROOT)).getDisplayCountry(Locale.forLanguageTag(messages.language().replace('_', '-')));
            if (!name.isEmpty() && !name.equalsIgnoreCase(clean)) return name;
        }
        return clean.isEmpty() ? messages.getString("reason.unknown-country") : clean;
    }

    /** Why, in a few words: "VPN · Mullvad", "Tor", "Germany", "blocked by a rule". */
    public static String what(MessageCatalog messages, RecentDecision decision) {
        switch (decision.reason) {
            case VPN_FLAG:
                String kind = messages.getString("reason." + (decision.kind == null ? RecentDecision.Kind.UNSPECIFIED : decision.kind).name().toLowerCase(Locale.ROOT));
                return decision.operator == null ? kind : kind + " · " + decision.operator;
            case GEO_FLAG: return country(messages, decision.country);
            case ACCESS_RULE: return messages.getString("reason.access-rule");
            case EXTERNAL_POLICY: return messages.getString("reason.external");
            case EXTERNAL_UNAVAILABLE: return messages.getString("reason.external-unavailable");
            case OVERLOAD: return messages.getString("reason.overload");
            case IDENTITY_UNAVAILABLE: return messages.getString("reason.identity");
            case INTERNAL_ERROR: return messages.getString("reason.internal");
            default: return messages.getString("reason.lookup-unavailable");
        }
    }

    /** The message key of the kick screen for a reason. */
    static String kickKey(Reason reason) {
        switch (reason) {
            case VPN_FLAG: return "messages.vpn-block";
            case GEO_FLAG: return "messages.geo-block";
            case ACCESS_RULE: return "messages.access-denied";
            case EXTERNAL_POLICY: return "messages.external-denied";
            case EXTERNAL_UNAVAILABLE: return "messages.external-unavailable";
            case OVERLOAD: return "messages.busy";
            case IDENTITY_UNAVAILABLE: return "messages.identity-unavailable";
            default: return "messages.lookup-unavailable";
        }
    }

    /**
     * The kick screen in section-sign codes: the operator's text for the reason, then the code staff can look up.
     * Placeholders: %NAME%, %IP%, %COUNTRY%, %CITY%, %ISP%.
     */
    public static String kick(MessageCatalog messages, RecentDecision decision, Map<String, String> values) {
        Map<String, String> all = new HashMap<>(values);
        all.put("%NAME%", decision.name == null ? "" : decision.name);
        all.put("%IP%", decision.ip);
        if (decision.reason == Reason.GEO_FLAG) all.put("%COUNTRY%", country(messages, decision.country));
        String text = fill(messages.getString(kickKey(decision.reason)), all);
        String code = fill(messages.getString("messages.kick-code"), Collections.singletonMap("%CODE%", decision.code));
        return Lines.legacy(text) + "\n\n" + Lines.legacy(code);
    }

    /** One console line for a decision; a player's repeats within two minutes are folded into the next line. */
    public static void console(MessageCatalog messages, RecentDecision decision) {
        Logger logger = ConnectionGuard.getLogger();
        if (logger == null) return;
        Repeats.Seen seen = CONSOLE.claim(key(decision), decision.at);
        if (seen == null) return;
        String key = decision.outcome == RecentDecision.Outcome.REFUSED ? "notify.console-refused"
                : decision.outcome == RecentDecision.Outcome.WOULD_REFUSE ? "notify.console-observe" : "notify.console-let-in";
        String line = messages.text(key, decision.who(), what(messages, decision), decision.code);
        if (seen.attempts > 1) line = line + " · " + messages.text("notify.again", seen.attempts, Lines.span(messages, decision.at - seen.since));
        if (burst(messages, decision.at)) logger.info(Lines.plain(line));
    }

    /**
     * The staff line for a VPN or country flag, or empty while the player's repeats are folded. One chat line: the shield,
     * who and why (a click shows /cg explain), "×3" for repeats and the Allow button. Values are shortened with "…" so
     * the line fits the chat; the hover has the whole text.
     */
    public static Optional<ChatLine> staff(MessageCatalog messages, RecentDecision decision) {
        if (decision.reason != Reason.VPN_FLAG && decision.reason != Reason.GEO_FLAG) return Optional.empty();
        Repeats.Seen seen = STAFF.claim(key(decision), decision.at);
        if (seen == null) return Optional.empty();
        boolean vpn = decision.reason == Reason.VPN_FLAG;
        String key = "messages." + (vpn ? "vpn" : "geo") + "-notify"
                + (decision.outcome == RecentDecision.Outcome.REFUSED ? "" : decision.outcome == RecentDecision.Outcome.WOULD_REFUSE ? "-observe" : "-let-in");
        Map<String, String> values = new HashMap<>();
        values.put("%NAME%", decision.name == null ? decision.ip : decision.name);
        values.put("%IP%", decision.ip);
        values.put("%REASON%", what(messages, decision));
        values.put("%COUNTRY%", country(messages, decision.country));
        values.put("%CITY%", ""); values.put("%ISP%", "");
        String template = messages.getString(key);
        int room = ChatWidth.CHAT - staffLine(messages, decision, seen, vpn, "", "").width();
        String full = Lines.legacy(fill(template, values)), shown = ChatLine.fitted(template, values, room, "%REASON%", "%COUNTRY%", "%NAME%");
        String hover = (shown.equals(full) ? "" : Lines.plain(full) + "\n") + messages.text("notify.hover", decision.ip, Lines.date(messages, decision.at))
                + "\n" + messages.text("notify.why-hover", decision.code);
        return Optional.of(staffLine(messages, decision, seen, vpn, shown, hover).build());
    }

    private static ChatLine.Builder staffLine(MessageCatalog messages, RecentDecision decision, Repeats.Seen seen, boolean vpn, String text, String hover) {
        String explain = "cg explain " + decision.code;
        ChatLine.Builder line = ChatLine.builder().mark().text(text, hover, explain);
        if (seen.attempts > 1) line.text(Lines.MUTED + " ×" + seen.attempts,
                messages.text("notify.again", seen.attempts, Lines.span(messages, decision.at - seen.since)), explain);
        if (decision.outcome != RecentDecision.Outcome.LET_IN)
            line.suggest(messages.getString("notify.allow"), messages.getString("notify.allow-hover"),
                    "cg allow add " + decision.ip + " " + (vpn ? "vpn" : "geo") + " 7d ");
        return line;
    }

    private static String key(RecentDecision decision) {
        return (decision.name == null ? decision.ip : decision.name.toLowerCase(Locale.ROOT)) + "|" + decision.reason + "|" + decision.outcome;
    }

    private static String fill(String template, Map<String, String> values) {
        String out = template;
        for (Map.Entry<String, String> value : values.entrySet()) out = out.replace(value.getKey(), Lines.clean(value.getValue()));
        return out;
    }

    /** At most CONSOLE_PER_MINUTE lines a minute; the rest become one summary line. */
    private static boolean burst(MessageCatalog messages, long now) {
        synchronized (BURST) {
            long minute = now / 60_000;
            if (minute != burstMinute) { burstMinute = minute; burstLines = 0; }
            if (burstLines < CONSOLE_PER_MINUTE) { burstLines++; return true; }
            burstSkipped++;
            if (!summaryScheduled) {
                summaryScheduled = true;
                Notices.TIMER.schedule(() -> summary(messages), 60, TimeUnit.SECONDS);
            }
            return false;
        }
    }

    private static void summary(MessageCatalog messages) {
        int skipped;
        synchronized (BURST) { skipped = burstSkipped; burstSkipped = 0; summaryScheduled = false; }
        Logger logger = ConnectionGuard.getLogger();
        if (skipped > 0 && logger != null) logger.info(messages.text("notify.console-more", skipped));
    }

    /** Tests: forget folded repeats and the burst counter. */
    static void reset() {
        CONSOLE.clear(); STAFF.clear();
        synchronized (BURST) { burstMinute = 0; burstLines = 0; burstSkipped = 0; }
    }

    /** Folds repeats of one key: the first one shows, later ones within the window are counted into the next shown one. */
    static final class Repeats {
        static final class Seen {
            final int attempts; final long since;
            Seen(int attempts, long since) { this.attempts = attempts; this.since = since; }
        }
        private static final int MAX_KEYS = 4096;
        private final LinkedHashMap<String, long[]> seen = new LinkedHashMap<String, long[]>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, long[]> eldest) { return size() > MAX_KEYS; }
        };
        /** {shownAt, foldedSinceShown}; returns null when this one is folded. */
        synchronized Seen claim(String key, long now) {
            long[] entry = seen.get(key);
            if (entry == null) { seen.put(key, new long[]{now, 0}); return new Seen(1, now); }
            if (now - entry[0] < REPEAT_WINDOW) { entry[1]++; return null; }
            Seen result = new Seen((int) Math.min(Integer.MAX_VALUE, entry[1] + 1), entry[0]);
            entry[0] = now; entry[1] = 0;
            return result;
        }
        synchronized void clear() { seen.clear(); }
    }
}
