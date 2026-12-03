package com.github.gerolndnr.connectionguard.core.startup;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.cloud.CloudConsole;
import com.github.gerolndnr.connectionguard.core.cloud.CloudSync;
import com.github.gerolndnr.connectionguard.core.config.ProviderConfiguration;
import com.github.gerolndnr.connectionguard.core.local.IntelSettings;
import com.github.gerolndnr.connectionguard.core.local.IntelSnapshot;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import com.github.gerolndnr.connectionguard.core.startup.ConsoleLine.Style;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * The console's first impression. A new installation gets one calm block, printed once the server is up and its
 * personal dashboard link is ready; every later start gets one status line. Nothing is printed twice, and no link
 * is printed before it carries this server's code.
 */
public final class StartupConsole implements CloudConsole, com.github.gerolndnr.connectionguard.core.update.UpdateConsole {
    /** How long a new installation's block waits for its personal link before it is printed without one. */
    static long linkWaitMillis = 10_000;
    private static final List<ConsoleLine> NONE = Collections.emptyList();
    private static StartupConsole current; // guarded by StartupConsole.class

    /** What this start protects with, read once from the activated configuration. */
    public static final class Facts {
        final String version;
        final boolean firstStart, observe, hostingRefused, intel, tor;
        final int services;
        public Facts(String version, boolean firstStart, boolean observe, boolean hostingRefused, boolean intel, boolean tor, int services) {
            this.version = version == null || version.isEmpty() ? "" : version; this.firstStart = firstStart; this.observe = observe;
            this.hostingRefused = hostingRefused; this.intel = intel; this.tor = tor; this.services = services;
        }
        public static Facts of(String version, boolean firstStart, ProviderConfiguration draft) {
            int services = 0;
            for (String key : draft.keys) if (!key.equals(IntelSnapshot.ID) && !key.startsWith("local.")) services++;
            boolean intel = draft.intelSettings.enabled;
            return new Facts(version, firstStart, draft.settings.observe, intel && draft.intelSettings.hosting == IntelSettings.Hosting.BLOCK,
                    intel, ConnectionGuard.torLayer(), services);
        }
    }

    private final Facts facts;
    private final MessageCatalog messages;
    private final Consumer<List<ConsoleLine>> out;
    // All state below is guarded by this.
    private ScheduledExecutorService timer;
    private ScheduledFuture<?> waiting;
    private boolean ready, printed, closed;
    private boolean cloudOn, privacyDue, errorReports, linked;
    private String offReason, host = "api.connectionguard.net", linkedName;
    private String link;
    private final List<ConsoleLine> held = new ArrayList<>();
    private com.github.gerolndnr.connectionguard.core.update.Updates.Startup updates;
    private com.github.gerolndnr.connectionguard.core.update.Updates.Offer laterOffer;
    private final List<String> upgradeNotes = new ArrayList<>();

    private StartupConsole(Facts facts, MessageCatalog messages, Consumer<List<ConsoleLine>> out) {
        this.facts = facts; this.messages = messages; this.out = out;
    }

    /**
     * Installs the presentation for this enable; call it before CloudSync.start. The output consumer prints the lines
     * in order and may hop to the platform's own thread. Replaces any previous presentation.
     */
    public static StartupConsole begin(Facts facts, MessageCatalog messages, Consumer<List<ConsoleLine>> out) {
        StartupConsole next = new StartupConsole(facts, messages, out), previous;
        synchronized (StartupConsole.class) { previous = current; current = next; }
        if (previous != null) previous.close();
        CloudSync.setConsole(next);
        com.github.gerolndnr.connectionguard.core.update.Updates.attach(next);
        return next;
    }

    /** The server has finished starting: the first tick on Bukkit, after initialisation on the proxies. */
    public static void ready() {
        StartupConsole console;
        synchronized (StartupConsole.class) { console = current; }
        if (console != null) console.emit(console.markReady());
    }

    /**
     * A one-time note about what an upgrade changed for this server. Printed once under the status line instead of a
     * WARN of its own; false when no presentation will print it (then the caller logs it).
     */
    public static boolean upgradeNote(String text) {
        StartupConsole console;
        synchronized (StartupConsole.class) { console = current; }
        if (console == null) return false;
        synchronized (console) {
            if (console.closed || console.printed) return false;
            console.upgradeNotes.add(text);
            return true;
        }
    }

    public static void shutdown() {
        StartupConsole console;
        synchronized (StartupConsole.class) { console = current; current = null; }
        if (console != null) console.close();
    }

