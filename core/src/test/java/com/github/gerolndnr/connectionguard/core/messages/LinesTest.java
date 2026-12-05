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
    @Test void hexColoursBecomeTheFormEveryPlatformReads() {
        assertEquals("§x§f§f§5§5§0§0Refused", Lines.legacy("&#FF5500Refused"));
        assertEquals("§x§f§f§5§5§0§0Refused", Lines.legacy("&x&f&f&5&5&0&0Refused"));
        assertEquals("§7a §x§0§0§a§a§f§fb §lc", Lines.legacy("&7a &#00aaffb &lc"));
        // Not a colour: left as typed.
        assertEquals("&#12345 &#gg0000 &#ff55", Lines.legacy("&#12345 &#gg0000 &#ff55"));
        assertEquals("Refused by rule", Lines.plain(Lines.legacy("&#ff5500Refused &x&0&0&f&f&0&0by &lrule")));
        assertEquals("Refused", Lines.clean(Lines.legacy("&#ff5500Refused")));
    }
    @Test void withoutHexColoursTheNearestNamedOne() {
        assertEquals("§cRefused §aok §7as is", Lines.downsample("§x§f§f§5§5§5§5Refused §x§5§5§f§f§5§5ok §7as is"));
        assertEquals("§6orange", Lines.downsample(Lines.legacy("&#ff9900orange")));
        String codes = "0123456789abcdef";
        int[] named = {0x000000, 0x0000aa, 0x00aa00, 0x00aaaa, 0xaa0000, 0xaa00aa, 0xffaa00, 0xaaaaaa,
                0x555555, 0x5555ff, 0x55ff55, 0x55ffff, 0xff5555, 0xff55ff, 0xffff55, 0xffffff};
        for (int i = 0; i < named.length; i++) assertEquals(codes.charAt(i), Lines.nearest(named[i]), Integer.toHexString(named[i]));
        Lines.hexColours(false);
        try { assertEquals("§cRefused", Lines.legacy("&#ff5555Refused")); }
        finally { Lines.hexColours(true); }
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
