package com.github.gerolndnr.connectionguard.bungee.listener;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelligence;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;

/**
 * Player Intelligence after an admitted login: returns at once, any staff warning arrives later. Never denies. Whether
 * the account is looked up comes from Connection Guard's own login decision (a verified identity), not from this event.
 */
public final class PlayerIntelligenceListener implements Listener {
    @EventHandler public void joined(PostLoginEvent event) {
        ProxiedPlayer player = event.getPlayer();
        PlayerIntelligence.joined(player.getUniqueId(), player.getName());
    }
    public static void install(ProxyServer proxy) {
        PlayerIntelligence.setNotifier((text, permission) -> {
            String message = ChatColor.translateAlternateColorCodes('&', text);
            for (ProxiedPlayer player : proxy.getPlayers()) if (player.hasPermission(permission)) player.sendMessage(TextComponent.fromLegacyText(message));
        });
    }
}
