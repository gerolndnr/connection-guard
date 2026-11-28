package com.github.gerolndnr.connectionguard.spigot.listener;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.github.gerolndnr.connectionguard.core.player.PlayerIntelligence;
import com.github.gerolndnr.connectionguard.core.player.connectors.ProfileTextures;
import com.github.gerolndnr.connectionguard.spigot.PlatformTasks;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.ArrayList;

/**
 * Player Intelligence once the player has joined: returns at once, any staff warning arrives later. Never denies.
 * Whether the account is looked up or its login contributed at all comes from Connection Guard's own login decision
 * (a verified identity, e.g. online mode or verified proxy forwarding), not from this event.
 */
public final class PlayerIntelligenceListener implements Listener {
    @EventHandler(priority = EventPriority.MONITOR) public void joined(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PlayerIntelligence.joined(player.getUniqueId(), player.getName());
        if (PlayerIntelUploads.collecting("login_observation"))
            PlayerIntelUploads.joined(player.getUniqueId(), player.getName(), textures(player));
    }

    /** Paper's profile API first, then the game profile Spigot keeps; without either, the login is sent without textures. */
    static PlayerIntelUploads.Textures textures(Player player) {
        PlayerIntelUploads.Textures found = ProfileTextures.of(ProfileTextures.call(ProfileTextures.call(player, "getPlayerProfile"), "getProperties"));
        return found != null ? found : ProfileTextures.of(ProfileTextures.call(ProfileTextures.call(player, "getProfile"), "getProperties"));
    }

    public static void install(PlatformTasks tasks) {
        PlayerIntelligence.setNotifier((text, permission) -> {
            String message = ChatColor.translateAlternateColorCodes('&', text);
            tasks.global(() -> {
                for (Player player : new ArrayList<>(Bukkit.getOnlinePlayers()))
                    tasks.entity(player, () -> { if (player.hasPermission(permission)) player.sendMessage(message); });
            });
        });
    }
}
