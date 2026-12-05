package com.github.gerolndnr.connectionguard.bungee;

import com.github.gerolndnr.connectionguard.core.messages.Lines;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BungeeChatTest {
    private static final int MC_1_20 = 763, MC_1_8 = 47;

    @Test void newClientsGetTheHexColour() {
        assertEquals("#ff5500", colourOf(BungeeChat.legacy(Lines.legacy("&#ff5500Refused"), MC_1_20), "Refused"));
        // Version unknown: as new.
        assertEquals("#ff5500", colourOf(BungeeChat.legacy(Lines.legacy("&#ff5500Refused"), 0), "Refused"));
    }

    @Test void oldClientsGetTheNearestNamedColour() {
        assertEquals(ChatColor.RED.getName(), colourOf(BungeeChat.legacy(Lines.legacy("&#ff5555Refused"), MC_1_8), "Refused"));
        assertEquals(ChatColor.GOLD.getName(), colourOf(BungeeChat.legacy(Lines.legacy("&#ff9900Refused"), MC_1_8), "Refused"));
        TextComponent kick = BungeeChat.kick(Lines.legacy("&#ff5555Refused &7by rule"), MC_1_8);
        assertEquals("§cRefused §7by rule", kick.toLegacyText().replace("§f", ""));
    }

    private static String colourOf(BaseComponent[] parts, String text) {
        for (BaseComponent part : parts) if (part instanceof TextComponent && ((TextComponent) part).getText().equals(text)) return part.getColor().getName();
        return null;
    }
}
