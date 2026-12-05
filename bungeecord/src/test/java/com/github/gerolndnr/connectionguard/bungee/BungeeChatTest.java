package com.github.gerolndnr.connectionguard.bungee;

import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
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

    @Test void linesStartWithTheShieldAndDrawButtonsInGreyBrackets() {
        ChatLine line = ChatLine.builder().mark().text("§x§f§f§5§5§5§5Steve §7refused", "IP 192.0.2.7", "cg explain AB2C")
                .suggest("Allow", "Lets this address in", "cg allow add 192.0.2.7 vpn 7d ").open("Link", "Opens it", "https://example.org/a").build();
        TextComponent rendered = BungeeChat.render(line, MC_1_8);
        assertEquals("⛨ Steve refused  [Allow] [Link]", rendered.toPlainText());
        String legacy = rendered.toLegacyText();
        assertTrue(legacy.contains("§c") && !legacy.contains("§x"), "old clients get the nearest named colour: " + legacy);
        assertTrue(legacy.contains("§8[§bAllow§8]"), legacy);
        BaseComponent text = rendered.getExtra().get(1), allow = rendered.getExtra().get(3), link = rendered.getExtra().get(5);
        assertEquals("/cg explain AB2C", text.getClickEvent().getValue());
        assertEquals(ClickEvent.Action.SUGGEST_COMMAND, allow.getClickEvent().getAction());
        assertEquals(ClickEvent.Action.OPEN_URL, link.getClickEvent().getAction());
        assertEquals("https://example.org/a", link.getClickEvent().getValue());
    }

    private static String colourOf(BaseComponent[] parts, String text) {
        for (BaseComponent part : parts) if (part instanceof TextComponent && ((TextComponent) part).getText().equals(text)) return part.getColor().getName();
        return null;
    }
}
