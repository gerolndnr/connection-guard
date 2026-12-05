package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Reason;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.logging.*;
import static org.junit.jupiter.api.Assertions.*;

class LoginNoticesTest {
    private final MessageCatalog en = MessageCatalog.defaults("en"), de = MessageCatalog.defaults("de");
    private final List<String> console = new ArrayList<>();

    @BeforeEach void capture() {
        LoginNotices.reset();
        Logger logger = Logger.getAnonymousLogger(); logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { console.add(record.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        ConnectionGuard.setLogger(logger);
    }
    @AfterEach void release() { ConnectionGuard.setLogger(null); LoginNotices.reset(); }

    private static RecentDecision decision(long at, String name, Reason reason, RecentDecision.Outcome outcome) {
        return new RecentDecision("AB2C", at, name, "192.0.2.7", reason, outcome, RecentDecision.Kind.VPN, "Fixture VPN", "DE");
    }

    @Test void kickScreenUsesTheReasonTextFillsPlaceholdersAndEndsWithTheCode() {
        String kick = LoginNotices.kick(en, decision(0, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED), Collections.emptyMap());
        assertTrue(Lines.plain(kick).startsWith("Please turn off your VPN or proxy"));
        assertTrue(Lines.plain(kick).endsWith("Need help? Give the staff this code: AB2C"));
        assertFalse(kick.contains("&"), "operator codes become section signs");
        assertFalse(kick.contains("/cg"), "players never see staff commands");
        assertFalse(kick.contains("<your IP>"));
        String geo = LoginNotices.kick(de, decision(0, "Steve", Reason.GEO_FLAG, RecentDecision.Outcome.REFUSED), Collections.emptyMap());
        assertTrue(Lines.plain(geo).contains("Deutschland"), geo);
        for (Reason reason : Reason.values()) {
            String text = Lines.plain(LoginNotices.kick(en, decision(0, null, reason, RecentDecision.Outcome.REFUSED), Collections.emptyMap()));
            assertTrue(text.endsWith("AB2C"), reason.name());
            assertFalse(text.contains("%"), reason + ": " + text);
        }
    }
    @Test void playerTextsCannotInjectColourCodes() {
        RecentDecision decision = new RecentDecision("AB2C", 0, "§cRed", "192.0.2.7", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED, null, null, null);
        Optional<ChatLine> line = LoginNotices.staff(en, decision);
        assertTrue(line.isPresent());
        assertFalse(line.get().parts.get(1).text.contains("§c"));
        assertTrue(line.get().plain().contains("Red refused"));
    }
    @Test void staffLineIsWhoAndWhyClickableForTheReasonWithTheAllowButtonAndFoldsRepeats() {
        long now = 1_000_000;
        ChatLine first = LoginNotices.staff(en, decision(now, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).get();
        assertEquals(ChatLine.Kind.PREFIX, first.parts.get(0).kind);
        assertEquals("⛨ ", first.parts.get(0).text);
        assertEquals("Steve refused: VPN · Fixture VPN", first.plain());
        ChatLine.Part text = first.parts.get(1);
        assertEquals("cg explain AB2C", text.command); assertFalse(text.suggest);
        assertTrue(text.hover.contains("IP 192.0.2.7") && text.hover.contains("/cg explain AB2C"), text.hover);
        List<ChatLine.Part> buttons = buttons(first);
        assertEquals(1, buttons.size());
        assertEquals("Allow", buttons.get(0).text);
        assertTrue(buttons.get(0).command.startsWith("cg allow add 192.0.2.7 vpn 7d")); assertTrue(buttons.get(0).suggest);
        assertFalse(LoginNotices.staff(en, decision(now + 10_000, "steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).isPresent());
        assertFalse(LoginNotices.staff(en, decision(now + 20_000, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).isPresent());
        ChatLine later = LoginNotices.staff(en, decision(now + LoginNotices.REPEAT_WINDOW + 1, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).get();
        assertTrue(later.plain().endsWith("×3"), later.plain());
        assertTrue(later.parts.stream().anyMatch(part -> "3 attempts in 2 min".equals(part.hover)));
    }
    @Test void letInLinesHaveNoButtonAndOtherReasonsHaveNoStaffLine() {
        ChatLine letIn = LoginNotices.staff(en, decision(0, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.LET_IN)).get();
        assertEquals("Steve let in despite VPN · Fixture VPN", letIn.plain());
        assertTrue(buttons(letIn).isEmpty());
        assertEquals("Alex would be refused: Germany", LoginNotices.staff(en, decision(0, "Alex", Reason.GEO_FLAG, RecentDecision.Outcome.WOULD_REFUSE)).get().plain());
        assertFalse(LoginNotices.staff(en, decision(0, "Alex", Reason.ACCESS_RULE, RecentDecision.Outcome.REFUSED)).isPresent());
    }
    @Test void staffLinesFitTheChatInEveryLanguageAndShortenOnlyWhatIsTooLong() {
        for (String language : Arrays.asList("en", "de", "es")) {
            MessageCatalog messages = MessageCatalog.defaults(language);
            // A 16-character name, a repeat and an operator name: everything shown in full.
            LoginNotices.reset();
            long at = 50_000_000;
            for (int i = 0; i < 3; i++) LoginNotices.staff(messages, vpn(at + i, "xXDarkKnight09Xx", RecentDecision.Outcome.REFUSED, RecentDecision.Kind.VPN, "NordVPN"));
            ChatLine repeat = LoginNotices.staff(messages, vpn(at + LoginNotices.REPEAT_WINDOW + 1, "xXDarkKnight09Xx", RecentDecision.Outcome.REFUSED, RecentDecision.Kind.VPN, "NordVPN")).get();
            assertTrue(repeat.width() <= ChatWidth.CHAT, language + " " + repeat.width());
            assertTrue(repeat.plain().contains("NordVPN") && !repeat.plain().contains("…"), repeat.plain());
            // The widest name, observe mode, a long operator and twelve repeats: the operator is shortened, the hover has it.
            LoginNotices.reset();
            String widest = "WWWWWWWWWWWWWWWW";
            for (int i = 0; i < 12; i++) LoginNotices.staff(messages, vpn(at + i, widest, RecentDecision.Outcome.WOULD_REFUSE, RecentDecision.Kind.HOSTING, "Private Internet Access"));
            ChatLine worst = LoginNotices.staff(messages, vpn(at + LoginNotices.REPEAT_WINDOW + 1, widest, RecentDecision.Outcome.WOULD_REFUSE, RecentDecision.Kind.HOSTING, "Private Internet Access")).get();
            assertTrue(worst.width() <= ChatWidth.CHAT, language + " " + worst.width() + " " + worst.plain());
            assertTrue(worst.plain().contains("…"), worst.plain());
            assertTrue(worst.parts.get(1).hover.contains("Private Internet Access"), worst.parts.get(1).hover);
            // The longest country name, in every outcome.
            for (RecentDecision.Outcome outcome : RecentDecision.Outcome.values()) {
                LoginNotices.reset();
                ChatLine geo = LoginNotices.staff(messages, new RecentDecision("AB2C", at, widest, "192.0.2.7", Reason.GEO_FLAG, outcome, null, null, "GS")).get();
                assertTrue(geo.width() <= ChatWidth.CHAT, language + " " + outcome + " " + geo.width() + " " + geo.plain());
            }
        }
    }
    private static RecentDecision vpn(long at, String name, RecentDecision.Outcome outcome, RecentDecision.Kind kind, String operator) {
        return new RecentDecision("AB2C", at, name, "192.0.2.7", Reason.VPN_FLAG, outcome, kind, operator, null);
    }
    private static List<ChatLine.Part> buttons(ChatLine line) {
        List<ChatLine.Part> buttons = new ArrayList<>();
        for (ChatLine.Part part : line.parts) if (part.kind == ChatLine.Kind.BUTTON) buttons.add(part);
        return buttons;
    }
    @Test void consoleGetsOneLinePerRefusalWithTheCode() {
        long now = 5_000_000;
        LoginNotices.console(en, decision(now, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED));
        LoginNotices.console(en, decision(now + 1000, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED));
        LoginNotices.console(en, decision(now + 2000, "Alex", Reason.GEO_FLAG, RecentDecision.Outcome.WOULD_REFUSE));
        assertEquals(Arrays.asList("Refused Steve (192.0.2.7): VPN · Fixture VPN · code AB2C",
                "Would refuse Alex (192.0.2.7): Germany · code AB2C (observe mode)"), console);
    }
    @Test void aJoinWaveIsCappedPerMinute() {
        long minute = 120 * 60_000L;
        for (int i = 0; i < LoginNotices.CONSOLE_PER_MINUTE + 20; i++)
            LoginNotices.console(en, decision(minute + i, "Player" + i, Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED));
        assertEquals(LoginNotices.CONSOLE_PER_MINUTE, console.size());
        LoginNotices.console(en, decision(minute + 60_000, "Next", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED));
        assertEquals(LoginNotices.CONSOLE_PER_MINUTE + 1, console.size());
    }
    @Test void countriesAreNamedInTheReplyLanguage() {
        assertEquals("Germany", LoginNotices.country(en, "de"));
        assertEquals("Deutschland", LoginNotices.country(de, "DE"));
        assertEquals("Fixture Land", LoginNotices.country(en, "Fixture Land"));
        assertEquals(en.getString("reason.unknown-country"), LoginNotices.country(en, null));
    }
}
