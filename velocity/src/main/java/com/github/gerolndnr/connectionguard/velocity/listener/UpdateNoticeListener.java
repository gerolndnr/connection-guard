package com.github.gerolndnr.connectionguard.velocity.listener;

import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import com.github.gerolndnr.connectionguard.core.update.Updates;
import com.github.gerolndnr.connectionguard.velocity.ConnectionGuardVelocityPlugin;
import com.github.gerolndnr.connectionguard.velocity.VelocityChat;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.proxy.Player;
import java.util.concurrent.TimeUnit;

/** Tells staff about a new release a few seconds after login; never on the login path, at most once per version. */
public final class UpdateNoticeListener {
    @Subscribe public void joined(PostLoginEvent event) {
        Player player = event.getPlayer();
        if (!player.hasPermission(Updates.PERMISSION_NOTIFY)) return;
        ConnectionGuardVelocityPlugin plugin = ConnectionGuardVelocityPlugin.getInstance();
        plugin.getProxyServer().getScheduler().buildTask(plugin, () -> {
            if (!player.isActive() || !player.hasPermission(Updates.PERMISSION_NOTIFY)) return;
            Updates.takeStaffNotice(player.getUniqueId()).ifPresent(notice -> {
                for (ChatLine line : notice.lines(player.hasPermission(Updates.PERMISSION_COMMAND))) player.sendMessage(VelocityChat.render(line));
            });
        }).delay(3, TimeUnit.SECONDS).schedule();
    }
}
