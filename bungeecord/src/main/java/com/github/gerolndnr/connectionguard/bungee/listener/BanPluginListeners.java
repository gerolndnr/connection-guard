package com.github.gerolndnr.connectionguard.bungee.listener;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.github.gerolndnr.connectionguard.core.player.connectors.AdvancedBanConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.BanManagerConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.LiteBansConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.PlanConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.Reflect;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;

import java.util.logging.Logger;

/**
 * Read-only listeners for the punishments of LiteBans, AdvancedBan and BanManager on BungeeCord, for Player
 * Intelligence. BungeeCord binds a handler by its parameter type, so these are compiled against stand-ins carrying
 * only the event class names; they are registered only for plugins that are installed, and nothing of them is
 * bundled. Handlers run last, never cancel or change the event, and collect nothing while contributions are off. Plan
 * Player Analytics on the proxy, when installed, gives the network's playtime ({@link PlanConnector}).
 */
public final class BanPluginListeners {
    private BanPluginListeners() { }

    public static void install(Plugin guard, Logger log) {
        net.md_5.bungee.api.plugin.PluginManager plugins = guard.getProxy().getPluginManager();
        Plugin liteBans = plugins.getPlugin("LiteBans");
        if (liteBans != null) LiteBansConnector.startSoon(liteBans.getClass().getClassLoader());
        Plugin plan = plugins.getPlugin("Plan");
        if (plan != null) PlanConnector.startSoon(plan.getClass().getClassLoader(), true);
        register(guard, log, "AdvancedBan", AdvancedBanConnector.SOURCE, "me.leoko.advancedban.bungee.event.PunishmentEvent", AdvancedBan::new);
        register(guard, log, "BanManager", BanManagerConnector.SOURCE, "me.confuser.banmanager.bungee.api.events.PlayerBannedEvent", BanManager::new);
    }

    public static void uninstall() { LiteBansConnector.stop(); PlanConnector.stop(); }

    private static void register(Plugin guard, Logger log, String plugin, String source, String probe, java.util.function.Supplier<Listener> listener) {
        Plugin installed = guard.getProxy().getPluginManager().getPlugin(plugin);
        if (installed == null) return;
        try {
            Class.forName(probe, false, installed.getClass().getClassLoader());
            guard.getProxy().getPluginManager().registerListener(guard, listener.get());
            PlayerIntelUploads.connected(source);
        } catch (ClassNotFoundException | RuntimeException | LinkageError absent) {
            log.warning("Connection Guard: " + plugin + " is installed, but its punishment events were not found; Player Intelligence does not read them.");
        }
    }

    private static boolean cancelled(Object event) { return Reflect.flag(event, "isCancelled"); }

    public static final class AdvancedBan implements Listener {
        @EventHandler(priority = EventPriority.HIGHEST) public void punished(me.leoko.advancedban.bungee.event.PunishmentEvent event) {
            try { AdvancedBanConnector.punished(Reflect.call(event, "getPunishment")); } catch (RuntimeException | LinkageError ignored) { /* never disturb AdvancedBan */ }
        }
        @EventHandler(priority = EventPriority.HIGHEST) public void revoked(me.leoko.advancedban.bungee.event.RevokePunishmentEvent event) {
            try { AdvancedBanConnector.revoked(Reflect.call(event, "getPunishment"), System.currentTimeMillis()); } catch (RuntimeException | LinkageError ignored) { /* never disturb AdvancedBan */ }
        }
    }

    public static final class BanManager implements Listener {
        private static void issued(Object event, int i) {
            String[] e = BanManagerConnector.ISSUED[i];
            try { BanManagerConnector.issued(event, e[1], e[2]); } catch (RuntimeException | LinkageError ignored) { /* never disturb BanManager */ }
        }
        private static void revoked(Object event, int i) {
            String[] e = BanManagerConnector.REVOKED[i];
            try { if (!cancelled(event)) BanManagerConnector.revoked(event, e[1], e[2], System.currentTimeMillis()); }
            catch (RuntimeException | LinkageError ignored) { /* never disturb BanManager */ }
        }
        @EventHandler(priority = EventPriority.HIGHEST) public void banned(me.confuser.banmanager.bungee.api.events.PlayerBannedEvent event) { issued(event, 0); }
        @EventHandler(priority = EventPriority.HIGHEST) public void muted(me.confuser.banmanager.bungee.api.events.PlayerMutedEvent event) { issued(event, 1); }
        @EventHandler(priority = EventPriority.HIGHEST) public void warned(me.confuser.banmanager.bungee.api.events.PlayerWarnedEvent event) { issued(event, 2); }
        @EventHandler(priority = EventPriority.HIGHEST) public void kicked(me.confuser.banmanager.bungee.api.events.PlayerKickedEvent event) { issued(event, 3); }
        @EventHandler(priority = EventPriority.HIGHEST) public void unbanned(me.confuser.banmanager.bungee.api.events.PlayerUnbanEvent event) { revoked(event, 0); }
        @EventHandler(priority = EventPriority.HIGHEST) public void unmuted(me.confuser.banmanager.bungee.api.events.PlayerUnmuteEvent event) { revoked(event, 1); }
    }
}
