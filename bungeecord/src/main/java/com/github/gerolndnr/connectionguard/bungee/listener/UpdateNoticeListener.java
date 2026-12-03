package com.github.gerolndnr.connectionguard.bungee.listener;

import com.github.gerolndnr.connectionguard.bungee.ConnectionGuardBungeePlugin;
import com.github.gerolndnr.connectionguard.core.update.Updates;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.chat.*;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;
import java.util.concurrent.TimeUnit;

/** Tells staff about a new release a few seconds after login; never on the login path, at most once per version. */
public final class UpdateNoticeListener implements Listener {
    @EventHandler public void joined(PostLoginEvent event) {
        ProxiedPlayer player = event.getPlayer();
        if (!player.hasPermission(Updates.PERMISSION_NOTIFY)) return;
        ProxyServer.getInstance().getScheduler().schedule(ConnectionGuardBungeePlugin.getInstance(), () -> {
            if (!player.isConnected() || !player.hasPermission(Updates.PERMISSION_NOTIFY)) return;
            Updates.takeStaffNotice(player.getUniqueId()).ifPresent(notice -> {
                player.sendMessage(TextComponent.fromLegacyText(ChatColor.AQUA + "[Connection Guard] " + (notice.urgent ? ChatColor.YELLOW : ChatColor.WHITE) + notice.text));
                // A neutral parent: extras inherit colour and click action from their parent component.
                TextComponent buttons = new TextComponent("");
                buttons.addExtra(button(notice.notes, notice.notesHover, "/cg update"));
                if (player.hasPermission(Updates.PERMISSION_COMMAND)) {
                    buttons.addExtra(new TextComponent("  "));
                    buttons.addExtra(button(notice.install, notice.installHover, "/cg update install"));
                }
                player.sendMessage(buttons);
            });
        }, 3, TimeUnit.SECONDS);
    }

    private static TextComponent button(String label, String hover, String command) {
        TextComponent button = new TextComponent("[ " + label + " ]");
        button.setColor(ChatColor.AQUA); button.setBold(true);
        button.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        button.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new BaseComponent[]{new TextComponent(hover)}));
        return button;
    }
}
