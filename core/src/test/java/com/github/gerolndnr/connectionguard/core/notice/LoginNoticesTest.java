package com.github.gerolndnr.connectionguard.core.notice;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Reason;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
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
        assertTrue(line.get().plain().contains("Red was refused"));
    }
    @Test void staffLineHasTheReasonAndBothButtonsAndFoldsRepeats() {
        long now = 1_000_000;
        ChatLine first = LoginNotices.staff(en, decision(now, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).get();
        assertEquals("[Connection Guard] Steve was refused: VPN · Fixture VPN", first.plain());
        List<ChatLine.Part> buttons = new ArrayList<>();
        for (ChatLine.Part part : first.parts) if (part.kind == ChatLine.Kind.BUTTON) buttons.add(part);
        assertEquals(2, buttons.size());
        assertEquals("cg explain AB2C", buttons.get(0).command); assertFalse(buttons.get(0).suggest);
        assertTrue(buttons.get(1).command.startsWith("cg allow add 192.0.2.7 vpn 7d")); assertTrue(buttons.get(1).suggest);
        assertFalse(LoginNotices.staff(en, decision(now + 10_000, "steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).isPresent());
        assertFalse(LoginNotices.staff(en, decision(now + 20_000, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).isPresent());
        ChatLine later = LoginNotices.staff(en, decision(now + LoginNotices.REPEAT_WINDOW + 1, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.REFUSED)).get();
        assertTrue(later.plain().contains("3 attempts in 2 min"), later.plain());
    }
    @Test void letInLinesHaveNoAllowButtonAndOtherReasonsHaveNoStaffLine() {
        ChatLine letIn = LoginNotices.staff(en, decision(0, "Steve", Reason.VPN_FLAG, RecentDecision.Outcome.LET_IN)).get();
        assertTrue(letIn.plain().contains("blocking is off"));
        assertEquals(1, letIn.parts.stream().filter(p -> p.kind == ChatLine.Kind.BUTTON).count());
        assertTrue(LoginNotices.staff(en, decision(0, "Alex", Reason.GEO_FLAG, RecentDecision.Outcome.WOULD_REFUSE)).get().plain().contains("observe mode"));
        assertFalse(LoginNotices.staff(en, decision(0, "Alex", Reason.ACCESS_RULE, RecentDecision.Outcome.REFUSED)).isPresent());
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
