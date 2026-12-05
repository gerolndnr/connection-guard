package com.github.gerolndnr.connectionguard.spigot.listener;

import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import com.github.gerolndnr.connectionguard.core.update.Updates;
import com.github.gerolndnr.connectionguard.spigot.ConnectionGuardSpigotPlugin;
import com.github.gerolndnr.connectionguard.spigot.SpigotChat;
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
                for (ChatLine line : notice.lines(player.hasPermission(Updates.PERMISSION_COMMAND))) player.spigot().sendMessage(SpigotChat.render(line));
            });
        });
    }
}
