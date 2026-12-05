package com.github.gerolndnr.connectionguard.bungee.listener;

import com.github.gerolndnr.connectionguard.core.cloud.*;
import com.github.gerolndnr.connectionguard.bungee.BungeeChat;
import com.github.gerolndnr.connectionguard.bungee.ConnectionGuardBungeePlugin;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;
import java.util.concurrent.TimeUnit;

public final class CloudDashboardNoticeListener implements Listener {
    @EventHandler public void joined(ServerConnectedEvent event) {
        if (CloudSync.isRunning() && event.getPlayer().hasPermission(CloudLinkNotice.PERMISSION)) later(event.getPlayer(), 0);
    }
    private static void later(ProxiedPlayer player, int retry) {
        ConnectionGuardBungeePlugin plugin = ConnectionGuardBungeePlugin.getInstance();
        plugin.getProxy().getScheduler().schedule(plugin, () -> {
            if (!player.isConnected() || !player.hasPermission(CloudLinkNotice.PERMISSION)) return;
            if (CloudSync.awaitingLinkState() && retry < 15) { later(player, retry + 1); return; }
            CloudSync.takeJoinNotice(player.getUniqueId(), true, false).ifPresent(notice -> {
                for (ChatLine line : notice.lines()) player.sendMessage(BungeeChat.render(line, player.getPendingConnection().getVersion()));
            });
        }, 2, TimeUnit.SECONDS);
    }
}
