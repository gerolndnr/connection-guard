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

    public static TextComponent render(ChatLine line, int protocolVersion) {
        TextComponent out = new TextComponent("");
        for (ChatLine.Part part : line.parts) {
            if (part.kind == ChatLine.Kind.PREFIX) {
                TextComponent prefix = new TextComponent(part.text);
                prefix.setColor(ChatColor.AQUA);
                out.addExtra(prefix);
            } else if (part.kind == ChatLine.Kind.BUTTON) {
                out.addExtra(new TextComponent("  "));
                TextComponent button = new TextComponent("[ " + part.text + " ]");
                button.setColor(ChatColor.AQUA); button.setBold(true);
                button.setClickEvent(new ClickEvent(part.suggest ? ClickEvent.Action.SUGGEST_COMMAND : ClickEvent.Action.RUN_COMMAND, COMMAND + part.command));
                if (part.hover != null) button.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new BaseComponent[]{new TextComponent(part.hover)}));
                out.addExtra(button);
            } else {
                TextComponent text = new TextComponent(legacy(part.text, protocolVersion));
                if (part.hover != null) text.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new BaseComponent[]{new TextComponent(part.hover)}));
                out.addExtra(text);
            }
        }
        return out;
    }
}
