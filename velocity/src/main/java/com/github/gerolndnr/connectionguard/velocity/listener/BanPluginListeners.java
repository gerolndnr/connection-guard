package com.github.gerolndnr.connectionguard.velocity.listener;

import com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads;
import com.github.gerolndnr.connectionguard.core.player.connectors.BanManagerConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.LiteBansConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.PlanConnector;
import com.github.gerolndnr.connectionguard.core.player.connectors.Reflect;
import com.velocitypowered.api.event.EventHandler;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.plugin.PluginContainer;
import com.velocitypowered.api.proxy.ProxyServer;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Read-only listeners for the punishments of LiteBans and BanManager on Velocity, for Player Intelligence. Registered
 * by class name at PostOrder.LAST, only for plugins that are installed; nothing of them is compiled in or bundled.
 * AdvancedBan has no Velocity version; LibertyBans is read by its separately licensed addon. Plan Player Analytics on the
 * proxy, when installed, gives the network's playtime ({@link PlanConnector}).
 */
public final class BanPluginListeners {
    private BanPluginListeners() { }

    public static void install(Object guard, ProxyServer proxy, org.slf4j.Logger log) {
        loader(proxy, "litebans").ifPresent(LiteBansConnector::startSoon);
        loader(proxy, "plan").ifPresent(plan -> PlanConnector.startSoon(plan, true));
        Optional<ClassLoader> banManager = loader(proxy, "banmanager");
        if (banManager.isPresent()) {
            boolean on = true;
            for (String[] e : BanManagerConnector.ISSUED)
                on &= on(guard, proxy, banManager.get(), "me.confuser.banmanager.velocity.api.events." + e[0], event -> BanManagerConnector.issued(event, e[1], e[2]));
            for (String[] e : BanManagerConnector.REVOKED)
                on &= on(guard, proxy, banManager.get(), "me.confuser.banmanager.velocity.api.events." + e[0], event -> {
                    // Unban and unmute are resulted events BanManager applies only when nobody denied them.
                    if (!Boolean.FALSE.equals(Reflect.call(Reflect.call(event, "getResult"), "isAllowed")))
                        BanManagerConnector.revoked(event, e[1], e[2], System.currentTimeMillis());
                });
            if (on) PlayerIntelUploads.connected(BanManagerConnector.SOURCE);
            else log.warn("Connection Guard: BanManager is installed, but its punishment events were not found; Player Intelligence does not read them.");
        }
    }

    public static void uninstall() { LiteBansConnector.stop(); PlanConnector.stop(); }

    private static Optional<ClassLoader> loader(ProxyServer proxy, String id) {
        return proxy.getPluginManager().getPlugin(id).flatMap(PluginContainer::getInstance).map(instance -> instance.getClass().getClassLoader());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean on(Object guard, ProxyServer proxy, ClassLoader loader, String className, Consumer<Object> handler) {
        final Class<Object> type;
        try { type = (Class<Object>) Class.forName(className, false, loader); }
        catch (ClassNotFoundException | LinkageError absent) { return false; }
        try {
            EventHandler<Object> read = event -> {
                try { handler.accept(event); } catch (RuntimeException | LinkageError failure) { /* never disturb the ban plugin */ }
            };
            proxy.getEventManager().register(guard, type, PostOrder.LAST, read);
            return true;
        } catch (RuntimeException | LinkageError unavailable) { return false; }
    }
}
