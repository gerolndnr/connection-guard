package com.github.gerolndnr.connectionguard.spigot.listener;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.github.gerolndnr.connectionguard.core.player.connectors.AdvancedBanConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.BanManagerConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.LiteBansConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.PlanConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.Reflect;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Read-only listeners for the punishments of LiteBans, AdvancedBan and BanManager, for Player Intelligence. Registered
 * by class name at MONITOR, only for plugins that are installed; nothing of them is compiled in or bundled. They never
 * cancel, change or delay the other plugin's events, and collect nothing while contributions are off. Plan Player
 * Analytics, when installed, gives this server's own playtime ({@link PlanConnector}).
 */
public final class BanPluginListeners implements Listener {
    private BanPluginListeners() { }

    public static void install(Plugin guard, Logger log) {
        PluginManager plugins = guard.getServer().getPluginManager();
        BanPluginListeners listener = new BanPluginListeners();
        Plugin liteBans = plugins.getPlugin("LiteBans");
        if (liteBans != null) LiteBansConnector.startSoon(liteBans.getClass().getClassLoader());
        Plugin plan = plugins.getPlugin("Plan");
        if (plan != null) PlanConnector.startSoon(plan.getClass().getClassLoader(), false);
        Plugin advancedBan = plugins.getPlugin("AdvancedBan");
        if (advancedBan != null) {
            ClassLoader loader = advancedBan.getClass().getClassLoader();
            boolean on = on(guard, listener, loader, "me.leoko.advancedban.bukkit.event.PunishmentEvent",
                    event -> AdvancedBanConnector.punished(Reflect.call(event, "getPunishment")));
            on &= on(guard, listener, loader, "me.leoko.advancedban.bukkit.event.RevokePunishmentEvent",
                    event -> AdvancedBanConnector.revoked(Reflect.call(event, "getPunishment"), System.currentTimeMillis()));
            connected(AdvancedBanConnector.SOURCE, on, log);
        }
        Plugin banManager = plugins.getPlugin("BanManager");
        if (banManager != null) {
            ClassLoader loader = banManager.getClass().getClassLoader();
            boolean on = true;
            for (String[] e : BanManagerConnector.ISSUED)
                on &= on(guard, listener, loader, "me.confuser.banmanager.bukkit.api.events." + e[0], event -> BanManagerConnector.issued(event, e[1], e[2]));
            for (String[] e : BanManagerConnector.REVOKED)
                on &= on(guard, listener, loader, "me.confuser.banmanager.bukkit.api.events." + e[0],
                        event -> BanManagerConnector.revoked(event, e[1], e[2], System.currentTimeMillis()));
            connected(BanManagerConnector.SOURCE, on, log);
        }
    }

    public static void uninstall() { LiteBansConnector.stop(); PlanConnector.stop(); }

    private static void connected(String source, boolean on, Logger log) {
        if (on) PlayerIntelUploads.connected(source);
        else log.warning("Connection Guard: " + source + " is installed, but its punishment events were not found; Player Intelligence does not read them.");
    }

    @SuppressWarnings("unchecked")
    private static boolean on(Plugin guard, Listener listener, ClassLoader loader, String className, Consumer<Object> handler) {
        final Class<? extends Event> type;
        try {
            Class<?> found = Class.forName(className, false, loader);
            if (!Event.class.isAssignableFrom(found)) return false;
            type = (Class<? extends Event>) found;
        } catch (ClassNotFoundException | LinkageError absent) { return false; }
        try {
            // Bukkit hands an executor every event of the class's handler list (BanManager shares one for all its events).
            guard.getServer().getPluginManager().registerEvent(type, listener, EventPriority.MONITOR, (ignored, event) -> {
                if (!type.isInstance(event)) return;
                try { handler.accept(event); } catch (RuntimeException | LinkageError failure) { /* never disturb the ban plugin */ }
            }, guard, true);
            return true;
        } catch (RuntimeException | LinkageError unavailable) { return false; }
    }
}
