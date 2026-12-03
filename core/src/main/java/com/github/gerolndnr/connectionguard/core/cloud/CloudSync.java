package com.github.gerolndnr.connectionguard.core.cloud;

import com.github.gerolndnr.connectionguard.api.v1.DecisionObservation;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.cache.NoCacheProvider;
import com.github.gerolndnr.connectionguard.core.cache.RedisCacheProvider;
import com.github.gerolndnr.connectionguard.core.extensions.DecisionObservers;
import com.github.gerolndnr.connectionguard.core.lookup.ProviderHealth;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Background link to Connection Guard Cloud. One daemon thread; never touches a login path.
 * Every failure only reschedules: logins, startup and reloads never wait on the cloud.
 */
public final class CloudSync {
    static final int MAX_EVENTS_PER_SYNC = 500;
    private static final long MIN_DELAY = 5, MAX_DELAY = 3600, FIRST_DELAY = 10;
    /** A new installation registers this soon, so its personal link is ready while the server finishes starting. */
    static volatile long newInstallDelaySeconds = 1;
    private static volatile CloudSync current;
    /** The connection probe's counts (Velocity), sent with the network signals; null on other platforms. */
    private static volatile com.github.gerolndnr.connectionguard.core.probe.ProbeCounts probeCounts;
    /** The share of logins the probe's session check asks Mojang about (0..1), as the cloud last said; 1 until it says otherwise. */
    private static volatile double probeSessionShare = 1;
    private static ScheduledThreadPoolExecutor worker;
    private static boolean manualSyncRecorded;
    private static long lastManualSyncNanos;
    private static final long MANUAL_INTERVAL = TimeUnit.SECONDS.toNanos(10);
    private static CloudSettings lastSettings;
    private static Path dataDirectory;
    private static Function<String, Object> lastConfig;
    private static DecisionObservation.Platform lastPlatform;
    private static String lastPlatformVersion, lastPluginVersion;
    private static Logger lastLog;
    private static volatile CloudConsole console;
    /** The platform's console presentation; without one, CloudSync logs plain lines. */
    public static void setConsole(CloudConsole presentation) { console = presentation; }
    /** The platform's own reload (/cg reload): re-reads config.yml, layers the managed values, validates, swaps. */
    private static volatile Runnable reloadHook;
    private static final ThreadLocal<CloudSync> applying = new ThreadLocal<>();
    /** Called by each native adapter under its short atomic activation lock, after draft preparation. */
    public static void validateReloadActivation() {
        CloudSync owner = applying.get();
        if (owner != null && !owner.active()) throw new IllegalStateException("Cloud reload retired; active settings preserved.");
    }

    /** Platforms register their reload so dashboard settings can be applied with the same validation as /cg reload. */
    public static void setReloadHook(Runnable hook) { reloadHook = hook; }

