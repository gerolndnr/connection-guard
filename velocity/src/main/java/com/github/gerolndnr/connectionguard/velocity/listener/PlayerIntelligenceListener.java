package com.github.gerolndnr.connectionguard.velocity.listener;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelligence;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/**
 * Player Intelligence after an admitted login: returns at once, any staff warning arrives later. Never denies. Whether
 * the account is looked up comes from Connection Guard's own login decision (a verified identity), not from this event.
 */
public final class PlayerIntelligenceListener {
    @Subscribe public void joined(PostLoginEvent event) {
        Player player = event.getPlayer();
        PlayerIntelligence.joined(player.getUniqueId(), player.getUsername());
    }
    public static void install(ProxyServer proxy) {
        PlayerIntelligence.setNotifier((text, permission) -> {
            Component message = LegacyComponentSerializer.legacyAmpersand().deserialize(text);
            for (Player player : proxy.getAllPlayers()) if (player.hasPermission(permission)) player.sendMessage(message);
        });
    }
}
