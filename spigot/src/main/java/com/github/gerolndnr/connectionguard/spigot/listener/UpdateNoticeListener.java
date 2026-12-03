package com.github.gerolndnr.connectionguard.spigot.listener;

import com.github.gerolndnr.connectionguard.core.update.Updates;
import com.github.gerolndnr.connectionguard.spigot.ConnectionGuardSpigotPlugin;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Tells staff about a new release of this server's Connection Guard a few seconds after join, at most once per version.
 * The buttons use the namespaced command, so behind a proxy they reach this server rather than the proxy's /cg.
 */
public final class UpdateNoticeListener implements Listener {
    @EventHandler public void joined(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!player.hasPermission(Updates.PERMISSION_NOTIFY)) return;
        ConnectionGuardSpigotPlugin.getInstance().tasks().entityLater(player, 60, () -> {
            if (!player.isOnline() || !player.hasPermission(Updates.PERMISSION_NOTIFY)) return;
            Updates.takeStaffNotice(player.getUniqueId()).ifPresent(notice -> {
                player.sendMessage(ChatColor.AQUA + "[Connection Guard] " + (notice.urgent ? ChatColor.YELLOW : ChatColor.WHITE) + notice.text);
                // A neutral parent: extras inherit colour and click action from their parent component.
                TextComponent buttons = new TextComponent("");
                buttons.addExtra(button(notice.notes, notice.notesHover, "/connectionguard:cg update"));
                if (player.hasPermission(Updates.PERMISSION_COMMAND)) {
                    buttons.addExtra(new TextComponent("  "));
                    buttons.addExtra(button(notice.install, notice.installHover, "/connectionguard:cg update install"));
                }
                player.spigot().sendMessage(buttons);
            });
        });
    }

    private static TextComponent button(String label, String hover, String command) {
        TextComponent button = new TextComponent("[ " + label + " ]");
        button.setColor(ChatColor.AQUA); button.setBold(true);
        button.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        button.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new BaseComponent[]{new TextComponent(hover)}));
        return button;
    }
}
