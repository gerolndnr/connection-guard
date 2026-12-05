package com.github.gerolndnr.connectionguard.core.update;

import com.github.gerolndnr.connectionguard.core.notice.ChatLine;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.messages.ChatWidth;
import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.cloud.CloudSync;
import okhttp3.HttpUrl;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Tells the operator about new releases and, on request, prepares one for the next start.
 *
 * <p>The release list is signed with the release key (see {@link ReleaseTrust}) and fetched only over connections the
 * server already makes: from the Intel host when Intel is on, else from the Cloud endpoint, else not at all unless the
 * operator runs /cg update check. Nothing is downloaded unless the operator runs /cg update install or chose automatic
 * preparation. Nothing ever restarts the server. Runs on its own thread, never on a login.
 */
public final class Updates {
    public static final String PERMISSION_COMMAND = "connectionguard.command.update";
    public static final String PERMISSION_NOTIFY = "connectionguard.notify.update";
    /** Development only: a loopback release host (http://127.0.0.1:PORT/) and the PEM file of its test key. */
    public static final String PROPERTY_ENDPOINT = "connectionguard.updates.endpoint";
    public static final String PROPERTY_TRUST_KEY = "connectionguard.updates.trust-key";
    static final String INTEL_HOST = "https://intel.connectionguard.net/";
    static final String RELEASES_PAGE = "https://github.com/gerolndnr/connection-guard/releases";
    static long firstCheckMillis = 30_000, intervalMillis = 12L * 60 * 60 * 1000;

    public enum Role { SERVER, PROXY }

    /** What a platform hands over at enable. */
    public static final class Platform {
        final Path dataDir;
        final Function<String, Object> config;
        final UpdateInstaller installer;
        final String running;
        final Role role;
        final Logger logger;
        public Platform(Path dataDir, Function<String, Object> config, UpdateInstaller installer, String running, Role role, Logger logger) {
            this.dataDir = dataDir; this.config = config; this.installer = installer; this.running = running; this.role = role; this.logger = logger;
        }
    }

    /** A release this server should know about. */
    public static final class Offer {
        public final String version, current;
        public final ReleaseIndex.Severity severity;
        /** The running version was withdrawn; {@link #version} is the one to install instead (it may be older). */
        public final boolean withdrawn;
        public final String withdrawnReason;
        /** The release needs a newer Java than this server runs; it can be read about, not installed. */
        public final int minJava;
        public final boolean javaTooOld;
        public Offer(String version, String current, ReleaseIndex.Severity severity, boolean withdrawn, String withdrawnReason, int minJava, boolean javaTooOld) {
            this.version = version; this.current = current; this.severity = severity; this.withdrawn = withdrawn; this.withdrawnReason = withdrawnReason;
            this.minJava = minJava; this.javaTooOld = javaTooOld;
        }
        public boolean urgent() { return withdrawn || severity.urgent(); }
    }

    /** What the console can say at start, before any network request. */
    public static final class Startup {
        public final String updatedFrom, notApplied;
        public final List<String> duplicates, newOptions;
        public final Offer offer;
        public Startup(String updatedFrom, String notApplied, List<String> duplicates, List<String> newOptions, Offer offer) {
            this.updatedFrom = updatedFrom; this.notApplied = notApplied; this.duplicates = duplicates; this.newOptions = newOptions; this.offer = offer;
        }
    }

    /** A staff notice after join, already in the operator's language; buttons run /cg update and /cg update install. */
    public static final class StaffNotice {
        public final String version, text, hover, notes, notesHover, install, installHover;
        public final boolean urgent;
        StaffNotice(MessageCatalog messages, String version, String text, String hover, boolean urgent) {
            this.version = version; this.text = text; this.hover = hover; this.urgent = urgent;
            this.notes = messages.text("update.staff-notes"); this.notesHover = messages.text("update.staff-hover-notes");
            this.install = messages.text("update.staff-install"); this.installHover = messages.text("update.staff-hover-install");
        }

