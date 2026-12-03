package com.github.gerolndnr.connectionguard.bungee;

import net.byteflux.libby.BungeeLibraryManager;
import net.byteflux.libby.Library;
import com.github.gerolndnr.connectionguard.bungee.commands.ConnectionGuardBungeeCommand;
import com.github.gerolndnr.connectionguard.bungee.listener.ConnectionGuardBungeeListener;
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
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.ConfigurationProvider;
import net.md_5.bungee.config.YamlConfiguration;
import org.bstats.bungeecord.Metrics;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;

public class ConnectionGuardBungeePlugin extends Plugin {
    private static ConnectionGuardBungeePlugin connectionGuardBungeePlugin;
    private File configFile;
    private File languageFile;
    private volatile Configuration config;
    private volatile Configuration languageConfig;

    private HashMap<String, VpnProvider> vpnProviderMap;
    private boolean librariesReady;

    @Override
    public void onEnable() {
        Path archive;
        try { archive = RuntimeLibraries.prepare(getDataFolder().toPath()); }
        catch (RuntimeLibraries.Unavailable unavailable) {
            // Explained in the console, without a stack trace; the server runs on without Connection Guard.
            for (String line : unavailable.lines()) getLogger().severe(line);
            return;
        }
        PluginLibraries libraries = new PluginLibraries(this);
        if (archive != null) libraries.append(archive);
        librariesReady = true;
        try { enableGuard(libraries); }
        catch (RuntimeException | LinkageError failure) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.STARTUP); throw failure; }
    }
    private void enableGuard(BungeeLibraryManager libraryManager) {
        connectionGuardBungeePlugin = this;
        vpnProviderMap = new HashMap<>();

        // 1. Set logger
        ConnectionGuard.setLogger(getLogger());

        com.github.gerolndnr.connectionguard.core.migration.MigrationBootstrap.beforeStart(getDataFolder().toPath(), getLogger()::warning);

        // 2. Copy and load configs
        File translationFolder = getDataFolder().toPath().resolve("translation").toFile();
        if (!translationFolder.exists()) {
            translationFolder.mkdirs();
        }
        boolean existingInstallation = java.nio.file.Files.exists(getDataFolder().toPath().resolve("config.yml"));
        configFile = new File(getDataFolder(), "config.yml");
        if (!configFile.exists()) {
            try {
                InputStream in = ConnectionGuardBungeePlugin.class.getResourceAsStream("/config.yml");
                Files.copy(in, configFile.toPath());
            } catch (IOException e) {
                getLogger().info("Connection Guard | " + e.getMessage());
                return;
            }
        }
        try {
            config = ConfigurationProvider.getProvider(YamlConfiguration.class).load(configFile);
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.prepareErrorReports(getDataFolder().toPath(), path -> getConfig().get(path, null));
            com.github.gerolndnr.connectionguard.core.cloud.CloudManagedConfig.overlay(getDataFolder().toPath(), config::set);
        } catch (IOException e) {
            getLogger().info("Connection Guard | " + e.getMessage());
        }

        com.github.gerolndnr.connectionguard.core.messages.LanguageFiles.Loaded<Configuration> selectedMessages = loadMessages(config.get("message-language", null));
        languageFile = selectedMessages.file.toFile();
        languageConfig = selectedMessages.document;

        // A one-time download of a database driver is no news; failures are still logged.
        libraryManager.setLogLevel(net.byteflux.libby.logging.LogLevel.WARN);
        libraryManager.addMavenCentral();
        com.github.gerolndnr.connectionguard.core.migration.MigrationDatabases.setLoader(id -> {
            if (id.equals("h2")) {
                if (Integer.parseInt(System.getProperty("java.specification.version", "1.8").replace("1.", "")) < 11) throw new IllegalStateException("H2 migration requires Java 11+.");
                libraryManager.loadLibrary(Library.builder().groupId("com.h2database").artifactId("h2").version("2.4.240").build());
            } else if (id.equals("sqlite")) libraryManager.loadLibrary(Library.builder().groupId("org.xerial").artifactId("sqlite-jdbc").version("3.46.0.0").build());
            else throw new IllegalArgumentException("Unknown migration driver.");
        });

        // 4. Register specified cache provider
        switch (getConfig().getString("provider.cache.type").toLowerCase()) {
            case "sqlite":
                Library sqliteLibrary = Library.builder()
                        .groupId("org.xerial")
                        .artifactId("sqlite-jdbc")
                        .version("3.46.0.0")
                        .build();
                libraryManager.loadLibrary(sqliteLibrary);
                ConnectionGuard.setCacheProvider(new com.github.gerolndnr.connectionguard.core.cache.TieredCacheProvider(new SQLiteCacheProvider(new File(getDataFolder(), "cache.db").getAbsolutePath())));
                break;
            case "redis":
                Library jedisLibrary = Library.builder()
                        .groupId("redis.clients")
                        .artifactId("jedis")
                        .version("5.0.0")
                        .build();
                libraryManager.loadLibrary(jedisLibrary);
                ConnectionGuard.setCacheProvider(
                        new ResilientRedisCacheProvider(new RedisCacheProvider(
                                getConfig().getString("provider.cache.redis.hostname"),
                                getConfig().getInt("provider.cache.redis.port"),
                                getConfig().getString("provider.cache.redis.username"),
                                getConfig().getString("provider.cache.redis.password"),
                                GuardSettings.bool(path -> getConfig().get(path, null), "provider.cache.redis.tls", false)
                        ))

                );
                break;
            case "memory":
                ConnectionGuard.setCacheProvider(new MemoryCacheProvider());
                break;
            case "disabled":
                ConnectionGuard.setCacheProvider(new NoCacheProvider());
                break;
            default:
                getLogger().info("The specified cache provider is invalid. Please use SQLite,Redis or disable the cache.");
                return;
        }

        ProviderConfiguration draft = ProviderConfiguration.forStartup(path -> getConfig().get(path, null), new ArrayList<>(getConfig().getSection("provider.vpn").getKeys()), getDataFolder().toPath(), selectedMessages.messages);
        ConnectionGuard.applyProviders(draft);
        ConnectionGuard.initializeCache();
        ConnectionGuard.initializeRules(getDataFolder().toPath());
        ConnectionGuard.startTorRefresh();
        ConnectionGuard.startCoverageReporting();
        // Optional dashboard link: background only, never on the login path.
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.setReloadHook(this::reloadAllConfigs);
        // Update notices: the signed release list, fetched over connections the proxy already makes; nothing installs on its own.
        com.github.gerolndnr.connectionguard.core.update.Updates.start(new com.github.gerolndnr.connectionguard.core.update.Updates.Platform(
                getDataFolder().toPath(), path -> getConfig().get(path, null),
                com.github.gerolndnr.connectionguard.core.update.UpdateInstaller.shutdownSwap(getFile() == null ? null : getFile().toPath()),
                getDescription().getVersion(), com.github.gerolndnr.connectionguard.core.update.Updates.Role.PROXY, ConnectionGuard.getLogger()));
        // The console's first impression: one block on a new installation, one status line afterwards.
        com.github.gerolndnr.connectionguard.core.startup.StartupConsole.begin(
                com.github.gerolndnr.connectionguard.core.startup.StartupConsole.Facts.of(getDescription().getVersion(), !existingInstallation, draft),
                ConnectionGuard.getMessages(), lines -> {
                    for (com.github.gerolndnr.connectionguard.core.startup.ConsoleLine line : lines) {
                        if (line.spans.isEmpty()) getProxy().getConsole().sendMessage(new net.md_5.bungee.api.chat.TextComponent(""));
                        else getProxy().getConsole().sendMessage(net.md_5.bungee.api.chat.TextComponent.fromLegacyText(line.legacy()));
                    }
                });
        // After the console began: these upgrade notes print once under its status line.
        com.github.gerolndnr.connectionguard.core.config.OperationModeNotice.show(getDataFolder().toPath(), existingInstallation, draft.settings.observe, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.config.KeylessProviderNotice.show(getDataFolder().toPath(), existingInstallation, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.config.IntelProviderNotice.show(getDataFolder().toPath(), existingInstallation, ConnectionGuard.getLogger());
        com.github.gerolndnr.connectionguard.core.cloud.CloudSync.start(getDataFolder().toPath(), path -> getConfig().get(path, null), com.github.gerolndnr.connectionguard.api.v1.DecisionObservation.Platform.BUNGEE,
                getProxy().getName() + " " + getProxy().getVersion(), getDescription().getVersion(), getLogger());


        // 7. Register bungeecord listener and commands
        getProxy().getPluginManager().registerListener(this, new ConnectionGuardBungeeListener());
        getProxy().getPluginManager().registerListener(this, new com.github.gerolndnr.connectionguard.bungee.listener.CloudDashboardNoticeListener());
        getProxy().getPluginManager().registerListener(this, new com.github.gerolndnr.connectionguard.bungee.listener.UpdateNoticeListener());
        com.github.gerolndnr.connectionguard.bungee.listener.PlayerIntelligenceListener.install(getProxy());
        getProxy().getPluginManager().registerListener(this, new com.github.gerolndnr.connectionguard.bungee.listener.PlayerIntelligenceListener());
        com.github.gerolndnr.connectionguard.bungee.listener.BanPluginListeners.install(this, getLogger());

        getProxy().getPluginManager().registerCommand(this, new ConnectionGuardBungeeCommand());

        new Metrics(this, 22912);
        // After the proxy's own startup lines: the block is the last thing an operator sees.
        getProxy().getScheduler().schedule(this, com.github.gerolndnr.connectionguard.core.startup.StartupConsole::ready, 1, java.util.concurrent.TimeUnit.SECONDS);
    }

    @Override
    public void onDisable() {
        if (!librariesReady) return;
        librariesReady = false;
        com.github.gerolndnr.connectionguard.core.startup.StartupConsole.shutdown();
        com.github.gerolndnr.connectionguard.bungee.listener.BanPluginListeners.uninstall();
        ConnectionGuard.shutdown();
        com.github.gerolndnr.connectionguard.core.webhook.CGWebHookHelper.shutdown();
        ConnectionGuard.closeCache();
        // Last: a prepared update replaces this JAR only after everything else has stopped.
        com.github.gerolndnr.connectionguard.core.update.Updates.shutdown();
    }

    private static final class PluginLibraries extends BungeeLibraryManager {
        PluginLibraries(ConnectionGuardBungeePlugin plugin) { super(plugin); }

        void append(Path archive) { addToClasspath(archive); }
    }

    public Configuration getConfig() {
        return config;
    }

    public void reloadAllConfigs() {
        try { reloadGuardConfigs(); }
        catch (RuntimeException | LinkageError failure) { com.github.gerolndnr.connectionguard.core.config.ReloadFailures.record(failure); throw failure; }
    }
    private void reloadGuardConfigs() {
        synchronized (com.github.gerolndnr.connectionguard.core.cloud.CloudManagedConfig.reloadLock()) {
            try {
                Configuration next = ConfigurationProvider.getProvider(YamlConfiguration.class).load(configFile);
                com.github.gerolndnr.connectionguard.core.cloud.CloudManagedConfig.overlay(getDataFolder().toPath(), next::set);
                com.github.gerolndnr.connectionguard.core.messages.LanguageFiles.Loaded<Configuration> selectedMessages = loadMessages(next.get("message-language", null));
                ProviderConfiguration draft = new ProviderConfiguration(path -> next.get(path, null), new ArrayList<>(next.getSection("provider.vpn").getKeys()), getDataFolder().toPath(), selectedMessages.messages);
                synchronized (ConnectionGuard.class) {
                    com.github.gerolndnr.connectionguard.core.cloud.CloudSync.validateReloadActivation();
                    com.github.gerolndnr.connectionguard.core.update.Updates.validate(path -> next.get(path, null));
                    ConnectionGuard.applyProviders(draft);
                    com.github.gerolndnr.connectionguard.core.update.Updates.reload(path -> next.get(path, null));
                    config = next;
                    languageFile = selectedMessages.file.toFile();
                    languageConfig = selectedMessages.document;
                }
            } catch (IOException invalid) { throw new IllegalArgumentException("Configuration file is invalid; active settings preserved."); }
            com.github.gerolndnr.connectionguard.core.cloud.CloudSync.refresh();
        }
    }

    public Configuration getLanguageConfig() {
        return languageConfig;
    }

    private com.github.gerolndnr.connectionguard.core.messages.LanguageFiles.Loaded<net.md_5.bungee.config.Configuration> loadMessages(Object language) {
        return com.github.gerolndnr.connectionguard.core.messages.LanguageFiles.load(getDataFolder().toPath(), language, new com.github.gerolndnr.connectionguard.core.messages.LanguageFiles.Parser<net.md_5.bungee.config.Configuration>() {
            public net.md_5.bungee.config.Configuration parse(java.nio.file.Path file) throws Exception {
                try (java.io.Reader reader = java.nio.file.Files.newBufferedReader(file, java.nio.charset.StandardCharsets.UTF_8)) {
                    return net.md_5.bungee.config.ConfigurationProvider.getProvider(net.md_5.bungee.config.YamlConfiguration.class).load(reader);
                }
            }
            public Object value(net.md_5.bungee.config.Configuration document, String key) { return document.get(key, null); }
        });
    }

    public static ConnectionGuardBungeePlugin getInstance() {
        return connectionGuardBungeePlugin;
    }
}