    private final CloudSettings settings;
    private final Path dir;
    private final DecisionObservation.Platform platform;
    private final String platformVersion, pluginVersion;
    private final Logger log;
    private final CloudClient client;
    private final CloudRecorder recorder = new CloudRecorder();
    private volatile ScheduledFuture<?> scheduled;
    private SyncRequest manualRequest; // guarded by CloudSync.class; at most one queued/running request
    private volatile boolean closed;
    private final long startedAt = System.currentTimeMillis();
    private final Set<String> executedCommands = Collections.newSetFromMap(new LinkedHashMap<String, Boolean>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) { return size() > 256; }
    });
    private final List<JsonObject> commandResults = new ArrayList<>();

    private volatile CloudCredentials credentials;
    private volatile boolean claimed;
    private volatile boolean linkStateKnown;
    private final CloudJoinNotices joinNotices;
    private boolean noticeSaveWarned;
    private volatile String networkName, linkCode, linkUrl, lastError;
    private boolean stateWriteWarned;
    private volatile long lastSyncAt;
    private JsonObject pending;
    private final Object pendingLock = new Object();
    private boolean legacyStatus, legacyCoverageStatus, legacyHintStatus, legacySignals, legacyProbe, legacyNames;
    private static volatile boolean errorsUnsupported;
    private volatile boolean errorReportsEnabled;
    private volatile boolean signalsEnabled;
    private volatile boolean signalsAutomatic;
    private final CloudSignalDefaults signalDefaults;
    private boolean newIdentity;
    private boolean cleanupWarned;
    private int failures;
    private volatile CloudManagedConfig managed = CloudManagedConfig.EMPTY;
    private JsonObject configResult;
    private boolean configDeferred;

    private CloudSync(CloudSettings settings, Path dir, DecisionObservation.Platform platform, String platformVersion, String pluginVersion, Logger log) {
        this.settings = settings; this.dir = dir; this.platform = platform; this.platformVersion = platformVersion;
        this.pluginVersion = pluginVersion; this.log = log;
        this.client = new CloudClient(settings.endpoint, pluginVersion);
        this.joinNotices = new CloudJoinNotices(dir);
        this.signalDefaults = new CloudSignalDefaults(dir, log);
        errorReportsEnabled = settings.errorReports && !errorsUnsupported;
        signalsEnabled = settings.contributeSignals;
        signalsAutomatic = settings.automaticSignals;
        recorder.contributeSignals(contributing());

    }

    // ---- lifecycle ------------------------------------------------------------------------

    /** Starts the link unless switched off. Safe to call again on reload; replaces the running link. */
    public static void start(Path dataDir, Function<String, Object> config, DecisionObservation.Platform platform,
                             String platformVersion, String pluginVersion, Logger log) {
        synchronized (ConnectionGuard.class) {
            synchronized (CloudSync.class) {
                dataDirectory = dataDir; lastConfig = config; lastPlatform = platform;
                lastPlatformVersion = platformVersion; lastPluginVersion = pluginVersion; lastLog = log;
                CloudSettings next;
                try { next = CloudSettings.read(config, Files.exists(disabledMarker(dataDir))); }
                catch (IllegalArgumentException invalid) {
                    stopLocked(); lastSettings = null; PluginErrorReports.configure(false);
                    log.warning("Connection Guard Cloud stays off: the cloud section of config.yml is not valid. Check it with /cg doctor.");
                    announceOff("invalid cloud settings"); return;
                }
                lastSettings = next;
                PluginErrorReports.configure(next.errorReports && !errorsUnsupported);
                if (next.enabled && current != null && current.settings.endpoint.equals(next.endpoint)
                        && current.settings.networkToken.equals(next.networkToken)) {
                    current.errorReportsEnabled = next.errorReports && !errorsUnsupported;
                    current.signalsEnabled = next.contributeSignals;
                    current.signalsAutomatic = next.automaticSignals;
                    current.recorder.contributeSignals(current.contributing());
                    com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads.configure(next.contributePlayerIntel);
                    synchronized (current.pendingLock) {
                        if (!current.errorReportsEnabled && current.pending != null) current.pending.remove("errors");
                        if (!current.contributing() && current.pending != null) { current.pending.remove("signals"); current.pending.remove("probe"); }
                    }
                    current.errorReportNotice();
                    current.signalsNotice();
                    return;
                }
                stopLocked();
                if (!next.enabled) { announceOff(next.disabledBy); return; }
                if (worker != null && worker.isShutdown() && !worker.isTerminated()) {
                    log.warning("Connection Guard Cloud stays off while its previous worker terminates; retry /cg reload."); return;
                }
                if (worker == null || worker.isTerminated()) {
                    worker = new ScheduledThreadPoolExecutor(1, task -> {
                        Thread thread = new Thread(task, "ConnectionGuard-cloud"); thread.setDaemon(true); return thread;
                    });
                    worker.setRemoveOnCancelPolicy(true);
                }
                CloudSync sync = new CloudSync(next, dataDir.resolve("cloud"), platform, platformVersion, pluginVersion, log);
                current = sync;
                try { sync.begin(); }
                catch (RuntimeException unavailable) {
                    stopLocked(); PluginErrorReports.configure(false); log.warning("Connection Guard Cloud stays off: its file in the plugin folder could not be read or written. Check the folder permissions.");
                }
            }
        }
    }

    /** Re-read switches after a native validated reload; unchanged links keep credentials, counters and seq. */
    public static void refresh() {
        synchronized (ConnectionGuard.class) {
            if (dataDirectory != null && lastConfig != null)
                start(dataDirectory, lastConfig, lastPlatform, lastPlatformVersion, lastPluginVersion, lastLog);
        }
    }

    public static void stop() {
        synchronized (ConnectionGuard.class) { synchronized (CloudSync.class) { stopLocked(); PluginErrorReports.configure(false); } }
    }
    private static void stopLocked() {
        CloudSync sync = current; current = null;
        if (sync == null) return;
        sync.closed = true;
        if (sync.manualRequest != null) {
            sync.manualRequest.completion.complete(sync.manualRequest.messages.getString("cloud.off-help"));
            sync.manualRequest = null;
        }
        sync.saveJoinNotices();
        com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads.stop();
        DecisionObservers.setInternal(null);
        sync.recorder.acceptEvents(false);
        if (sync.scheduled != null) sync.scheduled.cancel(true);
        sync.client.close();
    }
    private static void announceOff(String reason) {
        CloudConsole presentation = console;
        if (presentation == null) return;
        try { presentation.off(reason); }
        catch (RuntimeException | LinkageError unavailable) { PluginErrorReports.record(unavailable, PluginErrorReports.Context.OTHER); }
    }
    public static void shutdown() {
        console = null;
        synchronized (ConnectionGuard.class) {
            synchronized (CloudSync.class) {
                stopLocked();
                PluginErrorReports.shutdown();
                if (worker != null) worker.shutdownNow();
                reloadHook = null; lastConfig = null; dataDirectory = null;
            }
        }
    }
    private boolean active() { return !closed && current == this; }

    /** Configure capture as soon as native config is readable; never starts a Cloud HTTP request. */
    public static void prepareErrorReports(Path dataDir, Function<String, Object> config) {
        try { PluginErrorReports.configure(CloudSettings.read(config, Files.exists(disabledMarker(dataDir))).errorReports && !errorsUnsupported); }
        catch (IllegalArgumentException invalid) { PluginErrorReports.configure(false); }
    }
    static void resetErrorReportsForTest() { PluginErrorReports.shutdown(); errorsUnsupported = false; }
    private static boolean hasHints(JsonObject status) {
        JsonObject unchecked = status.has("vpn_unchecked_allowed") ? status.getAsJsonObject("vpn_unchecked_allowed") : null;
        return status.has("local_address_logins") || unchecked != null && (unchecked.has("signals") || unchecked.has("families"));
    }
    private static boolean hasNames(JsonObject body) {
        if (body == null || !body.has("events")) return false;
        for (JsonElement e : body.getAsJsonArray("events")) if (e.getAsJsonObject().has("name")) return true;
        return false;
    }
    private static void stripNames(JsonObject body) {
        if (body == null || !body.has("events")) return;
        for (JsonElement e : body.getAsJsonArray("events")) e.getAsJsonObject().remove("name");
    }
    private static void stripHints(JsonObject status) {
        status.remove("local_address_logins");
        if (!status.has("vpn_unchecked_allowed")) return;
        status.getAsJsonObject("vpn_unchecked_allowed").remove("signals");
        status.getAsJsonObject("vpn_unchecked_allowed").remove("families");
    }

    private void begin() {
        credentials = CloudCredentials.load(dir.resolve("credentials.json"));
        try { joinNotices.load(); }
        catch (IOException invalid) { log.warning("Dashboard join hints could not read who turned them off; until the restart each player sees them once at most."); }
        managed = CloudManagedConfig.load(dir.getParent());
        if (credentials != null && !credentials.endpoint.equals(settings.endpoint.toString())) credentials = null;
        newIdentity = credentials == null;
        signalDefaults.load();
        // A fresh anonymous installation is known unlinked before the first background request.
        // Existing identities and automatic network-token installs await the API's actual state.
        linkStateKnown = credentials == null && settings.networkToken.isEmpty();
        // The console shows the link only once it carries this server's code; a bare dashboard address helps nobody.
        CloudConsole presentation = console;
        boolean privacyDue = !Files.exists(dir.resolve("notice-v1"));
        if (presentation != null) {
            try { presentation.on(settings.endpoint.getHost(), privacyDue, errorReportsEnabled); }
            catch (RuntimeException | LinkageError unavailable) { presentation = null; PluginErrorReports.record(unavailable, PluginErrorReports.Context.OTHER); }
        }
        if (presentation != null && privacyDue) {
            // The console's first block carries both disclosures; record them as shown.
            markShown("notice-v1");
            if (errorReportsEnabled) markShown("error-reports-notice-v1");
        }
        firstRunNotice();
        errorReportNotice();
        signalsNotice();
        com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads.start(new IntelCloudContributionSink(), settings.contributePlayerIntel, dir, log);
        DecisionObservers.setInternal(recorder);
        // A new installation registers at once so its personal link is ready while the server finishes starting.
        // Known identities keep the spread-out first sync.
        if (newIdentity) scheduleFirst(newInstallDelaySeconds);
        else schedule(FIRST_DELAY + new Random().nextInt(10));
    }

    private void markShown(String name) {
        try { Files.createDirectories(dir); Files.write(dir.resolve(name), new byte[0]); }
        catch (IOException unwritable) { /* shown again next start */ }
    }

    private void firstRunNotice() {
        Path marker = dir.resolve("notice-v1");
        if (Files.exists(marker)) return;
        log.info("Connection Guard Cloud is on: until you link this server, it only sends anonymous totals"
                + " (no IPs, no player data) to " + settings.endpoint.getHost() + ".");
        log.info("Turn it off with cloud.enabled: false in config.yml or /cg cloud disable. Logins never wait on the cloud.");
        try { Files.createDirectories(dir); Files.write(marker, new byte[0]); } catch (IOException ignored) { /* shown again next start */ }
    }

    private void errorReportNotice() {
        if (!errorReportsEnabled) return;
        Path marker = dir.resolve("error-reports-notice-v1");
        if (Files.exists(marker)) return;
        log.info("Connection Guard error reports are on: own exception types and code frames, never message text or player data, are sent with background Cloud sync for error tracking. Set cloud.error-reports: false to turn them off. Privacy: https://connectionguard.net/privacy#plugin");
        try { Files.createDirectories(dir); Files.write(marker, new byte[0]); }
        catch (IOException unreadable) { PluginErrorReports.record(unreadable, PluginErrorReports.Context.STARTUP); }
    }

    /** New links default on; existing links require an explicit choice (Gero, 25 Oct 2026). */
    private boolean contributing() { return signalsEnabled && claimed && (!signalsAutomatic || signalDefaults.enabled()); }

    private void signalsNotice() {
        if (!contributing()) return;
        Path marker = dir.resolve("signals-notice-v1");
        if (Files.exists(marker)) return;
        log.info("Connection Guard shares network signals with Connection Guard Intel: per IPv4 /24 or IPv6 /48 prefix, counts of logins, accounts, VPN results, refusals, bans and allowances. Never a full address, account, name or rule. They help detect shared proxy exits for every server. Set cloud.contribute-signals: false to turn them off. Privacy: https://connectionguard.net/privacy#network-signals");
        if (probeCounts != null) log.info("On Velocity this includes connection-probe counts: how often each measured connection trait (segment size, ping gap, client brand and similar) occurred on logins judged VPN, hosting or clean. Counts only, never a single login.");
        try { Files.createDirectories(dir); Files.write(marker, new byte[0]); }
        catch (IOException unreadable) { PluginErrorReports.record(unreadable, PluginErrorReports.Context.STARTUP); }
    }

    private void schedule(long seconds) { scheduleFirst(Math.max(MIN_DELAY, Math.min(MAX_DELAY, seconds))); }
    /** Only the very first registration of a new installation may run sooner than MIN_DELAY. */
    private void scheduleFirst(long seconds) {
        synchronized (CloudSync.class) {
            if (!active() || worker == null || worker.isShutdown() || manualRequest != null) return;
            if (scheduled != null) scheduled.cancel(false);
            try { scheduled = worker.schedule(this::tick, seconds, TimeUnit.SECONDS); }
            catch (RejectedExecutionException stopped) { /* shutting down */ }
        }
    }

    // ---- loop -----------------------------------------------------------------------------

    /** Immediate local acknowledgement, followed by a background completion message. */
    public static final class SyncRequest {
        public final String initialMessage;
        public final CompletableFuture<String> completion = new CompletableFuture<>();
        private final com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages;
        private SyncRequest(com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages, String initialMessage) {
            this.messages = messages; this.initialMessage = initialMessage;
        }
        private static SyncRequest rejected(com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages, String message) {
            SyncRequest request = new SyncRequest(messages, message); request.completion.complete(null); return request;
        }
    }

    /** No HTTP, file access or reload on the caller: all work uses the existing single Cloud worker. */
    public static SyncRequest requestSync() { return requestSync(System.nanoTime()); }
    static synchronized SyncRequest requestSync(long nowNanos) {
        com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages = ConnectionGuard.getMessages();
        CloudSync sync = current;
        if (sync == null || !sync.active() || worker == null || worker.isShutdown())
            return SyncRequest.rejected(messages, messages.getString("cloud.off-help"));
        if (sync.credentials == null || !sync.claimed)
            return SyncRequest.rejected(messages, messages.getString("cloud.registering-help"));
        long remaining = manualSyncRecorded ? MANUAL_INTERVAL - (nowNanos - lastManualSyncNanos) : 0;
        if (remaining > 0 || sync.manualRequest != null)
            return SyncRequest.rejected(messages, messages.text("cloud.sync-wait", Math.max(1, (remaining + 999_999_999L) / 1_000_000_000L)));
        SyncRequest request = new SyncRequest(messages, messages.getString("cloud.sync-start"));
        sync.manualRequest = request;
        if (sync.scheduled != null) { sync.scheduled.cancel(false); sync.scheduled = null; }
        try {
            worker.execute(() -> sync.tickWithReply(request));
            manualSyncRecorded = true; lastManualSyncNanos = nowNanos;
        } catch (RejectedExecutionException stopped) {
            sync.manualRequest = null;
            return SyncRequest.rejected(messages, messages.getString("cloud.off-help"));
        }
        return request;
    }
    static synchronized void resetManualSyncForTest() { manualSyncRecorded = false; lastManualSyncNanos = 0; }
    static synchronized long scheduledDelayForTest() {
        return current == null || current.scheduled == null ? -1 : current.scheduled.getDelay(TimeUnit.MILLISECONDS);
    }
    static synchronized int failuresForTest() { return current == null ? 0 : current.failures; }
    static synchronized void scheduleNowForTest() {
        if (current == null) return;
        if (current.scheduled != null) current.scheduled.cancel(false);
        current.scheduled = worker.schedule(current::tick, 0, TimeUnit.MILLISECONDS);
    }

    private void tick() { tickWithReply(null); }
    private void tickWithReply(SyncRequest command) {
        if (!active()) {
            if (command != null) command.completion.complete(command.messages.getString("cloud.off-help"));
            return;
        }
        if (command != null) {
            synchronized (CloudSync.class) {
                // A command can wait behind an in-flight regular sync. Its cooldown also starts
                // at actual execution, so a long queue wait cannot produce back-to-back requests.
                if (!active()) return; // stopLocked already completes the retired command
                manualSyncRecorded = true; lastManualSyncNanos = System.nanoTime();
            }
        }
        int beforeVersion = managed.version;
        configDeferred = false;
        long next;
        try {
            com.github.gerolndnr.connectionguard.core.rules.AccessRuleStore rules = ConnectionGuard.getRuleStore();
            if (rules != null) {
                try { rules.pruneExpired(System.currentTimeMillis()); cleanupWarned = false; }
                catch (IOException cleanupFailed) {
                    if (!(cleanupFailed instanceof com.github.gerolndnr.connectionguard.core.rules.AccessRuleStore.ChangedOnDisk))
                        PluginErrorReports.record(cleanupFailed, PluginErrorReports.Context.CACHE);
                    if (!cleanupWarned) log.warning("Expired dashboard rules could not be removed from the plugin folder. They have no effect anymore; check the folder permissions.");
                    cleanupWarned = true;
                }
            }
            next = credentials == null ? install() : sync();
            if (active() && lastError == null) { failures = 0; stateWriteWarned = false; }
        } catch (IOException | RuntimeException failure) {
            if (!active()) return;
            failures++;
            next = backoff(-1);
            // Timeouts, DNS, TLS and full or read-only disks are the server's environment, not plugin faults.
            if (failure instanceof CloudFiles.Unwritable) {
                lastError = "local cloud files could not be written";
                if (!stateWriteWarned) log.warning("Connection Guard Cloud could not write its files in the plugin folder; check free disk space and file permissions. Retrying in the background. Logins are not affected.");
                stateWriteWarned = true;
            } else if (failure instanceof IOException) {
                lastError = "network unavailable";
                if (failures == 3) log.warning("Connection Guard Cloud is unreachable; retrying in the background. Logins are not affected.");
            } else {
                lastError = "unexpected response";
                PluginErrorReports.record(failure, PluginErrorReports.Context.SYNC);
            }
            // Remote values and underlying exceptions may contain secrets; never retain their text/cause.
        }
        if (command != null) {
            synchronized (CloudSync.class) { if (manualRequest == command) manualRequest = null; }
        }
        schedule(next);
        if (command != null) {
            String answer;
            if (!active()) answer = command.messages.getString("cloud.off-help");
            else if (credentials == null || !claimed) answer = command.messages.getString("cloud.registering-help");
            else if (lastError != null) answer = command.messages.text("cloud.sync-error", lastError);
            else if (configDeferred) answer = command.messages.getString("cloud.sync-pending");
            else if (configResult != null && !configResult.get("ok").getAsBoolean())
                answer = command.messages.text("cloud.sync-error", configResult.get("message").getAsString());
            else answer = command.messages.text(managed.version > beforeVersion ? "cloud.sync-applied" : "cloud.sync-current", managed.version);
            command.completion.complete(answer);
        }
    }

    private long backoff(int retryIn) {
        if (retryIn > 0) return retryIn;
        // First failure: retry soon (often just a dropped connection); then back off exponentially.
        if (failures <= 1) return 5 + new Random().nextInt(5);
        long base = Math.min(1800, 30L << Math.min(6, Math.max(0, failures - 2)));
        return base + new Random().nextInt((int) Math.max(1, base / 4));
    }

    private long install() throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("protocol", 1);
        body.addProperty("platform", platform.name());
        body.addProperty("platform_version", clip(platformVersion, 128));
        body.addProperty("plugin_version", clip(pluginVersion, 32));
        body.addProperty("java_version", clip(System.getProperty("java.version", "unknown"), 32));
        if (!settings.networkToken.isEmpty()) body.addProperty("network_token", settings.networkToken);
        CloudClient.Reply reply = client.post("/v1/installs", body, null);
        if (reply.status == 426) return tooOld();
        if (reply.status == 401) { log.warning("Connection Guard Cloud rejected cloud.network-token; check it in your dashboard."); return 6 * 3600; }
        if (!reply.ok()) { failures++; lastError = "cloud request refused"; return backoff(reply.retryIn()); }
        JsonObject r = reply.body;
        synchronized (ConnectionGuard.class) {
            if (!active()) return MAX_DELAY;
            CloudCredentials created = new CloudCredentials(r.get("install_id").getAsString(), r.get("secret").getAsString(), settings.endpoint.toString());
            created.save(dir.resolve("credentials.json"));
            credentials = created;
            applyLink(r);
            lastError = null;
        }
        return r.get("next_sync_in").getAsLong();
    }

    private long tooOld() {
        lastError = "plugin version too old for the cloud";
        log.warning("This Connection Guard version is too old for Connection Guard Cloud. Update the plugin to keep the dashboard current.");
        return 24 * 3600;
    }

    private long sync() throws IOException {
        // Filtering never holds a lifecycle/admission monitor. Freeze the request separately
        // so a local opt-out cannot mutate Gson's object while HTTP serializes it.
        JsonObject built = pending == null ? buildSync() : null;
        JsonObject request;
        synchronized (pendingLock) {
            if (built != null) pending = built;
            if (!errorReportsEnabled || errorsUnsupported) pending.remove("errors");
            request = pending.deepCopy();
        }
        if (!active()) return MAX_DELAY;
        CloudClient.Reply reply = client.post("/v1/sync", request, credentials.bearer());
        synchronized (ConnectionGuard.class) {
        if (!active()) return MAX_DELAY;
        if (reply.status == 401) {
            // The install was removed (e.g. 30 days unlinked). Start over with a fresh anonymous identity.
            CloudCredentials.delete(dir.resolve("credentials.json"));
            credentials = null; newIdentity = true; claimed = false; recorder.acceptEvents(false); recorder.contributeSignals(false); pending = null;
            return MIN_DELAY;
        }
        if (reply.status == 426) return tooOld();
        if (reply.status == 400 && request.has("errors")) {
            errorsUnsupported = true;
            errorReportsEnabled = false;
            PluginErrorReports.configure(false);
            synchronized (pendingLock) { pending.remove("errors"); }
            lastError = "error reports disabled for an older cloud until restart";
            return MIN_DELAY; // SAME seq, events and counters; retry only once without errors.
        }
        if (reply.status == 400 && !legacyProbe && request.has("probe")) {
            // Older APIs reject the probe counts; keep the same batch and sequence without them.
            legacyProbe = true;
            synchronized (pendingLock) { pending.remove("probe"); }
            lastError = "cloud API does not yet support connection-probe counts";
            return MIN_DELAY;
        }
        if (reply.status == 400 && !legacyNames && hasNames(pending)) {
            // Older APIs reject the reported player name (strict event schema); keep the same batch without names.
            legacyNames = true;
            synchronized (pendingLock) { stripNames(pending); }
            lastError = "cloud API does not yet support player names";
            return MIN_DELAY;
        }
        if (reply.status == 400 && !legacySignals && request.has("signals")) {
            // Older APIs reject the network signals; keep the same batch and sequence without them.
            legacySignals = true;
            synchronized (pendingLock) { pending.remove("signals"); }
            lastError = "cloud API does not yet support network signals";
            return MIN_DELAY;
        }
        if (reply.status == 400 && !legacyHintStatus && hasHints(pending.getAsJsonObject("status"))) {
            // Older APIs reject the grey-zone hints (strict status schema); keep the older coverage counters.
            legacyHintStatus = true;
            stripHints(pending.getAsJsonObject("status"));
            lastError = "cloud API does not yet support grey-zone hints";
            return MIN_DELAY;
        }
        if (reply.status == 400 && !legacyCoverageStatus && pending.getAsJsonObject("status").has("vpn_unchecked_allowed")) {
            // Keep rule-expiry capabilities when only the new aggregate is unsupported.
            legacyCoverageStatus = true;
            pending.getAsJsonObject("status").remove("vpn_unchecked_allowed");
            lastError = "cloud API does not yet support VPN coverage status";
            return MIN_DELAY;
        }
        if (reply.status == 400 && !legacyStatus && pending.getAsJsonObject("status").has("capabilities")) {
            // Older protocol-1 APIs reject unknown status fields. Retry the SAME decision batch
            // and sequence without capabilities, rather than draining/dropping or recounting it.
            legacyStatus = true;
            pending.getAsJsonObject("status").remove("capabilities");
            pending.getAsJsonObject("status").remove("vpn_unchecked_allowed");
            stripHints(pending.getAsJsonObject("status"));
            lastError = "using older cloud status format";
            return MIN_DELAY;
        }
        if (reply.status == 400 || reply.status == 413) { pending = null; lastError = "server rejected a sync"; return backoff(-1); }
        if (reply.status == 429) {
            // SYNC_LIMITER is congestion, not a failed link. Preserve the pending seq/batch and
            // respect its retry delay without increasing exponential transport backoff.
            lastError = "cloud sync rate limit; retrying in the background";
            return reply.retryIn() > 0 ? reply.retryIn() : 60;
        }
        if (!reply.ok()) { failures++; lastError = "cloud request refused"; return backoff(reply.retryIn()); }
        lastError = null;
        if (pending.getAsJsonObject("status").get("config_result").isJsonObject()) configResult = null; // delivered
        pending = null;
        lastSyncAt = System.currentTimeMillis();
        JsonObject r = reply.body;
        applyLink(r);
        applyProbeSettings(r);
        recorder.acceptEvents(claimed && r.get("accept_events").getAsBoolean());
        }
        JsonObject r = reply.body;
        JsonElement commands = r.get("commands");
        if (commands != null && commands.isJsonArray()) {
            if (commands.getAsJsonArray().size() > 64) throw new IllegalArgumentException("Too many cloud commands.");
            for (JsonElement c : commands.getAsJsonArray()) { if (!active()) return MAX_DELAY; execute(c.getAsJsonObject()); }
        }
        JsonElement config = r.get("config");
        synchronized (CloudManagedConfig.reloadLock()) {
            if (!active()) return MAX_DELAY;
            if (claimed && credentials != null && config != null && config.isJsonObject() && applyConfig(config.getAsJsonObject())) return MIN_DELAY;
        }
        return r.get("next_sync_in").getAsLong();
    }

    private void applyLink(JsonObject r) {
        boolean nowClaimed = r.get("claimed").getAsBoolean();
        String code = r.has("link_code") && !r.get("link_code").isJsonNull() ? r.get("link_code").getAsString() : null;
        String url = r.has("link_url") && !r.get("link_url").isJsonNull() ? r.get("link_url").getAsString() : null;
        networkName = r.has("network_name") && !r.get("network_name").isJsonNull() ? safeLabel(r.get("network_name").getAsString(), 100) : null;
        if (code != null && !code.matches("[0-9A-Z]{4}-[0-9A-Z]{4}")) throw new IllegalArgumentException("Invalid cloud reply.");
        if (url != null) {
            java.net.URI link = CloudSettings.endpoint(url);
            if (code == null || !link.getPath().endsWith("/link/" + code) || url.length() > 512) throw new IllegalArgumentException("Invalid cloud reply.");
        }
        boolean justLinked = linkStateKnown && !claimed && nowClaimed;
        boolean announceLinked = nowClaimed && !claimed;
        boolean changed = !Objects.equals(url, linkUrl);
        boolean linkChanged = claimed != nowClaimed;
        signalDefaults.observe(nowClaimed, newIdentity, linkStateKnown && !claimed && nowClaimed);
        claimed = nowClaimed; linkCode = code; linkUrl = url;
        linkStateKnown = true;
        // The confirmation comes first; what linking now shares follows it.
        if (announceLinked) announceLinked(justLinked);
        if (linkChanged) {
            // Linking starts the first signal window; unlinking drops the open one and any unsent one.
            recorder.contributeSignals(contributing());
            if (!nowClaimed) synchronized (pendingLock) { if (pending != null) { pending.remove("signals"); pending.remove("probe"); } }
            // Player Intelligence contributions collected while linked never leave after an unlink.
            if (!nowClaimed) com.github.gerolndnr.connectionguard.core.player.PlayerIntelUploads.unlinked();
            signalsNotice();
        }
        if (!nowClaimed && url != null && changed) showConsoleNotice();
    }

    private void announceLinked(boolean justLinked) {
        CloudConsole presentation = console;
        if (presentation != null) {
            try { presentation.linked(networkName, justLinked); return; }
            catch (RuntimeException | LinkageError unavailable) { PluginErrorReports.record(unavailable, PluginErrorReports.Context.OTHER); }
        }
        log.info("Connection Guard Cloud: linked to " + (networkName == null ? "your network" : "\"" + networkName + "\"") + ".");
    }

    private void showConsoleNotice() {
        String url = CloudLinkNotice.sourced(linkUrl, "console");
        CloudConsole presentation = console;
        if (presentation != null) {
            try { presentation.link(url); return; }
            catch (RuntimeException | LinkageError unavailable) { PluginErrorReports.record(unavailable, PluginErrorReports.Context.OTHER); }
        }
        log.info(ConnectionGuard.getMessages().text("startup.link-line", url));
    }
    public static synchronized boolean awaitingLinkState() { return current != null && !current.linkStateKnown; }
    /** Called only after join, with permissions and connection state checked by the native adapter. */
    public static synchronized Optional<CloudLinkNotice> takeJoinNotice(UUID uuid, boolean authorized, boolean proxyBackend) {
        CloudSync sync = current;
        if (!authorized || proxyBackend || sync == null || !sync.active() || !sync.linkStateKnown || sync.claimed || sync.linkUrl == null
                || !sync.joinNotices.reserve(uuid))
            return Optional.empty();
        // Persist on the background worker. Never do filesystem/network I/O in the player callback.
        try { worker.execute(sync::saveJoinNotices); }
        catch (RejectedExecutionException retired) { /* A clean stop also flushes local suppression. */ }
        return Optional.of(new CloudLinkNotice(sync.linkUrl, "join"));
    }
    private void saveJoinNotices() {
        try { joinNotices.save(); }
        catch (IOException invalid) {
            if (!noticeSaveWarned) { noticeSaveWarned = true; log.warning("Dashboard join hints could not save who turned them off; they may show again after a restart."); }
        }
    }

    private JsonObject buildSync() throws IOException {
        long sequence = Math.max(System.currentTimeMillis(), Math.addExact(credentials.sequence, 1));
        CloudCredentials next = credentials.withSequence(sequence);
        next.save(dir.resolve("credentials.json"));
        credentials = next;
        // seq: the server ignores a seq it has already counted, so a retried body is never double counted.
        CloudRecorder.Batch batch = recorder.drain(MAX_EVENTS_PER_SYNC, System.currentTimeMillis());
        JsonObject body = new JsonObject();
        body.addProperty("protocol", 1);
        body.addProperty("seq", sequence);
        body.addProperty("plugin_version", clip(pluginVersion, 32));
        body.addProperty("platform_version", clip(platformVersion, 128));
        body.add("status", status(batch));
        body.add("counters", batch.counters);
        JsonArray events = new JsonArray();
        batch.events.forEach(events::add);
        body.add("events", events);
        if (legacyNames) stripNames(body);
        if (batch.signals != null && !legacySignals && claimed && batch.signals.getAsJsonArray("prefixes").size() > 0) body.add("signals", batch.signals);
        if (batch.probe != null && !legacyProbe && claimed && batch.probe.getAsJsonArray("counts").size() > 0) body.add("probe", batch.probe);
        JsonArray results = new JsonArray();
        synchronized (commandResults) { commandResults.forEach(results::add); commandResults.clear(); }
        body.add("command_results", results);
        if (errorReportsEnabled && !errorsUnsupported) {
            JsonArray errors = PluginErrorReports.drainForSync();
            if (errors.size() > 0) body.add("errors", errors);
        }
        return body;
    }

    private JsonObject status(CloudRecorder.Batch batch) {
        JsonObject s = new JsonObject();
        boolean observe = ConnectionGuard.getSettings() != null && ConnectionGuard.getSettings().observe;
        s.addProperty("mode", observe ? "OBSERVE" : "ENFORCE");
        s.addProperty("uptime_seconds", (System.currentTimeMillis() - startedAt) / 1000);
        JsonArray providers = new JsonArray();
        for (Map.Entry<String, ProviderHealth> e : new TreeMap<>(ConnectionGuard.providerHealth()).entrySet()) {
            if (providers.size() >= 32) break;
            ProviderHealth.Snapshot h = e.getValue().snapshot();
            JsonObject p = new JsonObject();
            p.addProperty("id", CloudRecorder.sourceId(e.getKey()));
            p.addProperty("scope", e.getKey().toLowerCase(Locale.ROOT).startsWith("geo") ? "GEO" : "VPN");
            p.addProperty("attempts", Math.min(1_000_000_000L, h.attempts));
            p.addProperty("successes", Math.min(1_000_000_000L, h.successes));
            p.addProperty("last_reason", h.lastReason.name());
            p.addProperty("paused", h.paused);
            p.addProperty("daily_used", Math.min(1_000_000_000L, h.dailyUsed));
            p.add("daily_budget", h.dailyBudget > 0 ? new com.google.gson.JsonPrimitive(h.dailyBudget) : com.google.gson.JsonNull.INSTANCE);
            providers.add(p);
        }
        s.add("providers", providers);
        if (!legacyStatus && !legacyCoverageStatus) {
            com.github.gerolndnr.connectionguard.core.lookup.UncheckedVpnAdmissions.Snapshot coverage = ConnectionGuard.uncheckedVpnAdmissions().snapshot();
            JsonObject unchecked = new JsonObject();
            unchecked.addProperty("total", Math.min(1_000_000_000L, coverage.total));
            unchecked.addProperty("since_summary", Math.min(1_000_000_000L, coverage.sinceSummary));
            unchecked.addProperty("window_seconds", Math.min(1_000_000_000L, coverage.windowSeconds));
            JsonObject reasons = new JsonObject();
            coverage.reasons.forEach((reason, count) -> reasons.addProperty(reason.name(), Math.min(1_000_000_000L, count)));
            unchecked.add("reasons", reasons);
            if (!legacyHintStatus) {
                JsonObject signals = new JsonObject(), families = new JsonObject();
                coverage.signals.forEach((key, count) -> signals.addProperty(key, Math.min(1_000_000_000L, count)));
                coverage.families.forEach((key, count) -> families.addProperty(key, Math.min(1_000_000_000L, count)));
                unchecked.add("signals", signals);
                unchecked.add("families", families);
            }
            s.add("vpn_unchecked_allowed", unchecked);
        }
        if (!legacyStatus && !legacyHintStatus)
            s.addProperty("local_address_logins", Math.min(1_000_000_000L, ConnectionGuard.localAddresses().total()));
        if (!legacyStatus) {
            // update_command: /cg update can install a verified release, so the dashboard may suggest it.
            JsonArray capabilities = new JsonArray(); capabilities.add("rule_expiry"); capabilities.add("sync_command"); capabilities.add("update_command");
            s.add("capabilities", capabilities);
        }
        JsonArray warnings = new JsonArray();
        if (observe) warnings.add("mode.observe");
        if (ConnectionGuard.getVpnProviders() == null || ConnectionGuard.getVpnProviders().isEmpty()) warnings.add("provider.none");
        if (ConnectionGuard.getCacheProvider() instanceof NoCacheProvider) warnings.add("cache.none");
        s.add("warnings", warnings);
        if (managed.version > 0) s.addProperty("config_version", managed.version);
        else s.add("config_version", com.google.gson.JsonNull.INSTANCE);
        s.addProperty("cache_type", ConnectionGuard.getCacheProvider() instanceof RedisCacheProvider ? "REDIS"
                : ConnectionGuard.getCacheProvider() instanceof NoCacheProvider || ConnectionGuard.getCacheProvider() == null ? "NONE" : "SQLITE");
        s.addProperty("buffered_events", batch.buffered);
        s.addProperty("dropped_events", batch.dropped);
        // Settings are only described to the dashboard once linked (exemptions can name players).
        CloudManagedConfig m = managed;
        if (claimed && lastConfig != null) s.add("config", CloudManagedConfig.snapshot(lastConfig));
        else s.add("config", com.google.gson.JsonNull.INSTANCE);
        JsonArray managedPaths = new JsonArray();
        if (claimed) m.values.keySet().forEach(managedPaths::add);
        s.add("managed", managedPaths);
        s.add("config_result", configResult == null ? com.google.gson.JsonNull.INSTANCE : configResult);
        return s;
    }

    // ---- dashboard-managed settings ---------------------------------------------------------

    /**
     * Applies a desired config from the dashboard through the platform's normal reload. Invalid
     * values are refused exactly like an invalid config.yml: the running settings stay active and
     * the previous overlay file is restored. Returns true when a result should be reported soon.
     */
    private boolean applyConfig(JsonObject desired) {
        final int version;
        try { version = CloudManagedConfig.desiredVersion(desired); }
        catch (IllegalArgumentException invalid) { PluginErrorReports.record(invalid, PluginErrorReports.Context.SYNC); lastError = "malformed settings response"; return false; }
        if (version <= managed.version) return false;
        Runnable hook = reloadHook;
        if (hook == null) { configResult = result(version, false, "This server cannot apply dashboard settings."); return true; }
        final CloudManagedConfig next;
        try {
            next = CloudManagedConfig.desired(managed, desired);
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException | UnsupportedOperationException invalid) {
            PluginErrorReports.record(invalid, PluginErrorReports.Context.RELOAD);
            configResult = result(version, false, invalid instanceof com.github.gerolndnr.connectionguard.core.config.VpnFailoverSettings.InvalidOrder
                    ? "Provider order contains invalid, unknown or duplicate source IDs; values redacted."
                    : "Malformed or unsupported settings; values redacted.");
            log.warning("Connection Guard Cloud: refused dashboard settings v" + version + ": " + configResult.get("message").getAsString());
            return true;
        }
        Path dataDir = dir.getParent();
        byte[] previous;
        try { previous = CloudManagedConfig.write(dataDir, next); }
        catch (IOException failure) { PluginErrorReports.record(failure, PluginErrorReports.Context.RELOAD); configResult = result(version, false, "Could not write the settings file on the server."); return true; }
        try {
            applying.set(this);
            try { hook.run(); } finally { applying.remove(); }
            if (!active()) throw new IllegalStateException("Cloud reload retired.");
            managed = next;
            configResult = result(version, true, null);
            log.info("Connection Guard Cloud: applied dashboard settings v" + version + (next.values.isEmpty() ? " (config.yml only)." : "."));
        } catch (IllegalStateException busy) {
            // Lookups in flight: nothing changed; the next sync delivers the same version again.
            rollback(dataDir, previous);
            configDeferred = true;
        } catch (RuntimeException invalid) {
            rollback(dataDir, previous);
            configResult = result(version, false, invalid instanceof com.github.gerolndnr.connectionguard.core.config.VpnFailoverSettings.InvalidOrder
                    ? "Provider order contains invalid, unknown or duplicate source IDs; values redacted."
                    : "The server rejected these settings; check /cg doctor and the local configuration (values redacted).");
            log.warning("Connection Guard Cloud: dashboard settings v" + version + " rejected, previous settings kept: " + configResult.get("message").getAsString());
        }
        return true;
    }

    private void rollback(Path dataDir, byte[] previous) {
        try { CloudManagedConfig.restore(dataDir, previous); }
        catch (IOException failure) { log.warning("Connection Guard Cloud: could not restore the previous settings file."); }
    }

    private static JsonObject result(int version, boolean ok, String message) {
        JsonObject r = new JsonObject();
        r.addProperty("version", version);
        r.addProperty("ok", ok);
        r.addProperty("message", message == null ? null : clip(message, 500));
        return r;
    }

    /** Local escape hatch: drop every dashboard value and use config.yml only. Works with the cloud off, too. */
    public static String resetSettingsLocally() {
        synchronized (CloudManagedConfig.reloadLock()) {
        if (dataDirectory == null) throw new IllegalStateException("Not initialised yet.");
        CloudManagedConfig current = CloudManagedConfig.load(dataDirectory);
        if (current.values.isEmpty()) return "No dashboard settings are active; config.yml applies.";
        Runnable hook = reloadHook;
        byte[] previous;
        try { previous = CloudManagedConfig.write(dataDirectory, new CloudManagedConfig(current.version, new java.util.LinkedHashMap<>())); }
        catch (IOException failure) { return "Could not change the settings file; check file permissions."; }
        try { if (hook == null) throw new IllegalStateException(); hook.run(); }
        catch (RuntimeException rejected) {
            try { CloudManagedConfig.restore(dataDirectory, previous); } catch (IOException ignored) { /* reported below */ }
            return "Reload refused; dashboard settings kept. Try again in a moment (values redacted).";
        }
        if (current() != null) current().managed = CloudManagedConfig.load(dataDirectory);
        return "Dashboard settings removed; config.yml applies again. The dashboard shows this after the next sync.";
        }
    }

    public static synchronized List<String> describeSettings() {
        List<String> lines = new ArrayList<>();
        com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages = ConnectionGuard.getMessages();
        if (dataDirectory == null) return lines;
        CloudManagedConfig current = CloudManagedConfig.load(dataDirectory);
        if (current.values.isEmpty()) { lines.add(messages.getString("cloud.settings-local")); return lines; }
        lines.add(messages.text("cloud.settings-header", current.version));
        for (String path : current.values.keySet()) lines.add("  " + path + (CloudManagedConfig.isSecret(path) ? " (secret)" : " = " + current.values.get(path)));
        lines.add(messages.getString("cloud.settings-reset-help"));
        return lines;
    }

    private static CloudSync current() { return current; }

    // ---- dashboard commands (closed set) --------------------------------------------------

    private void execute(JsonObject command) {
        String id = command.has("id") && command.get("id").isJsonPrimitive() && command.get("id").getAsJsonPrimitive().isString() ? command.get("id").getAsString() : "";
        if (!id.matches("cmd_[A-Za-z0-9]{12,32}") || !executedCommands.add(id)) return;
        String type = command.has("type") && command.get("type").isJsonPrimitive() && command.get("type").getAsJsonPrimitive().isString() ? command.get("type").getAsString() : "";
        String message = null;
        boolean ok;
        try {
            if (!claimed) throw new IllegalStateException("Server is not linked.");
            message = CloudCommandExecutor.execute(type, command);
            ok = true;
            if (type.equals("unlink")) {
                CloudCredentials.delete(dir.resolve("credentials.json"));
                credentials = null; newIdentity = true; claimed = false; recorder.acceptEvents(false); recorder.contributeSignals(false);
            }
        } catch (IllegalArgumentException | IllegalStateException | IOException refused) {
            PluginErrorReports.record(refused, PluginErrorReports.Context.COMMAND);
            ok = false; message = "Command refused (values redacted).";
        }
        JsonObject result = new JsonObject();
        result.addProperty("id", id);
        result.addProperty("ok", ok);
        result.addProperty("message", message);
        synchronized (commandResults) { if (commandResults.size() < 64) commandResults.add(result); }
    }

    // ---- status for /cg cloud and /cg doctor ----------------------------------------------

    /** The cloud as /cg cloud status and /cg doctor show it. */
    public static final class Status {
        public final boolean on, registering, linked, signals;
        /** Why the cloud is off; null when on. */
        public final String offReason;
        public final String networkName, host, lastError;
        public final long lastSyncAt;
        Status(boolean on, boolean registering, boolean linked, boolean signals, String offReason, String networkName, String host, String lastError, long lastSyncAt) {
            this.on = on; this.registering = registering; this.linked = linked; this.signals = signals; this.offReason = offReason;
            this.networkName = networkName; this.host = host; this.lastError = lastError; this.lastSyncAt = lastSyncAt;
        }
    }

    public static synchronized Status status() {
        CloudSync sync = current;
        if (sync == null) return new Status(false, false, false, false,
                lastSettings != null && lastSettings.disabledBy != null ? lastSettings.disabledBy : null, null, null, null, 0);
        return new Status(true, sync.credentials == null, sync.claimed, sync.contributing(), null, sync.networkName,
                sync.settings.endpoint.getHost(), sync.lastError, sync.lastSyncAt);
    }

    public static synchronized List<String> describeLines() {
        List<String> lines = new ArrayList<>();
        lines.add(PluginErrorReports.describe() + (errorsUnsupported ? " (older cloud: disabled until restart)" : ""));
        CloudSync sync = current;
        lines.add(ConnectionGuard.uncheckedVpnAdmissions().snapshot().describe());
        lines.add(ConnectionGuard.localAddresses().describe());
        com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages = ConnectionGuard.getMessages();
        if (sync == null) {
            lines.add(messages.text("cloud.status-off", lastSettings != null && lastSettings.disabledBy != null ? " (" + lastSettings.disabledBy + ")" : ""));
            return lines;
        }
        String state = messages.getString(sync.credentials == null ? "cloud.registering" : sync.claimed ? "cloud.linked" : "cloud.unlinked");
        lines.add(messages.text("cloud.status-on", state, sync.settings.endpoint.getHost(),
                sync.lastSyncAt == 0 ? messages.getString("cloud.no-sync") : messages.text("cloud.last-sync", (System.currentTimeMillis() - sync.lastSyncAt) / 1000),
                sync.lastError == null ? "" : messages.text("cloud.last-error", sync.lastError)));
        if (sync.legacyCoverageStatus) lines.add("Cloud API does not yet support VPN coverage counters; local counts above remain accurate.");
        lines.add("Cloud events buffered=" + sync.recorder.buffered() + " dropped=" + sync.recorder.dropped()
                + (sync.claimed ? "" : messages.getString("cloud.anonymous")));
        lines.add("Network signals " + (!sync.signalsEnabled ? "off (cloud.contribute-signals: false)"
                : !sync.claimed ? "off until this server is linked"
                : sync.signalsAutomatic && !sync.signalDefaults.enabled() ? "off (existing link; set cloud.contribute-signals: true to opt in)"
                : sync.legacySignals ? "off until restart (older cloud API)" : "on (prefixes and counts only)"));
        if (probeCounts != null) lines.add("Connection-probe counts " + (!sync.contributing() ? "off (with network signals)"
                : sync.legacyProbe ? "off until restart (older cloud API)" : "on (counts per measured trait and verdict only)"));
        return lines;
    }

    public static synchronized Optional<String> linkUrl() {
        CloudSync sync = current;
        return sync == null || sync.claimed ? Optional.empty() : Optional.ofNullable(sync.linkUrl);
    }
    public static synchronized Optional<String> linkUrl(String source) { return linkUrl().map(url -> CloudLinkNotice.sourced(url, source)); }

    /** Where and as whom Player Intelligence may ask Intel Cloud; only for this install's own endpoint. */
    static final class IntelAccess {
        final String endpoint, bearer, userAgent;
        IntelAccess(String endpoint, String bearer, String userAgent) { this.endpoint = endpoint; this.bearer = bearer; this.userAgent = userAgent; }
    }

    /**
     * Endpoint and install credential for Intel Cloud, or null unless the API confirmed that this server is linked.
     * Reads volatile state only, so it never waits on a sync in progress.
     */
    static IntelAccess intelAccess() {
        CloudSync sync = current;
        if (sync == null || sync.closed || !sync.linkStateKnown || !sync.claimed) return null;
        CloudCredentials held = sync.credentials;
        return held == null ? null : new IntelAccess(sync.settings.endpoint.toString(), held.bearer(), CloudClient.userAgent(sync.pluginVersion));
    }

    public static synchronized boolean isRunning() { return current != null; }
    /** The Cloud endpoint while the Cloud runs; empty when it is off. */
    public static java.util.Optional<java.net.URI> endpoint() { CloudSync sync = current; return sync == null ? java.util.Optional.empty() : java.util.Optional.of(sync.settings.endpoint); }
    /** Whether this server contributes to Connection Guard Intel now (linked, signals on). Lock-free: observers ask it. */
    public static boolean contributesSignals() {
        CloudSync sync = current;
        return sync != null && !sync.closed && sync.contributing() && !sync.legacyProbe;
    }
    /** The cloud tunes the probe's session check without a plugin release: {"probe":{"session_check":0..1}}; absent keeps the last value. */
    static void applyProbeSettings(JsonObject response) {
        JsonElement probe = response.get("probe");
        if (probe == null || !probe.isJsonObject()) return;
        JsonElement share = probe.getAsJsonObject().get("session_check");
        if (share == null || !share.isJsonPrimitive() || !share.getAsJsonPrimitive().isNumber()) return;
        double value = share.getAsDouble();
        if (value >= 0 && value <= 1) probeSessionShare = value;
    }
    public static double probeSessionShare() { return probeSessionShare; }
    /** Velocity: the connection probe's counts window, sent with the network signals. */
    public static void attachProbeCounts(com.github.gerolndnr.connectionguard.core.probe.ProbeCounts counts) { probeCounts = counts; }
    static com.github.gerolndnr.connectionguard.core.probe.ProbeCounts probeCounts() { return probeCounts; }
    public static synchronized boolean isLinked() { return current != null && current.claimed; }

    /** Tests: run one loop iteration synchronously instead of waiting for the scheduler. */
    static void runOnceForTest() { CloudSync sync; synchronized (CloudSync.class) { sync = current; } if (sync != null) sync.tick(); }
    static CloudRecorder recorderForTest() { synchronized (CloudSync.class) { return current == null ? null : current.recorder; } }

    static Path disabledMarker(Path dataDir) { return dataDir.resolve("cloud").resolve("disabled"); }

    /** Persists the operator's choice so it survives restarts, then applies it immediately. */
    public static String setDisabledByCommand(boolean disabled) throws IOException {
        synchronized (ConnectionGuard.class) {
        if (dataDirectory == null) throw new IllegalStateException("Cloud is not initialised yet.");
        Path marker = disabledMarker(dataDirectory);
        if (disabled) { Files.createDirectories(marker.getParent()); if (!Files.exists(marker)) Files.write(marker, new byte[0]); }
        else Files.deleteIfExists(marker);
        start(dataDirectory, lastConfig, lastPlatform, lastPlatformVersion, lastPluginVersion, lastLog);
        if (disabled) return "Connection Guard Cloud is off and stays off after restarts. Nothing is sent.";
        if (current == null) return "Cloud stays off: " + (lastSettings == null ? "invalid cloud settings" : lastSettings.disabledBy) + ".";
        return "Connection Guard Cloud is on. The first sync happens within a minute.";
        }
    }

    private static String safeLabel(String value, int max) {
        return clip(value.replaceAll("[\\p{Cntrl}\\p{Cf}]", ""), max);
    }

    private static String clip(String value, int max) {
        if (value == null || value.isEmpty()) return "unknown";
        return value.length() > max ? value.substring(0, max) : value;
    }
}
