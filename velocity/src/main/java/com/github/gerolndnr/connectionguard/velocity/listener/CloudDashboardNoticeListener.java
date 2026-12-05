package com.github.gerolndnr.connectionguard.velocity.listener;

import com.github.gerolndnr.connectionguard.core.cloud.*;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import com.github.gerolndnr.connectionguard.velocity.ConnectionGuardVelocityPlugin;
import com.github.gerolndnr.connectionguard.velocity.VelocityChat;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import java.util.concurrent.TimeUnit;

public final class CloudDashboardNoticeListener {
    @Subscribe public void joined(ServerPostConnectEvent event) {
        if (CloudSync.isRunning() && event.getPlayer().hasPermission(CloudLinkNotice.PERMISSION)) later(event.getPlayer(), 0);
    }
    private static void later(Player player, int retry) {
        ConnectionGuardVelocityPlugin plugin = ConnectionGuardVelocityPlugin.getInstance();
        plugin.getProxyServer().getScheduler().buildTask(plugin, () -> {
            if (!player.isActive() || !player.hasPermission(CloudLinkNotice.PERMISSION)) return;
            if (CloudSync.awaitingLinkState() && retry < 15) { later(player, retry + 1); return; }
            CloudSync.takeJoinNotice(player.getUniqueId(), true, false).ifPresent(notice -> {
                for (ChatLine line : notice.lines()) player.sendMessage(VelocityChat.render(line));
            });
        }).delay(2, TimeUnit.SECONDS).schedule();
    }
}