    private synchronized void close() {
        closed = true;
        if (timer != null) timer.shutdownNow();
        timer = null;
    }

    // ---- Cloud facts ----------------------------------------------------------------------------------------------

    @Override public void off(String reason) { emit(cloudOff(reason)); }
    @Override public void on(String host, boolean privacyNotice, boolean errorReports) { emit(cloudOn(host, privacyNotice, errorReports)); }
    @Override public void link(String url) { emit(cloudLink(url)); }
    @Override public void linked(String networkName, boolean justLinked) { emit(cloudLinked(networkName, justLinked)); }

    private synchronized List<ConsoleLine> cloudOff(String reason) {
        if (closed) return NONE;
        cloudOn = false; offReason = reason == null ? "off" : reason; link = null; linked = false;
        return settleFirstStart();
    }

    private synchronized List<ConsoleLine> cloudOn(String endpointHost, boolean privacyNotice, boolean reports) {
        if (closed) return NONE;
        cloudOn = true; offReason = null; host = endpointHost; errorReports = reports;
        if (!privacyNotice) return NONE;
        // A new installation's block carries the disclosure; otherwise it stands on its own, once.
        if (facts.firstStart && !printed) { privacyDue = true; return NONE; }
        return hold(privacy(true));
    }

    private synchronized List<ConsoleLine> cloudLink(String url) {
        if (closed) return NONE;
        link = url; linked = false;
        if (!printed) return settleFirstStart();
        return Collections.singletonList(linkLine(url));
    }

    private synchronized List<ConsoleLine> cloudLinked(String networkName, boolean justLinked) {
        if (closed) return NONE;
        linked = true; linkedName = networkName; link = null;
        if (!printed) return settleFirstStart();
        return Collections.singletonList(justLinked
                ? line().add(messages.text("startup.just-linked", name()), Style.TEXT).build()
                : line().add(messages.text("startup.linked-line", name()), Style.MUTED).build());
    }

    // ---- update facts ---------------------------------------------------------------------------------------------

    @Override public synchronized void startup(com.github.gerolndnr.connectionguard.core.update.Updates.Startup facts) { updates = facts; }
    @Override public void available(com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer) { emit(updateAvailable(offer)); }
    @Override public void prepared(String version, String mechanismKey) {
        emit(preparedLine(version, mechanismKey));
    }

    private synchronized List<ConsoleLine> updateAvailable(com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer) {
        if (closed) return NONE;
        if (!printed) { laterOffer = offer; return NONE; }
        if (offer.withdrawn) return Collections.singletonList(withdrawnLine(offer));
        return Collections.singletonList(line().add(messages.text(offer.urgent() ? "startup.update-later-urgent" : "startup.update-later",
                offer.version, offer.current), offer.urgent() ? Style.ATTENTION : Style.MUTED).build());
    }

    private synchronized List<ConsoleLine> preparedLine(String version, String mechanismKey) {
        if (closed) return NONE;
        return hold(Collections.singletonList(line().add(messages.text("startup.update-prepared", version, messages.getString(mechanismKey)), Style.MUTED).build()));
    }

    private com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer() {
        if (laterOffer != null) return laterOffer;
        return updates == null ? null : updates.offer;
    }

    private ConsoleLine withdrawnLine(com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer) {
        return line().add(messages.text("startup.update-withdrawn", offer.withdrawnReason, offer.version), Style.ATTENTION).build();
    }

    /** Lines that follow the status line: what an update changed, and what needs the operator. */
    private List<ConsoleLine> updateLines() {
        List<ConsoleLine> lines = new ArrayList<>();
        com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer = offer();
        if (offer != null && offer.withdrawn) lines.add(withdrawnLine(offer));
        if (updates != null) {
            if (updates.notApplied != null) lines.add(line().add(messages.text("startup.update-not-applied", updates.notApplied), Style.ATTENTION).build());
            if (!updates.duplicates.isEmpty())
                lines.add(line().add(messages.text("startup.update-duplicates", String.join(", ", updates.duplicates)), Style.ATTENTION).build());
            if (updates.updatedFrom != null) {
                ConsoleLine.Builder news = line().add(messages.getString("startup.updated-notes"), Style.MUTED);
                if (!updates.newOptions.isEmpty())
                    news.add(" · ", Style.MUTED).add(messages.text("startup.update-options", String.join(", ", updates.newOptions)), Style.MUTED);
                lines.add(news.build());
            }
        }
        if (!upgradeNotes.isEmpty()) {
            lines.add(line().add(messages.getString("startup.upgrade-notes"), Style.MUTED).build());
            for (String note : upgradeNotes) lines.add(line().add("  · " + note, Style.MUTED).build());
            upgradeNotes.clear();
        }
        return lines;
    }

