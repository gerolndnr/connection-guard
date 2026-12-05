package com.github.gerolndnr.connectionguard.bungee;

import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.*;

/**
 * Draws core's chat lines with the BungeeCord chat API. A neutral parent: extras inherit colour and click action from
 * their parent component.
 */
public final class BungeeChat {
    private static final String COMMAND = "/";
    /** Protocol version of Minecraft 1.16, the first client that shows hex colours. */
    static final int HEX_CLIENTS = 735;
    private BungeeChat() { }

    /**
     * Section-sign text for one connection. BungeeCord sends hex colours unchanged, and a client before 1.16 shows them as
     * white; it gets the nearest named colour instead, as Velocity does. An unknown version (0 or less) counts as new.
     */
    public static BaseComponent[] legacy(String legacy, int protocolVersion) {
        return TextComponent.fromLegacyText(protocolVersion > 0 && protocolVersion < HEX_CLIENTS ? Lines.downsample(legacy) : legacy);
    }

    /** The kick screen, as one component. */
    public static TextComponent kick(String legacy, int protocolVersion) { return new TextComponent(legacy(legacy, protocolVersion)); }

    public static TextComponent render(ChatLine line) { return render(line, 0); }

    /** A chat line: the shield in aqua, buttons as their label in aqua between dark grey brackets. */
    public static TextComponent render(ChatLine line, int protocolVersion) {
        TextComponent out = new TextComponent("");
        for (int i = 0; i < line.parts.size(); i++) {
            ChatLine.Part part = line.parts.get(i);
            String gap = line.gapBefore(i);
            if (!gap.isEmpty()) out.addExtra(new TextComponent(gap));
            TextComponent next;
            if (part.kind == ChatLine.Kind.PREFIX) {
                next = new TextComponent(part.text);
                next.setColor(ChatColor.AQUA);
            } else if (part.kind == ChatLine.Kind.BUTTON) {
                next = new TextComponent("");
                next.addExtra(coloured(ChatLine.OPEN, ChatColor.DARK_GRAY));
                next.addExtra(coloured(part.text, ChatColor.AQUA));
                next.addExtra(coloured(ChatLine.CLOSE, ChatColor.DARK_GRAY));
            } else next = new TextComponent(legacy(part.text, protocolVersion));
            if (part.url != null) next.setClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, part.url));
            else if (part.command != null)
                next.setClickEvent(new ClickEvent(part.suggest ? ClickEvent.Action.SUGGEST_COMMAND : ClickEvent.Action.RUN_COMMAND, COMMAND + part.command));
            if (part.hover != null) next.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new BaseComponent[]{new TextComponent(part.hover)}));
            out.addExtra(next);
        }
        return out;
    }

    private static TextComponent coloured(String text, ChatColor colour) {
        TextComponent out = new TextComponent(text);
        out.setColor(colour);
        return out;
    }
}