        /**
         * The notice in the chat: the shield and the text, then What is new and, with {@code install}, Prepare update.
         * The buttons stay on the text's line when it fits the chat, otherwise they get the line below.
         */
        public List<ChatLine> lines(boolean install) {
            String colour = urgent ? Lines.ATTENTION : Lines.TEXT;
            String shown = colour + ChatWidth.fit(Lines.clean(text), ChatWidth.CHAT - ChatWidth.width(ChatLine.MARK));
            String detail = shown.endsWith(ChatWidth.ELLIPSIS) ? Lines.clean(text) + "\n" + hover : hover;
            ChatLine.Builder one = ChatLine.builder().mark().text(shown, detail);
            if (buttons(ChatLine.builder().mark().text(shown, detail), install).width() <= ChatWidth.CHAT)
                return Collections.singletonList(buttons(one, install).build());
            return Arrays.asList(one.build(), buttons(ChatLine.builder().indent(), install).build());
        }

        private ChatLine.Builder buttons(ChatLine.Builder line, boolean install) {
            line.run(notes, notesHover, "cg update");
            return install ? line.run(this.install, installHover, "cg update install") : line;
        }
    }

    private static volatile Updates current;

    private final Platform platform;
    private final Path dir;
    private final UpdateState state;
    private final Version running;
    private final ReleaseTrust trust;
    private final HttpUrl override;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final Startup startup;
    private volatile UpdateSettings settings;
    private volatile ReleaseIndex index;
    private volatile UpdateConsole console;
    private volatile String announced;
    private volatile String lastProblem;