    // ---- when to print --------------------------------------------------------------------------------------------

    private synchronized List<ConsoleLine> markReady() {
        if (closed || ready) return NONE;
        ready = true;
        if (facts.firstStart) {
            List<ConsoleLine> lines = settleFirstStart();
            if (!printed) waitForLink();
            return lines;
        }
        printed = true;
        List<ConsoleLine> lines = new ArrayList<>(status());
        lines.addAll(held); held.clear();
        return lines;
    }

    /** A new installation's block, once the server is up and the dashboard state is settled; restarts wait for ready. */
    private List<ConsoleLine> settleFirstStart() {
        if (!facts.firstStart || !ready || printed) return NONE;
        if (offReason == null && !linked && link == null) return NONE;
        return welcome();
    }

    private void waitForLink() {
        timer = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "ConnectionGuard-startup"); thread.setDaemon(true); return thread;
        });
        waiting = timer.schedule(() -> emit(timedOut()), linkWaitMillis, TimeUnit.MILLISECONDS);
    }

    private synchronized List<ConsoleLine> timedOut() {
        if (closed || printed) return NONE;
        return welcome();
    }

    private List<ConsoleLine> hold(List<ConsoleLine> lines) {
        if (printed) return lines;
        held.addAll(lines);
        return NONE;
    }

    private void emit(List<ConsoleLine> lines) {
        if (lines.isEmpty()) return;
        try { out.accept(lines); }
        catch (RuntimeException | LinkageError unavailable) {
            for (ConsoleLine line : lines) ConnectionGuard.getLogger().log(Level.INFO, line.plain());
        }
    }

    // ---- what to print --------------------------------------------------------------------------------------------

    /** The first start: what protects the server now, its personal dashboard link, and what is sent. */
    private List<ConsoleLine> welcome() {
        printed = true;
        // Never interrupt: this may run on the timer's own thread, which then prints the block.
        if (waiting != null) waiting.cancel(false);
        if (timer != null) timer.shutdown();
        waiting = null; timer = null;
        List<ConsoleLine> lines = new ArrayList<>();
        lines.add(ConsoleLine.blank());
        lines.add(line().add("  ", Style.MUTED).add(messages.getString("startup.name"), Style.BRAND).add(version(), Style.MUTED).build());
        // The headline never promises protection that no source provides.
        if (!detects()) lines.add(line().add("  " + messages.getString("startup.headline-unchecked"), Style.ATTENTION).build());
        else lines.add(line().add("  " + messages.getString(facts.observe ? "startup.headline-observe" : "startup.headline"), Style.TEXT).build());
        lines.add(ConsoleLine.blank());
        Table table = new Table();
        table.row("startup.label-mode", mode(), Style.TEXT);
        if (detects()) table.row("startup.label-detection", detection(), Style.TEXT);
        else table.row("startup.label-detection", messages.getString("startup.detection-none"), Style.ATTENTION);
        if (offReason != null) {
            table.row("startup.label-dashboard", messages.text("startup.dashboard-off", offReason), Style.MUTED);
        } else if (linked) {
            table.row("startup.label-dashboard", messages.text("startup.dashboard-linked", name()), Style.TEXT);
            table.more(messages.getString("startup.dashboard-linked-detail"), Style.MUTED);
        } else if (link != null) {
            table.row("startup.label-dashboard", link, Style.LINK);
            table.more(messages.getString("startup.dashboard-value"), Style.TEXT);
            table.more(messages.getString("startup.dashboard-validity"), Style.MUTED);
        } else {
            table.row("startup.label-dashboard", messages.text("startup.dashboard-waiting", host), Style.MUTED);
            table.more(messages.getString("startup.dashboard-waiting-command"), Style.MUTED);
        }
        if (privacyDue && offReason == null) {
            List<ConsoleLine> privacy = privacy(false);
            table.row("startup.label-privacy", privacy.get(0).plain(), Style.MUTED);
            for (ConsoleLine more : privacy.subList(1, privacy.size())) table.more(more.plain(), Style.MUTED);
            privacyDue = false;
        }
        com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer = offer();
        if (offer != null && !offer.withdrawn)
            table.row("startup.label-update", messages.text(offer.urgent() ? "startup.update-security" : "startup.update-available", offer.version),
                    offer.urgent() ? Style.ATTENTION : Style.TEXT);
        table.row("startup.label-help", messages.getString("startup.help"), Style.MUTED);
        lines.addAll(table.lines());
        lines.add(ConsoleLine.blank());
        lines.addAll(updateLines());
        lines.addAll(held); held.clear();
        return lines;
    }

    /** Every later start: one line, plus the link while this server is not linked. */
    private List<ConsoleLine> status() {
        List<ConsoleLine> lines = new ArrayList<>();
        ConsoleLine.Builder status = line().add(messages.getString("startup.name"), Style.BRAND).add(version(), Style.MUTED)
                .add(" · ", Style.MUTED);
        if (!detects()) status.add(messages.getString("startup.status-unchecked"), Style.ATTENTION);
        else status.add(messages.getString(facts.observe ? "startup.status-observe" : "startup.status-enforce"), Style.TEXT);
        if (offReason != null) status.add(" · ", Style.MUTED).add(messages.getString("startup.status-cloud-off"), Style.MUTED);
        else if (linked) status.add(" · ", Style.MUTED).add(messages.text("startup.status-linked", name()), Style.MUTED);
        if (updates != null && updates.updatedFrom != null) status.add(" · ", Style.MUTED).add(messages.text("startup.updated-from", updates.updatedFrom), Style.MUTED);
        com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer = offer();
        if (offer != null && !offer.withdrawn) status.add(" · ", Style.MUTED)
                .add(messages.text(offer.urgent() ? "startup.update-security" : "startup.update-available", offer.version), offer.urgent() ? Style.ATTENTION : Style.MUTED);
        lines.add(status.build());
        if (offReason == null && !linked && link != null) lines.add(linkLine(link));
        lines.addAll(updateLines());
        return lines;
    }

    private ConsoleLine linkLine(String url) {
        String template = messages.getString("startup.link-line");
        int at = template.indexOf("{0}");
        if (at < 0) return line().add(template + " " + url, Style.MUTED).build();
        return line().add(template.substring(0, at), Style.MUTED).add(url, Style.LINK).add(template.substring(at + 3), Style.MUTED).build();
    }

    private List<ConsoleLine> privacy(boolean standalone) {
        List<ConsoleLine> lines = new ArrayList<>();
        String reports = errorReports ? messages.getString("startup.privacy-errors") : "";
        String prefix = standalone ? messages.getString("startup.name") + " · " : "";
        lines.add(line().add(prefix + messages.text("startup.privacy-1", reports), Style.MUTED).build());
        lines.add(line().add(messages.text("startup.privacy-2", host), Style.MUTED).build());
        lines.add(line().add(messages.getString("startup.privacy-3"), Style.MUTED).build());
        return lines;
    }

    private String mode() {
        if (facts.observe) return messages.getString("startup.mode-observe");
        return messages.getString(facts.hostingRefused ? "startup.mode-enforce-hosting" : "startup.mode-enforce");
    }

    private boolean detects() { return facts.intel || facts.tor || facts.services > 0; }

    private String detection() {
        List<String> parts = new ArrayList<>();
        if (facts.intel) parts.add(messages.getString("startup.detection-intel"));
        if (facts.tor) parts.add(messages.getString("startup.detection-tor"));
        if (facts.services == 1) parts.add(messages.getString("startup.detection-service"));
        else if (facts.services > 1) parts.add(messages.text("startup.detection-services", facts.services));
        return String.join(", ", parts);
    }

    private String version() { return facts.version.isEmpty() ? "" : "  " + facts.version; }
    private String name() { return linkedName == null ? messages.getString("startup.network-unnamed") : linkedName; }

    private static ConsoleLine.Builder line() { return ConsoleLine.line(); }

    /** Labels in one column, values aligned after the longest label of this language. */
    private final class Table {
        private final List<String[]> rows = new ArrayList<>();
        private final List<Style> styles = new ArrayList<>();
        void row(String labelKey, String value, Style style) { rows.add(new String[]{messages.getString(labelKey), value}); styles.add(style); }
        void more(String value, Style style) { rows.add(new String[]{"", value}); styles.add(style); }
        List<ConsoleLine> lines() {
            int width = 0;
            for (String[] row : rows) width = Math.max(width, row[0].length());
            List<ConsoleLine> lines = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                String label = rows.get(i)[0];
                StringBuilder padded = new StringBuilder("  ").append(label);
                for (int n = label.length(); n < width + 3; n++) padded.append(' ');
                lines.add(line().add(padded.toString(), Style.MUTED).add(rows.get(i)[1], styles.get(i)).build());
            }
            return lines;
        }
    }
}
