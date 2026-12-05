package com.github.gerolndnr.connectionguard.velocity;

import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Draws core's replies, kick screens and chat lines with Adventure; section-sign codes become colours, also in the console. */
public final class VelocityChat {
    private VelocityChat() { }

    /** Section-sign codes, hex colours ({@code §x§r§r§g§g§b§b}) included; Velocity itself shows clients before 1.16 the nearest named colour. */
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder().character('§')
            .hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    public static Component text(String legacy) { return LEGACY.deserialize(legacy); }

    /** A chat line: the shield in aqua, buttons as their label in aqua between dark grey brackets. */
    public static Component render(ChatLine line) {
        Component out = Component.empty();
        for (int i = 0; i < line.parts.size(); i++) {
            ChatLine.Part part = line.parts.get(i);
            String gap = line.gapBefore(i);
            if (!gap.isEmpty()) out = out.append(Component.text(gap));
            Component next;
            if (part.kind == ChatLine.Kind.PREFIX) next = Component.text(part.text, NamedTextColor.AQUA);
            else if (part.kind == ChatLine.Kind.BUTTON) next = Component.text()
                    .append(Component.text(ChatLine.OPEN, NamedTextColor.DARK_GRAY))
                    .append(Component.text(part.text, NamedTextColor.AQUA))
                    .append(Component.text(ChatLine.CLOSE, NamedTextColor.DARK_GRAY)).build();
            else next = text(part.text);
            ClickEvent click = click(part);
            if (click != null) next = next.clickEvent(click);
            if (part.hover != null) next = next.hoverEvent(HoverEvent.showText(Component.text(part.hover)));
            out = out.append(next);
        }
        return out;
    }

    private static ClickEvent click(ChatLine.Part part) {
        if (part.url != null) return ClickEvent.openUrl(part.url);
        if (part.command == null) return null;
        return part.suggest ? ClickEvent.suggestCommand("/" + part.command) : ClickEvent.runCommand("/" + part.command);
    }
}
