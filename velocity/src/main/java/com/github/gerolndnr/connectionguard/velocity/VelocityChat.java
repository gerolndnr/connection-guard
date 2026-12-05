package com.github.gerolndnr.connectionguard.velocity;

import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Draws core's replies, kick screens and chat lines with Adventure; section-sign codes become colours, also in the console. */
public final class VelocityChat {
    private VelocityChat() { }

    /** Section-sign codes, hex colours ({@code §x§r§r§g§g§b§b}) included; Velocity itself shows clients before 1.16 the nearest named colour. */
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder().character('§')
            .hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    public static Component text(String legacy) { return LEGACY.deserialize(legacy); }

    public static Component render(ChatLine line) {
        Component out = Component.empty();
        for (ChatLine.Part part : line.parts) {
            Component next;
            if (part.kind == ChatLine.Kind.PREFIX) next = Component.text(part.text, NamedTextColor.AQUA);
            else if (part.kind == ChatLine.Kind.BUTTON) {
                next = Component.text("[ " + part.text + " ]", NamedTextColor.AQUA, TextDecoration.BOLD)
                        .clickEvent(part.suggest ? ClickEvent.suggestCommand("/" + part.command) : ClickEvent.runCommand("/" + part.command));
                out = out.append(Component.text("  "));
            } else next = text(part.text);
            if (part.hover != null) next = next.hoverEvent(HoverEvent.showText(Component.text(part.hover)));
            out = out.append(next);
        }
        return out;
    }
}
