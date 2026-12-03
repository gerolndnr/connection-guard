package com.github.gerolndnr.connectionguard.core.messages;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LinesTest {
    private final MessageCatalog en = MessageCatalog.defaults("en"), de = MessageCatalog.defaults("de");

    @Test void outsideValuesLoseTheirColourCodesAndLineBreaks() {
        assertEquals("Steve red", Lines.clean("§lSteve §cred"));
        assertEquals("a b", Lines.clean("a\nb"));
        assertEquals("", Lines.clean(null));
    }
    @Test void operatorCodesBecomeSectionSignsAndStraySignsAreDropped() {
        assertEquals("§f§lTitle §7grey & more", Lines.legacy("&f&LTitle &7grey & more"));
        assertEquals("a   b", Lines.legacy("a § b"));
        assertEquals("Title grey", Lines.plain(Lines.legacy("&f&lTitle &7grey")));
    }
    @Test void spansRoundDownToTheLargestUnit() {
        assertEquals("0 s", Lines.span(en, -5));
        assertEquals("59 s", Lines.span(en, 59_999));
        assertEquals("4 min", Lines.span(en, 4 * 60_000 + 59_000));
        assertEquals("47 h", Lines.span(en, 47 * 3_600_000L));
        assertEquals("2 days", Lines.span(en, 48 * 3_600_000L));
        assertEquals("just now", Lines.ago(en, 1_000, 3_000));
        assertEquals("4 min ago", Lines.ago(en, 0, 4 * 60_000));
        assertEquals(en.getString("time.permanent"), Lines.until(en, 0, 1));
        assertTrue(Lines.until(en, 7 * 86_400_000L, 0).contains("7 days"));
    }
    @Test void datesAreReadableAndFollowTheReplyLanguage() {
        long at = 1_796_000_000_000L; // in 2026
        assertTrue(Lines.date(en, at).matches("\\d{1,2} \\p{L}+\\.? 2026, \\d{2}:\\d{2}"), Lines.date(en, at));
        assertFalse(Lines.date(en, at).contains(Long.toString(at)));
        assertTrue(Lines.date(de, at).contains("2026"));
    }
    @Test void titlesAndRowsKeepTheStartupLook() {
        assertEquals("Connection Guard · Commands", Lines.plain(Lines.title(en, en.getString("help.title"))));
        List<String> chat = new ArrayList<>(), console = new ArrayList<>();
        new Lines.Out(chat::add, false).row("Mode", "enforce").hint("Next: /cg doctor");
        new Lines.Out(console::add, true).row("Mode", "enforce").row("A label longer than twelve", "x");
        assertEquals("  Mode  enforce", Lines.plain(chat.get(0)));
        assertEquals("  Next: /cg doctor", Lines.plain(chat.get(1)));
        assertEquals("  Mode        enforce", Lines.plain(console.get(0)));
        assertEquals("  A label longer than twelve x", Lines.plain(console.get(1)));
    }
    @Test void sourcesGetTheNamesOperatorsKnow() {
        assertEquals("ProxyCheck", SourceNames.of("ProxyCheckVpnProvider"));
        assertEquals("ProxyCheck", SourceNames.of("vpn.proxycheck#2"));
        assertEquals("Connection Guard Intel", SourceNames.of("vpn.connectionguard-intel"));
        assertEquals("Tor exit list", SourceNames.of("vpn.tor"));
        assertEquals("IP-API", SourceNames.of("geo.ip-api"));
        assertEquals("my-source", SourceNames.of("extension.my-source"));
        assertEquals("Fixture", SourceNames.of("§cFixture"));
        assertEquals("", SourceNames.of(null));
    }
}
