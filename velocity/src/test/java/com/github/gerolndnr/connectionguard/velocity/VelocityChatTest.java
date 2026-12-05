package com.github.gerolndnr.connectionguard.velocity;

import com.github.gerolndnr.connectionguard.core.messages.Lines;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class VelocityChatTest {
    /** Minecraft's order, as the legacy codes 0 to f. */
    private static final List<NamedTextColor> CODES = Arrays.asList(NamedTextColor.BLACK, NamedTextColor.DARK_BLUE,
            NamedTextColor.DARK_GREEN, NamedTextColor.DARK_AQUA, NamedTextColor.DARK_RED, NamedTextColor.DARK_PURPLE,
            NamedTextColor.GOLD, NamedTextColor.GRAY, NamedTextColor.DARK_GRAY, NamedTextColor.BLUE, NamedTextColor.GREEN,
            NamedTextColor.AQUA, NamedTextColor.RED, NamedTextColor.LIGHT_PURPLE, NamedTextColor.YELLOW, NamedTextColor.WHITE);

    @Test void hexColoursArriveExactly() {
        Component text = VelocityChat.text(Lines.legacy("&#ff5500Refused &7by rule"));
        assertEquals(TextColor.color(0xff5500), colourOf(text, "Refused "));
        assertEquals(NamedTextColor.GRAY, colourOf(text, "by rule"));
    }

    /** Old clients see the colour Velocity picks for them; Spigot and BungeeCord pick it with Lines.downsample. */
    @Test void everyPlatformPicksTheSameNamedColourForOldClients() {
        Random random = new Random(122);
        for (int n = 0; n < 20_000; n++) {
            int rgb = random.nextInt(0x1000000);
            String hex = String.format("§x§%c§%c§%c§%c§%c§%c", (Object[]) String.format("%06x", rgb).chars().mapToObj(c -> (char) c).toArray(Character[]::new));
            String downsampled = Lines.downsample(hex + "a");
            char expected = "0123456789abcdef".charAt(CODES.indexOf(NamedTextColor.nearestTo(TextColor.color(rgb))));
            assertEquals("§" + expected + "a", downsampled, Integer.toHexString(rgb));
        }
    }

    private static TextColor colourOf(Component root, String content) {
        if (root instanceof TextComponent && ((TextComponent) root).content().equals(content)) return root.color();
        for (Component child : root.children()) {
            TextColor found = colourOf(child, content);
            if (found != null) return found;
        }
        return null;
    }
}
