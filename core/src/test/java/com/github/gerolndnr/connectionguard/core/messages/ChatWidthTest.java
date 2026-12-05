package com.github.gerolndnr.connectionguard.core.messages;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatWidthTest {
    @Test void widthsAreTheClientFontsAdvances() {
        assertEquals(28, ChatWidth.width("Steve"));
        assertEquals(4, ChatWidth.width(" "));
        assertEquals(2, ChatWidth.width("i"));
        assertEquals(6, ChatWidth.width("W"));
        assertEquals(8, ChatWidth.width("⛨"));
        assertEquals(8, ChatWidth.width(ChatWidth.ELLIPSIS));
        assertEquals(ChatWidth.width("Steve"), ChatWidth.width("§f§x§f§f§5§5§0§0Steve"), "colour codes take no room");
        assertEquals(ChatWidth.width("Steve") + 5, ChatWidth.width("§lSteve"), "bold adds one per character");
        assertEquals(ChatWidth.width("Steve") + 1, ChatWidth.width("§lS§7teve"), "a colour ends bold");
        assertEquals(9, ChatWidth.width("漢"), "characters only the unifont has are counted wide");
    }
    @Test void fitShortensWithAnEllipsisOnlyWhenNeeded() {
        assertEquals("VPN · Mullvad", ChatWidth.fit("VPN · Mullvad", 64));
        String shorter = ChatWidth.fit("VPN · Private Internet Access", 60);
        assertTrue(shorter.endsWith("…") && ChatWidth.width(shorter) <= 60, shorter);
        assertEquals("VPN…", ChatWidth.fit("VPN · Mullvad", 30), "no separator before the ellipsis");
        assertEquals("…", ChatWidth.fit("Mullvad", 3));
    }
}
