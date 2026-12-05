package com.github.gerolndnr.connectionguard.bungee.listener;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelligence;
import com.github.gerolndnr.connectionguard.core.player.connectors.ProfileTextures;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;

/**
 * Player Intelligence after an admitted login: returns at once, any staff warning arrives later. Never denies. Whether
 * the account is looked up or its login contributed comes from Connection Guard's own login decision (a verified
 * identity), not from this event.
 */
public final class PlayerIntelligenceListener implements Listener {
    @EventHandler public void joined(PostLoginEvent event) {
        ProxiedPlayer player = event.getPlayer();
        PlayerIntelligence.joined(player.getUniqueId(), player.getName());
        if (PlayerIntelUploads.collecting("login_observation"))
            PlayerIntelUploads.joined(player.getUniqueId(), player.getName(), textures(player));
    }

    /** The login profile BungeeCord received from Mojang (InitialHandler#getLoginProfile); none in offline mode. */
    static PlayerIntelUploads.Textures textures(ProxiedPlayer player) {
        Object profile = ProfileTextures.call(player.getPendingConnection(), "getLoginProfile");
        return ProfileTextures.of(ProfileTextures.call(profile, "getProperties"));
    }

    public static void install(ProxyServer proxy) {
        PlayerIntelligence.setNotifier((text, permission) -> {
            String message = com.github.gerolndnr.connectionguard.core.messages.Lines.legacy(text);
            for (ProxiedPlayer player : proxy.getPlayers())
                if (player.hasPermission(permission)) player.sendMessage(com.github.gerolndnr.connectionguard.bungee.BungeeChat.legacy(message, player.getPendingConnection().getVersion()));
        });
    }
}
