package com.github.gerolndnr.connectionguard.bungee.listener;

import com.github.gerolndnr.connectionguard.bungee.BungeeChat;
import com.github.gerolndnr.connectionguard.bungee.ConnectionGuardBungeePlugin;
import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import com.github.gerolndnr.connectionguard.core.update.Updates;
import net.md_5.bungee.api.ProxyServer;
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
                for (ChatLine line : notice.lines(player.hasPermission(Updates.PERMISSION_COMMAND)))
                    player.sendMessage(BungeeChat.render(line, player.getPendingConnection().getVersion()));
            });
        }, 3, TimeUnit.SECONDS);
    }
}
