package com.github.gerolndnr.connectionguard.velocity;

import net.byteflux.libby.Library;
import net.byteflux.libby.VelocityLibraryManager;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.bootstrap.RuntimeLibraries;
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
import com.google.inject.Injector;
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
                @com.velocitypowered.api.plugin.Dependency(id="banmanager", optional=true),
                @com.velocitypowered.api.plugin.Dependency(id="plan", optional=true)}
)
public class ConnectionGuardVelocityPlugin {
    private final ProxyServer proxyServer;
    private final Logger logger;
    private final Path dataDirectory;
    private final Injector injector;
    private Runnable stopMetrics;
    private volatile boolean librariesReady;
    // Validated config is ready before listeners, using the plugin's relocated YAML runtime.
    private CGVelocityConfig cgVelocityConfig;
    private static ConnectionGuardVelocityPlugin connectionGuardVelocityPlugin;
    private HashMap<String, VpnProvider> vpnProviderMap;
    private VelocityLibraryManager<ConnectionGuardVelocityPlugin> libraryManager;

    @Inject
    public ConnectionGuardVelocityPlugin(ProxyServer proxyServer, Logger logger, @DataDirectory Path dataDirectory, Injector injector) {
        this.proxyServer = proxyServer;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.injector = injector;
        this.vpnProviderMap = new HashMap<>();

        connectionGuardVelocityPlugin = this;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent initializeEvent) {
        Path archive;
        try { archive = RuntimeLibraries.prepare(dataDirectory); }
        catch (RuntimeLibraries.Unavailable unavailable) {
            // Explained in the console, without a stack trace; the proxy runs on without Connection Guard.
            for (String line : unavailable.lines()) logger.error(line);
            return;
        }
        if (archive != null) proxyServer.getPluginManager().addToClasspath(this, archive);
        librariesReady = true;
        try { initializeGuard(initializeEvent); }
        catch (RuntimeException | LinkageError failure) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.STARTUP); throw failure; }
    }
    private void initializeGuard(ProxyInitializeEvent initializeEvent) {
        // 1. Set logger
        ConnectionGuard.setLogger(java.util.logging.Logger.getLogger(logger.getName()));

        com.github.gerolndnr.connectionguard.core.migration.MigrationBootstrap.beforeStart(dataDirectory, logger::warn);

        // Optional database drivers load only when needed.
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
        ConnectionGuard.startTorRefresh();
        ConnectionGuard.startCoverageReporting();
        // Optional dashboard link: background only, never on the login path.
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.setReloadHook(() -> {
            try { getCgVelocityConfig().reloadValidated(); }
            catch (java.io.IOException unreadable) { throw new IllegalArgumentException("config.yml could not be read; active settings preserved."); }
        });
        String pluginVersion = proxyServer.getPluginManager().fromInstance(this)
                .flatMap(container -> container.getDescription().getVersion()).orElse("unknown");
        // Update notices: the signed release list, fetched over connections the proxy already makes; nothing installs on its own.
        com.github.gerolndnr.connectionguard.core.update.Updates.start(new com.github.gerolndnr.connectionguard.core.update.Updates.Platform(
                dataDirectory, path -> getCgVelocityConfig().getConfig().get(path),
                com.github.gerolndnr.connectionguard.core.update.UpdateInstaller.shutdownSwap(proxyServer.getPluginManager().fromInstance(this)
                        .flatMap(container -> container.getDescription().getSource()).orElse(null)),
                pluginVersion, com.github.gerolndnr.connectionguard.core.update.Updates.Role.PROXY, ConnectionGuard.getLogger()));
        // The console's first impression: one block on a new installation, one status line afterwards.
        com.github.gerolndnr.connectionguard.core.startup.StartupConsole.begin(
                com.github.gerolndnr.connectionguard.core.startup.StartupConsole.Facts.of(pluginVersion, !existingInstallation, draft),
                ConnectionGuard.getMessages(), lines -> {
                    for (com.github.gerolndnr.connectionguard.core.startup.ConsoleLine line : lines)
                        proxyServer.getConsoleCommandSource().sendMessage(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(line.legacy()));
                });
        // After the console began: these upgrade notes print once under its status line.
        com.github.gerolndnr.connectionguard.core.config.OperationModeNotice.show(dataDirectory, existingInstallation, draft.settings.observe, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.config.KeylessProviderNotice.show(dataDirectory, existingInstallation, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.config.IntelProviderNotice.show(dataDirectory, existingInstallation, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.start(dataDirectory, path -> getCgVelocityConfig().getConfig().get(path), com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Platform.VELOCITY,
                proxyServer.getVersion().getName() + " " + proxyServer.getVersion().getVersion(), pluginVersion, ConnectionGuard.getLogger());


        // 7. Register velocity listener and commands
        proxyServer.getEventManager().register(this, new ConnectionGuardVelocityListener());
        proxyServer.getEventManager().register(this, new com.github.gerolndnr.connectionguard.velocity.listener.CloudDashboardNoticeListener());
        proxyServer.getEventManager().register(this, new com.github.gerolndnr.connectionguard.velocity.listener.UpdateNoticeListener());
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
            // From 0.7.1 also one cleaned record per login (cloud.contribute-probe-records, on with the network signals).
            com.github.gerolndnr.connectionguard.core.probe.ProbeRecords records = new com.github.gerolndnr.connectionguard.core.probe.ProbeRecords(
                    journal::hash, com.github.gerolndnr.connectionguard.core.cloud.CloudSync::contributesProbeRecords);
            counts.records(records);
            com.github.gerolndnr.connectionguard.core.cloud.CloudSync.attachProbeRecords(records);
            com.github.gerolndnr.connectionguard.core.probe.ConnectionProbes probes = connectionProbes;
            com.github.gerolndnr.connectionguard.core.extensions.DecisionObservers.setExperiment(probes, probes::active);
            connectionProbeListener = new com.github.gerolndnr.connectionguard.velocity.listener.ConnectionProbeListener(this, connectionProbes);
            proxyServer.getEventManager().register(this, connectionProbeListener);
            if (explicit) logger.info("Experimental connection probe on (observe only, gap threshold " + threshold + " ms"
                    + (lines ? ", journal " + journal.directory() : "") + (reverseDns ? ", reverse DNS" : "") + ").");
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
        try { stopMetrics = injector.getInstance(Metrics.Factory.class).make(this, 22913)::shutdown; }
        catch (RuntimeException | LinkageError unavailable) {
            com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(unavailable, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.OTHER);
            logger.warn("bStats initialization failed; connection checks remain active.");
        }
        // After the proxy's own "Done": the block is the last thing an operator sees. Velocity binds its listener after
        // every plugin has initialised and logs "Done" right after (onListenerBound); this task only covers a proxy
        // that never reports a bound listener. A second ready() prints nothing.
        proxyServer.getScheduler().buildTask(this, com.github.gerolndnr.connectionguard.core.startup.StartupConsole::ready)
                .delay(10, java.util.concurrent.TimeUnit.SECONDS).schedule();
    }

    /** How long after the listener is bound the startup block follows, so that it comes after Velocity's "Done". */
    static final long READY_AFTER_BIND_MILLIS = 250;

    @Subscribe
    public void onListenerBound(com.velocitypowered.api.event.proxy.ListenerBoundEvent event) {
        if (!librariesReady || event.getListenerType() != com.velocitypowered.api.network.ListenerType.MINECRAFT) return;
        proxyServer.getScheduler().buildTask(this, com.github.gerolndnr.connectionguard.core.startup.StartupConsole::ready)
                .delay(READY_AFTER_BIND_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS).schedule();
    }

    /** Optional drivers serialize on their own lock, never on a login/config monitor. */
    private synchronized void loadLibrary(Library library) {
        if(libraryManager==null){
            libraryManager=new VelocityLibraryManager<>(logger,dataDirectory,proxyServer.getPluginManager(),this);
            libraryManager.addMavenCentral();
            // A one-time download of a database driver is no news; failures are still logged.
            libraryManager.setLogLevel(net.byteflux.libby.logging.LogLevel.WARN);
        }
        libraryManager.loadLibrary(library);
    }

    @Subscribe
    public void onProxyShutdown(com.velocitypowered.api.event.proxy.ProxyShutdownEvent event) {
        if (!librariesReady) return;
        librariesReady = false;
        com.github.gerolndnr.connectionguard.core.startup.StartupConsole.shutdown();
        if (stopMetrics != null) {
            try { stopMetrics.run(); }
            catch (RuntimeException | LinkageError unavailable) {
            com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(unavailable, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.OTHER); logger.warn("bStats shutdown failed; continuing plugin shutdown."); }
        }
        if (connectionProbeListener != null) connectionProbeListener.close();
        if (connectionProbes != null) connectionProbes.close();
        com.github.gerolndnr.connectionguard.velocity.listener.BanPluginListeners.uninstall();
        ConnectionGuard.shutdown();
        com.github.gerolndnr.connectionguard.core.webhook.CGWebHookHelper.shutdown();
        ConnectionGuard.closeCache();
        // Last: a prepared update replaces this JAR only after everything else has stopped.
        com.github.gerolndnr.connectionguard.core.update.Updates.shutdown();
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
