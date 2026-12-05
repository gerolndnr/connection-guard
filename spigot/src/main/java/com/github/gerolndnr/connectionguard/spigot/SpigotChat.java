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

    public static TextComponent render(ChatLine line) {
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
                TextComponent text = new TextComponent(TextComponent.fromLegacyText(part.text));
                if (part.hover != null) text.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new BaseComponent[]{new TextComponent(part.hover)}));
                out.addExtra(text);
            }
        }
        return out;
    }
}
