package com.github.gerolndnr.connectionguard.spigot;

import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.*;

/**
 * Draws core's chat lines with the BungeeCord chat API. A neutral parent: extras inherit colour and click action from
 * their parent component. Buttons use the namespaced command, so behind a proxy they reach this server.
 */
public final class SpigotChat {
    private static final String COMMAND = "/connectionguard:";
    private SpigotChat() { }

    /**
     * Whether this server shows hex colours: Bukkit since 1.16, whose chat API has {@code ChatColor.of(String)}. Without
     * them core writes the nearest named colour instead (Lines.hexColours).
     */
    public static boolean hexColours() {
        try { ChatColor.class.getMethod("of", String.class); return true; }
        catch (NoSuchMethodException | LinkageError absent) { return false; }
    }

    /** A chat line: the shield in aqua, buttons as their label in aqua between dark grey brackets. */
    public static TextComponent render(ChatLine line) {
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
            } else next = new TextComponent(TextComponent.fromLegacyText(part.text));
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
