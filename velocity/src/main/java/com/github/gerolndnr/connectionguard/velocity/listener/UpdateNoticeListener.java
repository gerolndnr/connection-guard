package com.github.gerolndnr.connectionguard.velocity.listener;

import com.github.gerolndnr.connectionguard.core.update.Updates;
import com.github.gerolndnr.connectionguard.velocity.ConnectionGuardVelocityPlugin;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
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
                player.sendMessage(Component.text("[Connection Guard] ", NamedTextColor.AQUA)
                        .append(Component.text(notice.text, notice.urgent ? NamedTextColor.YELLOW : NamedTextColor.WHITE)));
                Component buttons = button(notice.notes, notice.notesHover, "/cg update");
                if (player.hasPermission(Updates.PERMISSION_COMMAND))
                    buttons = buttons.append(Component.text("  ")).append(button(notice.install, notice.installHover, "/cg update install"));
                player.sendMessage(buttons);
            });
        }).delay(3, TimeUnit.SECONDS).schedule();
    }

    private static Component button(String label, String hover, String command) {
        return Component.text("[ " + label + " ]", NamedTextColor.AQUA, TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand(command)).hoverEvent(HoverEvent.showText(Component.text(hover)));
    }
}
