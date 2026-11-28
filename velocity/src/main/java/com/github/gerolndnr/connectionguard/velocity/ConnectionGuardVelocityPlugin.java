package com.github.gerolndnr.connectionguard.velocity;

import net.byteflux.libby.Library;
import net.byteflux.libby.VelocityLibraryManager;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.config.GuardSettings;
import com.github.gerolndnr.connectionguard.core.config.ProviderConfiguration;
import com.github.gerolndnr.connectionguard.core.cache.NoCacheProvider;
import com.github.gerolndnr.connectionguard.core.cache.RedisCacheProvider;
import com.github.gerolndnr.connectionguard.core.cache.ResilientRedisCacheProvider;
import com.github.gerolndnr.connectionguard.core.cache.MemoryCacheProvider;
import com.github.gerolndnr.connectionguard.core.cache.SQLiteCacheProvider;
import com.github.gerolndnr.connectionguard.core.geo.IpApiGeoProvider;
import com.github.gerolndnr.connectionguard.core.geo.ProxyCheckGeoProvider;
import com.github.gerolndnr.connectionguard.core.vpn.*;
import com.github.gerolndnr.connectionguard.core.vpn.custom.CustomVpnProvider;
import com.github.gerolndnr.connectionguard.velocity.commands.ConnectionGuardVelocityCommand;
import com.github.gerolndnr.connectionguard.velocity.listener.ConnectionGuardVelocityListener;
import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;
import org.bstats.velocity.Metrics;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;

@Plugin(
        id="connection-guard",
        name="Connection Guard",
        version=BuildVersion.VERSION,
        url="https://connectionguard.net",
        authors = {"gerolndnr"},
        dependencies = {@com.velocitypowered.api.plugin.Dependency(id="floodgate", optional=true),
                @com.velocitypowered.api.plugin.Dependency(id="litebans", optional=true),
                @com.velocitypowered.api.plugin.Dependency(id="banmanager", optional=true)}
)
public class ConnectionGuardVelocityPlugin {
    private final ProxyServer proxyServer;
    private final Logger logger;
    private final Path dataDirectory;
    private final Metrics.Factory metricsFactory;
    private Metrics metrics;
    // Validated config is ready before listeners; its YAML runtime is bundled and isolated.
    private CGVelocityConfig cgVelocityConfig;
    private static ConnectionGuardVelocityPlugin connectionGuardVelocityPlugin;
    private HashMap<String, VpnProvider> vpnProviderMap;
    private VelocityLibraryManager<ConnectionGuardVelocityPlugin> libraryManager;