    private Updates(Platform platform, UpdateSettings settings, ReleaseTrust trust, HttpUrl override) {
        this.platform = platform; this.settings = settings; this.trust = trust; this.override = override;
        this.dir = platform.dataDir.resolve("updates");
        this.state = new UpdateState(dir);
        this.running = Version.running(platform.running);
        try { state.load(); }
        catch (IOException invalid) { platform.logger.warning(text("update.console.state-reset")); }
        this.index = cached();
        this.startup = settle();
        this.executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "ConnectionGuard-updates"); thread.setDaemon(true); return thread;
        });
    }

    // ---- lifecycle ------------------------------------------------------------------------------------------------

    /** Call once per enable, before the startup console begins. Never throws: updates must not stop a start. */
    public static void start(Platform platform) {
        stop();
        try {
            UpdateSettings settings;
            try { settings = UpdateSettings.read(platform.config); }
            catch (IllegalArgumentException invalid) {
                platform.logger.warning(text("update.console.settings-invalid", sentence(invalid.getMessage())));
                settings = new UpdateSettings(true, ReleaseIndex.Channel.STABLE, null);
            }
            HttpUrl override = null;
            ReleaseTrust trust = null;
            String endpoint = System.getProperty(PROPERTY_ENDPOINT);
            if (endpoint != null && !endpoint.trim().isEmpty()) {
                override = HttpUrl.parse(endpoint.trim());
                if (override == null || !override.scheme().equals("http") || !override.host().equals("127.0.0.1"))
                    throw new IllegalArgumentException(PROPERTY_ENDPOINT + " must be http://127.0.0.1:PORT/.");
                // A test key is accepted only together with a loopback release host.
                String key = System.getProperty(PROPERTY_TRUST_KEY);
                if (key != null) trust = ReleaseTrust.fromPem(new String(Files.readAllBytes(Paths.get(key)), StandardCharsets.US_ASCII));
                platform.logger.warning(text("update.console.development-host", override));
            }
            if (trust == null) trust = ReleaseTrust.pinned();
            Updates next = new Updates(platform, settings, trust, override);
            synchronized (Updates.class) { current = next; }
            ConfigReference.write(platform.dataDir, platform.running);
            next.executor.scheduleWithFixedDelay(() -> next.check(false, null), firstCheckMillis, intervalMillis, TimeUnit.MILLISECONDS);
        } catch (IOException | RuntimeException unavailable) {
            platform.logger.warning(text("update.console.unavailable", problem(unavailable, null)));
        }
    }

    /** /cg reload, before anything is applied: throws when updates.* is invalid. */
    public static void validate(Function<String, Object> config) { UpdateSettings.read(config); }

    /** /cg reload: re-reads updates.* only. */
    public static void reload(Function<String, Object> config) {
        Updates updates = current;
        if (updates == null) return;
        updates.settings = UpdateSettings.read(config);
    }

    /** The presentation that prints update facts; it receives the startup facts right away. */
    public static void attach(UpdateConsole presentation) {
        Updates updates = current;
        if (updates == null) return;
        updates.console = presentation;
        if (presentation != null) presentation.startup(updates.startup);
    }

    public static void stop() {
        Updates previous;
        synchronized (Updates.class) { previous = current; current = null; }
        if (previous != null) previous.executor.shutdownNow();
    }

    /**
     * The very last step of the plugin's shutdown: proxies swap their JAR here. Problems are reported through the
     * logger because the console presentation is gone by now.
     */
    public static void shutdown() {
        Updates updates;
        synchronized (Updates.class) { updates = current; current = null; }
        if (updates == null) return;
        updates.executor.shutdownNow();
        UpdateState.Staged staged = updates.state.staged;
        if (staged != null) updates.platform.installer.shutdown(staged.sha256, jar -> updates.platform.logger.warning(
                text("update.console.replace-failed", staged.version, jar, RELEASES_PAGE + "/tag/" + staged.version)));
    }

    // ---- startup facts --------------------------------------------------------------------------------------------

    private Startup settle() {
        String updatedFrom = null, notApplied = null;
        UpdateState.Staged staged = state.staged;
        if (staged != null && running != null) {
            if (running.toString().equals(staged.version)) updatedFrom = staged.from;
            else notApplied = staged.version;
            try { platform.installer.unstage(staged.sha256); } catch (IOException ignored) { /* stale copy; harmless */ }
            state.staged = null;
        } else if (state.lastRun != null && running != null) {
            Version last = Version.running(state.lastRun);
            if (last != null && running.newerThan(last)) updatedFrom = state.lastRun;
        }
        if (running != null) state.lastRun = running.toString();
        save();
        List<String> options = new ArrayList<>();
        Version from = updatedFrom == null ? null : Version.running(updatedFrom);
        if (from != null && index != null && running != null)
            for (ReleaseIndex.Release release : index.between(from, running))
                for (ReleaseIndex.ConfigChange change : release.config)
                    if (platform.config.apply(change.key) == null && !options.contains(change.key + " (" + change.defaultValue + ")") && options.size() < 4)
                        options.add(change.key + " (" + change.defaultValue + ")");
        List<String> duplicates = DuplicateJars.find(platform.installer.runningJar());
        return new Startup(updatedFrom, notApplied, duplicates, options, settings.notify ? offer() : null);
    }

    private ReleaseIndex cached() {
        try {
            Path list = dir.resolve("releases.json"), signature = dir.resolve("releases.json.sig");
            if (!Files.isRegularFile(list, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(signature, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(list) > ReleaseIndex.MAX_BYTES || Files.size(signature) > 256) return null;
            byte[] bytes = Files.readAllBytes(list);
            trust.verify(bytes, Files.readAllBytes(signature));
            ReleaseIndex parsed = ReleaseIndex.parse(bytes);
            return parsed.issued >= state.issued ? parsed : null;
        } catch (IOException | RuntimeException unusable) { return null; }
    }

    // ---- checking -------------------------------------------------------------------------------------------------

    enum Source { INTEL, CLOUD, OVERRIDE, NONE }

    private Source source(boolean explicit) {
        if (override != null) return Source.OVERRIDE;
        if (ConnectionGuard.getActiveDraft() != null && ConnectionGuard.getActiveDraft().intelSettings.enabled) return Source.INTEL;
        if (CloudSync.endpoint().isPresent()) return Source.CLOUD;
        return explicit ? Source.INTEL : Source.NONE;
    }

    private HttpUrl base(Source source) {
        switch (source) {
            case OVERRIDE: return override;
            case INTEL: return HttpUrl.parse(INTEL_HOST);
            case CLOUD:
                URI endpoint = CloudSync.endpoint().orElse(null);
                HttpUrl cloud = endpoint == null ? null : HttpUrl.get(endpoint);
                return cloud == null || !cloud.scheme().equals("https") ? null : cloud.newBuilder().encodedPath("/v1/").build();
            default: return null;
        }
    }

    /** Fetches and verifies the release list; reports to {@code reply} when the operator asked. */
    void check(boolean explicit, Consumer<String> reply) {
        String host = null;
        try {
            Source source = source(explicit);
            HttpUrl base = base(source);
            if (base == null) { if (reply != null) reply.accept(text("update.check-off")); return; }
            host = base.host();
            UpdateDownloader downloader = downloader(base.host());
            byte[] list = downloader.small(base.newBuilder().addPathSegment("releases.json").build(), ReleaseIndex.MAX_BYTES);
            byte[] signature = downloader.small(base.newBuilder().addPathSegment("releases.json.sig").build(), 256);
            trust.verify(list, signature);
            ReleaseIndex parsed;
            try { parsed = ReleaseIndex.parse(list); }
            catch (IllegalArgumentException invalid) { throw new UpdateProblem("update.problem.list-invalid"); }
            lastProblem = null;
            synchronized (state) {
                if (parsed.issued < state.issued) throw new UpdateProblem("update.problem.list-older");
                if (parsed.issued > state.issued || index == null) {
                    Files.createDirectories(dir);
                    write(dir.resolve("releases.json"), list); write(dir.resolve("releases.json.sig"), signature);
                    state.issued = parsed.issued; index = parsed; save();
                }
            }
            Offer offer = offer();
            if (reply != null) { describe(reply); return; }
            if (offer != null && settings.notify && !offer.version.equals(announced)) {
                announced = offer.version;
                UpdateConsole presentation = console;
                if (presentation != null) presentation.available(offer);
            }
            autoPrepare(offer);
        } catch (IOException | RuntimeException failed) {
            lastProblem = problem(failed, host);
            if (reply != null) reply.accept(text("update.check-failed", lastProblem));
        }
    }

    /** What went wrong, as a clause in the operator's language (no final period); {@code host} names the release host. */
    static String problem(Throwable failed, String host) {
        if (failed instanceof UpdateProblem) { UpdateProblem known = (UpdateProblem) failed; return text(known.key, known.args); }
        String where = host == null || host.isEmpty() ? text("update.problem.release-host") : host;
        if (failed instanceof java.io.InterruptedIOException) return text("update.problem.timeout", where);
        if (failed instanceof java.net.UnknownHostException || failed instanceof java.net.ConnectException
                || failed instanceof java.net.NoRouteToHostException) return text("update.problem.unreachable", where);
        if (failed instanceof javax.net.ssl.SSLException) return text("update.problem.tls", where);
        if (failed instanceof java.nio.file.FileSystemException) {
            String file = ((java.nio.file.FileSystemException) failed).getFile();
            return text("update.problem.file", file == null ? "plugins/ConnectionGuard/updates" : file);
        }
        String detail = failed.getMessage() == null ? "" : ": " + sentence(failed.getMessage());
        return text("update.problem.other", failed.getClass().getSimpleName() + detail);
    }

    /** A problem as a clause inside a reply: no trailing period, no colour codes. */
    static String sentence(String problem) {
        String clean = Lines.clean(problem).trim();
        while (clean.endsWith(".")) clean = clean.substring(0, clean.length() - 1).trim();
        return clean;
    }

    private UpdateDownloader downloader(String listHost) {
        Set<String> hosts = new HashSet<>(UpdateDownloader.DOWNLOAD_HOSTS);
        hosts.add(listHost);
        return new UpdateDownloader(hosts, override != null, "ConnectionGuard/" + platform.running + " (update check)");
    }

    /** The release to tell about: a newer one on the chosen channel, or a replacement when this version was withdrawn. */
    Offer offer() {
        ReleaseIndex list = index;
        if (list == null || running == null) return null;
        Optional<ReleaseIndex.Release> mine = list.find(running);
        if (mine.isPresent() && mine.get().withdrawn()) {
            ReleaseIndex.Release withdrawn = mine.get();
            ReleaseIndex.Release instead = withdrawn.use == null ? null : list.find(withdrawn.use).orElse(null);
            if (instead == null) instead = list.latest(settings.channel).orElse(null);
            if (instead != null && !instead.version.equals(running))
                return new Offer(instead.version.toString(), running.toString(), ReleaseIndex.Severity.CRITICAL, true,
                        withdrawn.withdrawnReason(language()), instead.minJava, instead.minJava > javaVersion());
        }
        ReleaseIndex.Release latest = list.latest(settings.channel).orElse(null);
        if (latest == null || !latest.version.newerThan(running)) return null;
        ReleaseIndex.Severity severity = ReleaseIndex.Severity.NORMAL;
        for (ReleaseIndex.Release between : list.between(running, latest.version))
            if (between.severity.ordinal() > severity.ordinal()) severity = between.severity;
        return new Offer(latest.version.toString(), running.toString(), severity, false, null, latest.minJava, latest.minJava > javaVersion());
    }

    private void autoPrepare(Offer offer) {
        if (offer == null || offer.javaTooOld || platform.installer.runningJar() == null) return;
        UpdateState.Auto auto = effectiveAuto();
        if (auto == UpdateState.Auto.OFF || auto == UpdateState.Auto.SECURITY && !offer.urgent()) return;
        UpdateState.Staged staged = state.staged;
        if (staged != null && staged.version.equals(offer.version)) return;
        String result = prepare(offer.version);
        if (result == null) {
            UpdateConsole presentation = console;
            if (presentation != null) presentation.prepared(offer.version, platform.installer.mechanism());
        } else platform.logger.warning(result);
    }

    UpdateState.Auto effectiveAuto() {
        UpdateSettings s = settings;
        if (s.auto != null) return s.auto;
        return state.auto == null ? UpdateState.Auto.OFF : state.auto;
    }

    // ---- preparing ------------------------------------------------------------------------------------------------

    /** Downloads, verifies and stages {@code version}; null on success, else the reason in the operator's language. */
    private String prepare(String version) {
        if (!busy.compareAndSet(false, true)) return text("update.busy");
        try {
            ReleaseIndex list = index;
            ReleaseIndex.Release release = list == null ? null : list.find(Version.parse(version)).orElse(null);
            if (release == null) return text("update.none");
            Path jar = platform.installer.runningJar();
            if (jar == null) return text("update.manual", RELEASES_PAGE + "/tag/" + version);
            if (release.minJava > javaVersion()) return text("update.java", version, release.minJava, javaVersion());
            UpdateState.Staged staged = state.staged;
            if (staged != null && staged.version.equals(version) && platform.installer.staged(staged.sha256)) return null;
            Path downloads = dir.resolve("downloads");
            Path verified;
            String host = release.jar.urls.isEmpty() ? "" : HttpUrl.get(release.jar.urls.get(0)).host();
            try { verified = downloader(host).jar(release.jar, downloads); }
            catch (UpdateDownloader.Mismatch mismatch) { return text("update.mismatch"); }
            catch (IOException failed) { return text("update.download-failed", problem(failed, host), RELEASES_PAGE + "/tag/" + version); }
            try {
                backup(jar);
                if (staged != null) platform.installer.unstage(staged.sha256);
                platform.installer.stage(verified);
                state.staged = new UpdateState.Staged(version, release.jar.sha256, running == null ? platform.running : running.toString(), System.currentTimeMillis(), false);
                save();
            } finally { Files.deleteIfExists(verified); }
            return null;
        } catch (IOException | RuntimeException failed) {
            return text("update.stage-failed", problem(failed, null));
        } finally { busy.set(false); }
    }

    /** Keeps exactly one copy of the version that ran before, for /cg update rollback. */
    private void backup(Path jar) throws IOException {
        if (running == null || !Files.isRegularFile(jar, LinkOption.NOFOLLOW_LINKS)) return;
        Path previous = dir.resolve("previous");
        Files.createDirectories(previous);
        Path target = previous.resolve("connection-guard-" + running + ".jar");
        if (!Files.exists(target)) UpdateInstaller.copyAtomically(jar, target);
        try (DirectoryStream<Path> old = Files.newDirectoryStream(previous, "connection-guard-*.jar")) {
            for (Path file : old) if (!file.equals(target)) Files.deleteIfExists(file);
        }
    }

    private Optional<Path> backupFile() {
        Path previous = dir.resolve("previous");
        if (!Files.isDirectory(previous, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(previous, "connection-guard-*.jar")) {
            for (Path file : files) {
                Version version = Version.running(file.getFileName().toString().replaceFirst("^connection-guard-", "").replaceFirst("\\.jar$", ""));
                if (version != null && running != null && !version.equals(running)) return Optional.of(file);
            }
        } catch (IOException unreadable) { return Optional.empty(); }
        return Optional.empty();
    }

    // ---- commands -------------------------------------------------------------------------------------------------

    static Updates current() { return current; }

    /** /cg update */
    public static void status(Consumer<String> reply) {
        Updates updates = current;
        if (updates == null) { reply.accept(text("update.unavailable")); return; }
        updates.describe(reply);
    }

    private void describe(Consumer<String> reply) {
        Offer offer = offer();
        ReleaseIndex list = index;
        if (list == null) {
            // One line: which version runs, why nothing is known, and the one command that helps.
            reply.accept(lastProblem != null ? text("update.status-unknown-failed", platform.running, lastProblem)
                    : source(false) == Source.NONE ? text("update.status-unknown-off", platform.running) : text("update.status-unknown", platform.running));
            return;
        }
        String asOf = java.time.Instant.ofEpochMilli(list.issued).toString().substring(0, 10);
        UpdateState.Staged staged = state.staged;
        if (staged != null) reply.accept(text("update.status-staged", staged.version, text(platform.installer.mechanism())));
        if (offer == null) {
            reply.accept(text("update.status-current", platform.running, asOf));
        } else {
            ReleaseIndex.Release release = list.find(Version.parse(offer.version)).orElse(null);
            if (offer.withdrawn) reply.accept(text("update.status-withdrawn", platform.running, offer.withdrawnReason, offer.version));
            else reply.accept(text("update.status-available", offer.version, platform.running, text("update.severity-" + offer.severity.name().toLowerCase(Locale.ROOT)),
                    release == null ? asOf : release.published));
            if (release != null) for (String note : release.notes(language())) reply.accept("  · " + note);
            List<String> options = new ArrayList<>();
            if (release != null && running != null)
                for (ReleaseIndex.Release between : list.between(running, release.version))
                    for (ReleaseIndex.ConfigChange change : between.config) options.add(change.key + " (" + change.defaultValue + ")");
            if (!options.isEmpty()) reply.accept(text("update.status-options", String.join(", ", options)));
            if (offer.javaTooOld) reply.accept(text("update.java", offer.version, offer.minJava, javaVersion()));
            else if (staged == null || !staged.version.equals(offer.version))
                reply.accept(platform.installer.runningJar() == null ? text("update.manual", RELEASES_PAGE + "/tag/" + offer.version)
                        : text("update.status-install", text(platform.installer.mechanism())));
        }
        reply.accept(text("update.status-auto", text("update.auto-" + effectiveAuto().name().toLowerCase(Locale.ROOT)),
                settings.auto != null ? text("update.auto-config") : text("update.auto-command")));
    }

    /** /cg update check: asks the release host now, even when Intel and Cloud are off. */
    public static void checkNow(Consumer<String> reply) {
        Updates updates = current;
        if (updates == null) { reply.accept(text("update.unavailable")); return; }
        reply.accept(text("update.checking"));
        updates.executor.execute(() -> updates.check(true, reply));
    }

    /** /cg update install */
    public static void install(Consumer<String> reply) {
        Updates updates = current;
        if (updates == null) { reply.accept(text("update.unavailable")); return; }
        Offer offer = updates.offer();
        if (offer == null) { reply.accept(updates.index == null ? text("update.status-unknown", updates.platform.running) : text("update.none")); return; }
        reply.accept(text("update.downloading", offer.version));
        updates.executor.execute(() -> {
            String problem = updates.prepare(offer.version);
            if (problem != null) { reply.accept(problem); return; }
            reply.accept(text("update.prepared", offer.version, text(updates.platform.installer.mechanism())));
        });
    }

    /** /cg update cancel */
    public static void cancel(Consumer<String> reply) {
        Updates updates = current;
        if (updates == null) { reply.accept(text("update.unavailable")); return; }
        updates.executor.execute(() -> {
            UpdateState.Staged staged = updates.state.staged;
            if (staged == null) { reply.accept(text("update.cancel-none")); return; }
            try { updates.platform.installer.unstage(staged.sha256); }
            catch (IOException failed) { reply.accept(text("update.stage-failed", problem(failed, null))); return; }
            updates.state.staged = null; updates.save();
            reply.accept(text("update.cancelled", staged.version, updates.platform.running));
        });
    }

    /** /cg update rollback: prepares the version that ran before, if the release list declares that safe. */
    public static void rollback(Consumer<String> reply) {
        Updates updates = current;
        if (updates == null) { reply.accept(text("update.unavailable")); return; }
        updates.executor.execute(() -> {
            Optional<Path> backup = updates.backupFile();
            if (!backup.isPresent()) { reply.accept(text("update.rollback-none")); return; }
            String name = backup.get().getFileName().toString();
            Version target = Version.running(name.replaceFirst("^connection-guard-", "").replaceFirst("\\.jar$", ""));
            ReleaseIndex list = updates.index;
            ReleaseIndex.Release mine = list == null || updates.running == null ? null : list.find(updates.running).orElse(null);
            if (target == null || mine == null || mine.rollbackSafeTo == null || mine.rollbackSafeTo.newerThan(target)) {
                reply.accept(text("update.rollback-unsafe", updates.platform.running, String.valueOf(target))); return;
            }
            if (updates.platform.installer.runningJar() == null) { reply.accept(text("update.manual", RELEASES_PAGE)); return; }
            try {
                UpdateState.Staged staged = updates.state.staged;
                if (staged != null) updates.platform.installer.unstage(staged.sha256);
                String sha = UpdateDownloader.sha256(backup.get());
                updates.platform.installer.stage(backup.get());
                updates.state.staged = new UpdateState.Staged(target.toString(), sha, updates.platform.running, System.currentTimeMillis(), true);
                updates.save();
                reply.accept(text("update.rollback-prepared", target, text(updates.platform.installer.mechanism())));
            } catch (IOException failed) { reply.accept(text("update.stage-failed", problem(failed, null))); }
        });
    }

    /** /cg update auto off|security|all */
    public static void auto(String mode, Consumer<String> reply) {
        Updates updates = current;
        if (updates == null) { reply.accept(text("update.unavailable")); return; }
        UpdateState.Auto chosen;
        try { chosen = UpdateState.Auto.valueOf(mode.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException invalid) { reply.accept(text("update.usage")); return; }
        if (updates.settings.auto != null) { reply.accept(text("update.auto-locked", updates.settings.auto.name().toLowerCase(Locale.ROOT))); return; }
        updates.state.auto = chosen; updates.save();
        reply.accept(text("update.auto-set-" + chosen.name().toLowerCase(Locale.ROOT)));
        if (chosen != UpdateState.Auto.OFF) updates.executor.execute(() -> updates.autoPrepare(updates.offer()));
    }

    /** /cg update notes [version] */
    public static void notes(String version, Consumer<String> reply) {
        Updates updates = current;
        if (updates == null) { reply.accept(text("update.unavailable")); return; }
        Version wanted = version == null ? updates.running : Version.running(version);
        ReleaseIndex list = updates.index;
        ReleaseIndex.Release release = list == null || wanted == null ? null : list.find(wanted).orElse(null);
        if (release == null) { reply.accept(text("update.notes-missing", String.valueOf(wanted), RELEASES_PAGE)); return; }
        reply.accept(text("update.notes-title", release.version, release.published));
        for (String note : release.notes(updates.language())) reply.accept("  · " + note);
        for (ReleaseIndex.ConfigChange change : release.config)
            reply.accept("  " + change.key + " (" + change.defaultValue + ")" + (change.note(updates.language()).isEmpty() ? "" : ": " + change.note(updates.language())));
        reply.accept(text("update.notes-more", RELEASES_PAGE + "/tag/" + release.version));
    }

    // ---- staff ----------------------------------------------------------------------------------------------------

    /** The notice for a staff member who just joined; at most once per version, daily while urgent. */
    public static Optional<StaffNotice> takeStaffNotice(UUID uuid) {
        Updates updates = current;
        if (updates == null || uuid == null || !updates.settings.notify) return Optional.empty();
        Offer offer = updates.offer();
        if (offer == null) return Optional.empty();
        UpdateState.Staged staged = updates.state.staged;
        if (staged != null && staged.version.equals(offer.version)) return Optional.empty();
        long day = System.currentTimeMillis() / 86_400_000L;
        if (!updates.state.reserveStaff(uuid, offer.version, offer.urgent(), day)) return Optional.empty();
        updates.executor.execute(updates::save);
        String where = text(updates.platform.role == Role.PROXY ? "update.staff-where-proxy" : "update.staff-where-server");
        String key = offer.withdrawn ? "update.staff-withdrawn" : offer.urgent() ? "update.staff-urgent" : "update.staff-available";
        return Optional.of(new StaffNotice(ConnectionGuard.getMessages(), offer.version, text(key, offer.version, where, updates.platform.running),
                text("update.staff-hover", offer.version, updates.platform.running), offer.urgent()));
    }

    public static Role role() { Updates updates = current; return updates == null ? Role.SERVER : updates.platform.role; }

    // ---- helpers --------------------------------------------------------------------------------------------------

    private void save() {
        try { state.save(); }
        catch (IOException unwritable) { platform.logger.warning(text("update.console.state-unsaved")); }
    }

    private static void write(Path target, byte[] bytes) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), ".cg-list-", ".tmp");
        try {
            Files.write(temp, bytes, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
    }

    private String language() { return ConnectionGuard.getMessages().language(); }

    static String text(String key, Object... args) { return ConnectionGuard.getMessages().text(key, args); }

    static int javaVersion() {
        String spec = System.getProperty("java.specification.version", "8");
        try { return spec.startsWith("1.") ? Integer.parseInt(spec.substring(2)) : Integer.parseInt(spec); }
        catch (NumberFormatException unknown) { return 8; }
    }
}