    @Inject
    public ConnectionGuardVelocityPlugin(ProxyServer proxyServer, Logger logger, @DataDirectory Path dataDirectory, Metrics.Factory metricsFactory) {
        this.proxyServer = proxyServer;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.metricsFactory = metricsFactory;
        this.vpnProviderMap = new HashMap<>();

        connectionGuardVelocityPlugin = this;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent initializeEvent) {
        try { initializeGuard(initializeEvent); }
        catch (RuntimeException | LinkageError failure) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.STARTUP); throw failure; }
    }
    private void initializeGuard(ProxyInitializeEvent initializeEvent) {
        // 1. Set logger
        ConnectionGuard.setLogger(java.util.logging.Logger.getLogger(logger.getName()));

        com.github.gerolndnr.connectionguard.core.migration.MigrationBootstrap.beforeStart(dataDirectory, logger::warn);

        // Config's YAML dependency is bundled; optional database drivers load only when needed.
        com.github.gerolndnr.connectionguard.core.migration.MigrationDatabases.setLoader(id -> {
            if (id.equals("h2")) loadLibrary(Library.builder().groupId("com.h2database").artifactId("h2").version("2.4.240").build());
            else if (id.equals("sqlite")) loadLibrary(Library.builder().groupId("org.xerial").artifactId("sqlite-jdbc").version("3.46.0.0").build());
            else throw new IllegalArgumentException("Unknown migration driver.");
        });

        // 3. Create and load configs
        boolean existingInstallation = java.nio.file.Files.exists(dataDirectory.resolve("config.yml"));
        cgVelocityConfig = new CGVelocityConfig(dataDirectory);
        cgVelocityConfig.load();
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.prepareErrorReports(dataDirectory, path -> getCgVelocityConfig().getConfig().get(path));

        // 4. Register specified cache provider
        switch (cgVelocityConfig.getConfig().getString("provider.cache.type").toLowerCase()) {
            case "sqlite":
                ConnectionGuard.setCacheProvider(new com.github.gerolndnr.connectionguard.core.cache.StartingCacheProvider(() -> {
                    loadLibrary(Library.builder().groupId("org.xerial").artifactId("sqlite-jdbc").version("3.46.0.0").build());
                    return new com.github.gerolndnr.connectionguard.core.cache.TieredCacheProvider(new SQLiteCacheProvider(new File(dataDirectory.toFile(), "cache.db").getAbsolutePath()));
                }));
                break;
            case "redis":
                final String redisHost=cgVelocityConfig.getConfig().getString("provider.cache.redis.hostname");
                final int redisPort=cgVelocityConfig.getConfig().getInt("provider.cache.redis.port");
                final String redisUser=cgVelocityConfig.getConfig().getString("provider.cache.redis.username");
                final String redisPassword=cgVelocityConfig.getConfig().getString("provider.cache.redis.password");
                final boolean redisTls=GuardSettings.bool(path -> getCgVelocityConfig().getConfig().get(path), "provider.cache.redis.tls", false);
                ConnectionGuard.setCacheProvider(new com.github.gerolndnr.connectionguard.core.cache.StartingCacheProvider(() -> {
                    loadLibrary(Library.builder().groupId("redis.clients").artifactId("jedis").version("5.0.0").build());
                    return new ResilientRedisCacheProvider(new RedisCacheProvider(redisHost,redisPort,redisUser,redisPassword,redisTls));
                }));
                break;
            case "memory":
                ConnectionGuard.setCacheProvider(new MemoryCacheProvider());
                break;
            case "disabled":
                ConnectionGuard.setCacheProvider(new NoCacheProvider());
                break;
            default:
                logger.error("The specified cache provider is invalid. Please use SQLite,Redis or disable the cache.");
                return;
        }

        ProviderConfiguration draft = ProviderConfiguration.forStartup(path -> getCgVelocityConfig().getConfig().get(path), getCgVelocityConfig().getConfig().getSection("provider.vpn").getKeys().stream().map(Object::toString).collect(java.util.stream.Collectors.toList()), dataDirectory, cgVelocityConfig.getMessages());
        ConnectionGuard.applyProviders(draft);
        ConnectionGuard.initializeCache();
        ConnectionGuard.initializeRules(dataDirectory);
        com.github.gerolndnr.connectionguard.core.config.OperationModeNotice.show(dataDirectory, existingInstallation, draft.settings.observe, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.config.KeylessProviderNotice.show(dataDirectory, existingInstallation, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.config.IntelProviderNotice.show(dataDirectory, existingInstallation, ConnectionGuard.getLogger());
        ConnectionGuard.startTorRefresh();
        ConnectionGuard.startCoverageReporting();
        // Optional dashboard link: background only, never on the login path.
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.setReloadHook(() -> {
            try { getCgVelocityConfig().reloadValidated(); }
            catch (java.io.IOException unreadable) { throw new IllegalArgumentException("config.yml could not be read; active settings preserved."); }
        });
        String pluginVersion = proxyServer.getPluginManager().fromInstance(this)
                .flatMap(container -> container.getDescription().getVersion()).orElse("unknown");
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.setNoticeConsole(notice -> {
            if (!com.github.gerolndnr.connectionguard.core.cloud.CloudSync.noticeCurrent(notice)) return;
            java.util.List<String> lines = notice.consoleLines();
            for (int i = 0; i < lines.size(); i++) {
                net.kyori.adventure.text.Component line = net.kyori.adventure.text.Component.text(lines.get(i),
                        i == 1 ? net.kyori.adventure.text.format.NamedTextColor.AQUA : i == 3 || i == 4 ? net.kyori.adventure.text.format.NamedTextColor.GREEN : net.kyori.adventure.text.format.NamedTextColor.GRAY);
                if (i == 1 || i == 3) line = line.decorate(net.kyori.adventure.text.format.TextDecoration.BOLD);
                if (i == 4) line = line.decorate(net.kyori.adventure.text.format.TextDecoration.UNDERLINED);
                proxyServer.getConsoleCommandSource().sendMessage(line);
            }
        });
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.start(dataDirectory, path -> getCgVelocityConfig().getConfig().get(path), com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Platform.VELOCITY,
                proxyServer.getVersion().getName() + " " + proxyServer.getVersion().getVersion(), pluginVersion, ConnectionGuard.getLogger());


        // 7. Register velocity listener and commands
        proxyServer.getEventManager().register(this, new ConnectionGuardVelocityListener());
        proxyServer.getEventManager().register(this, new com.github.gerolndnr.connectionguard.velocity.listener.CloudDashboardNoticeListener());
        // Observe-only connection probe. Switched on in the config it always runs, optionally with a local journal; otherwise
        // it runs only while this server contributes to Connection Guard Intel (linked, cloud.contribute-signals) and then
        // sends counts with the network signals. Unlinked servers (and the benchmark) pay nothing for it.
        {
            boolean explicit = Boolean.TRUE.equals(getCgVelocityConfig().getConfig().getBoolean("experimental.connection-probe.enabled", false));
            long threshold = getCgVelocityConfig().getConfig().getLong("experimental.connection-probe.gap-threshold-ms", 40L);
            boolean reverseDns = explicit && Boolean.TRUE.equals(getCgVelocityConfig().getConfig().getBoolean("experimental.connection-probe.reverse-dns", false));
            boolean lines = explicit && Boolean.TRUE.equals(getCgVelocityConfig().getConfig().getBoolean("experimental.connection-probe.journal", true));
            com.github.gerolndnr.connectionguard.core.probe.ProbeJournal journal =
                    new com.github.gerolndnr.connectionguard.core.probe.ProbeJournal(dataDirectory.resolve("experiments"), logger::warn, lines);
            com.github.gerolndnr.connectionguard.core.probe.ProbeCounts counts = new com.github.gerolndnr.connectionguard.core.probe.ProbeCounts();
            connectionProbes = new com.github.gerolndnr.connectionguard.core.probe.ConnectionProbes(threshold, line -> { if (explicit) logger.info(line); },
                    journal, reverseDns, explicit, counts, com.github.gerolndnr.connectionguard.core.cloud.CloudSync::contributesSignals);
            com.github.gerolndnr.connectionguard.core.cloud.CloudSync.attachProbeCounts(counts);
            // Asks Mojang once more per login, with the player's address, whether the join came from the same network.
            boolean sessionCheck = !Boolean.FALSE.equals(getCgVelocityConfig().getConfig().getBoolean("experimental.connection-probe.session-check", true));
            if (sessionCheck) connectionProbes.attach(new com.github.gerolndnr.connectionguard.core.probe.SessionCheck(
                    com.github.gerolndnr.connectionguard.core.probe.SessionCheck.proxyUrl(), "ConnectionGuard/" + pluginVersion + " (connection probe)",
                    com.github.gerolndnr.connectionguard.core.cloud.CloudSync::probeSessionShare));
            com.github.gerolndnr.connectionguard.core.probe.ConnectionProbes probes = connectionProbes;
            com.github.gerolndnr.connectionguard.core.extensions.DecisionObservers.setExperiment(probes, probes::active);
            connectionProbeListener = new com.github.gerolndnr.connectionguard.velocity.listener.ConnectionProbeListener(this, connectionProbes);
            proxyServer.getEventManager().register(this, connectionProbeListener);
            if (explicit) logger.info("Experimental connection probe on (observe only, gap threshold " + threshold + " ms"
                    + (lines ? ", journal " + journal.directory() : "") + (reverseDns ? ", reverse DNS" : "") + (sessionCheck ? ", session check" : "") + ").");
        }
        com.github.gerolndnr.connectionguard.velocity.listener.PlayerIntelligenceListener.install(proxyServer);
        proxyServer.getEventManager().register(this, new com.github.gerolndnr.connectionguard.velocity.listener.PlayerIntelligenceListener());
        com.github.gerolndnr.connectionguard.velocity.listener.BanPluginListeners.install(this, proxyServer, logger);

        CommandMeta commandMeta = proxyServer.getCommandManager().metaBuilder("connectionguard")
                .aliases("cg")
                .plugin(this)
                .build();
        SimpleCommand simpleCommand = new ConnectionGuardVelocityCommand();
        proxyServer.getCommandManager().register(commandMeta, simpleCommand);
        // Platform-standard bStats opt-out applies; no player identities or custom data are added.
        try { metrics = metricsFactory.make(this, 22913); }
        catch (RuntimeException | LinkageError unavailable) {
            com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(unavailable, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.OTHER);
            logger.warn("bStats initialization failed; connection checks remain active.");
        }
    }

    /** Optional drivers serialize on their own lock, never on a login/config monitor. */
    private synchronized void loadLibrary(Library library) {
        if(libraryManager==null){
            libraryManager=new VelocityLibraryManager<>(logger,dataDirectory,proxyServer.getPluginManager(),this);
            libraryManager.addMavenCentral();
        }
        libraryManager.loadLibrary(library);
    }

    @Subscribe
    public void onProxyShutdown(com.velocitypowered.api.event.proxy.ProxyShutdownEvent event) {
        if (metrics != null) {
            try { metrics.shutdown(); }
            catch (RuntimeException | LinkageError unavailable) {
            com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(unavailable, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.OTHER); logger.warn("bStats shutdown failed; continuing plugin shutdown."); }
        }
        if (connectionProbeListener != null) connectionProbeListener.close();
        if (connectionProbes != null) connectionProbes.close();
        com.github.gerolndnr.connectionguard.velocity.listener.BanPluginListeners.uninstall();
        ConnectionGuard.shutdown();
        com.github.gerolndnr.connectionguard.core.webhook.CGWebHookHelper.shutdown();
        ConnectionGuard.closeCache();
    }

    public Logger getLogger() {
        return logger;
    }

    public CGVelocityConfig getCgVelocityConfig() {
        return cgVelocityConfig;
    }

    public ProxyServer getProxyServer() {
        return proxyServer;
    }

    private volatile com.github.gerolndnr.connectionguard.core.probe.ConnectionProbes connectionProbes;
    private volatile com.github.gerolndnr.connectionguard.velocity.listener.ConnectionProbeListener connectionProbeListener;
    public com.github.gerolndnr.connectionguard.core.probe.ConnectionProbes getConnectionProbes() { return connectionProbes; }
    public static ConnectionGuardVelocityPlugin getInstance() {
        return connectionGuardVelocityPlugin;
    }
}
