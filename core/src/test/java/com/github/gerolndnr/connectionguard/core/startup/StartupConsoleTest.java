package com.github.gerolndnr.connectionguard.core.startup;

import com.github.gerolndnr.connectionguard.core.cloud.CloudSync;
import com.github.gerolndnr.connectionguard.core.messages.MessageCatalog;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class StartupConsoleTest {
    private static final String LINK = "https://app.connectionguard.net/link/7KQM-4P2X?src=console";
    private final List<List<ConsoleLine>> printed = new CopyOnWriteArrayList<>();

    @AfterEach void reset() {
        StartupConsole.shutdown();
        CloudSync.setConsole(null);
        StartupConsole.linkWaitMillis = 10_000;
    }

    private StartupConsole begin(boolean firstStart) { return begin(firstStart, false, "en"); }
    private StartupConsole begin(boolean firstStart, boolean observe, String language) {
        return begin(new StartupConsole.Facts("0.6.3", firstStart, observe, true, true, true, 3), language);
    }
    private StartupConsole begin(StartupConsole.Facts facts, String language) {
        return StartupConsole.begin(facts, MessageCatalog.defaults(language), printed::add);
    }
    private List<String> text(int block) { return printed.get(block).stream().map(ConsoleLine::plain).collect(Collectors.toList()); }
    private String all() { return printed.stream().flatMap(List::stream).map(ConsoleLine::plain).collect(Collectors.joining("\n")); }

    @Test void newInstallationPrintsOneBlockOnceTheServerIsUpAndTheLinkIsReady() {
        StartupConsole console = begin(true);
        console.on("api.connectionguard.net");
        console.link(LINK);
        assertTrue(printed.isEmpty(), "nothing before the server has finished starting");
        StartupConsole.ready();
        assertEquals(1, printed.size());
        List<String> block = text(0);
        assertEquals("", block.get(0));
        assertEquals("  Connection Guard  0.6.3", block.get(1));
        assertEquals("  Your server is protected. Every login is checked before the player joins.", block.get(2));
        assertEquals("", block.get(block.size() - 1));
        assertTrue(block.contains("  Mode        Enforce · VPNs, proxies, Tor and hosting networks are refused"), block.toString());
        assertTrue(block.contains("  Detection   Connection Guard Intel, Tor exit list, 3 lookup services"), block.toString());
        assertTrue(block.contains("  Dashboard   " + LINK), block.toString());
        assertFalse(all().contains("Privacy"), "what is sent is in docs/PRIVACY.md, not in the console");
        assertFalse(all().contains("anonymous totals"));
        assertTrue(block.contains("  Help        /cg help · connectionguard.net/guides"), block.toString());
        assertFalse(all().toLowerCase(Locale.ROOT).contains("free"), "the product speaks of value, not price");
        StartupConsole.ready();
        console.on("api.connectionguard.net");
        assertEquals(1, printed.size(), "never twice");
    }

    @Test void theLinkIsTheOnlyAccentInTheBlock() {
        StartupConsole console = begin(true);
        console.on("api.connectionguard.net");
        StartupConsole.ready();
        console.link(LINK);
        List<ConsoleLine.Span> accents = printed.get(0).stream().flatMap(line -> line.spans.stream())
                .filter(span -> span.style == ConsoleLine.Style.LINK).collect(Collectors.toList());
        assertEquals(1, accents.size());
        assertEquals(LINK, accents.get(0).text);
        String legacy = printed.get(0).stream().map(ConsoleLine::legacy).filter(line -> line.contains(LINK)).findFirst().get();
        assertTrue(legacy.contains("§b§n" + LINK + "§r"));
    }

    @Test void valuesLineUpAfterTheLongestLabelInEveryLanguage() {
        for (String language : Arrays.asList("en", "de", "es")) {
            printed.clear();
            StartupConsole console = begin(true, false, language);
            console.on("api.connectionguard.net");
            console.link(LINK);
            StartupConsole.ready();
            List<String> rows = text(0).subList(4, text(0).size() - 1);
            Set<Integer> starts = new HashSet<>();
            for (String row : rows) {
                int at = 2; while (at < row.length() && row.charAt(at) != ' ') at++;
                while (at < row.length() && row.charAt(at) == ' ') at++;
                starts.add(at);
            }
            assertEquals(1, starts.size(), language + ": " + rows);
            for (String row : rows) assertTrue(row.length() <= 110, language + " line too long: " + row);
            StartupConsole.shutdown();
        }
    }

    @Test void withoutAnAnswerTheBlockWaitsBrieflyThenTheLinkFollowsOnItsOwn() throws Exception {
        StartupConsole.linkWaitMillis = 50;
        StartupConsole console = begin(true);
        console.on("api.connectionguard.net");
        StartupConsole.ready();
        for (int i = 0; i < 200 && printed.isEmpty(); i++) Thread.sleep(10);
        assertEquals(1, printed.size());
        assertTrue(all().contains("Your personal link appears here as soon as api.connectionguard.net answers."));
        assertFalse(all().contains("anonymous totals"), "no privacy notice in the console");
        console.link(LINK);
        assertEquals(2, printed.size());
        assertEquals(Collections.singletonList("Link your dashboard: " + LINK + " (valid 24 hours)"), text(1));
    }

    @Test void linkingWhileRunningIsConfirmed() {
        StartupConsole console = begin(true);
        console.on("api.connectionguard.net");
        console.link(LINK);
        StartupConsole.ready();
        console.linked("Skyline Network", true);
        assertEquals(Collections.singletonList("Linked to \"Skyline Network\". Every login now appears in your dashboard."), text(1));
    }

    @Test void aNetworkTokenInstallationIsShownAsLinked() {
        StartupConsole console = begin(true);
        console.on("api.connectionguard.net");
        StartupConsole.ready();
        assertTrue(printed.isEmpty());
        console.linked("Skyline Network", false);
        assertTrue(text(0).contains("  Dashboard   Linked to \"Skyline Network\""), text(0).toString());
        assertFalse(all().contains("/link/"));
    }

    @Test void switchedOffCloudIsStatedWithoutDisclosureOrLink() {
        StartupConsole console = begin(true);
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        assertTrue(text(0).contains("  Dashboard   Off (cloud.enabled: false)"), text(0).toString());
        assertFalse(all().contains("Privacy"));
    }

    @Test void observeModeSaysPlainlyThatNobodyIsRefused() {
        StartupConsole console = begin(true, true, "en");
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        assertEquals("  Connection Guard is watching. Every login is checked, nobody is refused yet.", text(0).get(2));
        assertTrue(text(0).contains("  Mode        Observe · decisions are only logged. To refuse: operation.mode: ENFORCE"), text(0).toString());
    }

    @Test void noSourceIsTheOneThingThatAsksForAttention() {
        StartupConsole console = begin(new StartupConsole.Facts("0.6.3", false, false, false, false, false, 0), "en");
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        assertEquals(Collections.singletonList("Connection Guard  0.6.3 · No source enabled, logins are not checked. See provider in config.yml · Cloud off"), text(0));
        assertTrue(printed.get(0).get(0).spans.stream().anyMatch(span -> span.style == ConsoleLine.Style.ATTENTION));
        assertFalse(all().contains("Protection active"));
    }

    @Test void aFirstStartWithoutSourceDoesNotClaimProtection() {
        StartupConsole console = begin(new StartupConsole.Facts("0.6.3", true, false, false, false, false, 0), "en");
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        assertEquals("  Connection Guard is running, but no login is checked yet.", text(0).get(2));
        assertTrue(text(0).contains("  Detection   No source is enabled, so logins cannot be checked. See provider in config.yml."), text(0).toString());
        assertFalse(all().contains("protected"));
    }

    @Test void onlyALaterStartStillStartingDefersTheFirstCloudRequest() {
        StartupConsole later = begin(false);
        assertTrue(later.restarting());
        StartupConsole.ready();
        assertFalse(later.restarting());
        StartupConsole first = begin(true);
        assertFalse(first.restarting());
        StartupConsole.shutdown();
        assertFalse(first.restarting());
    }

    @Test void laterStartsGetOneStatusLineAndTheLinkWhileUnlinked() {
        StartupConsole console = begin(false);
        console.on("api.connectionguard.net");
        StartupConsole.ready();
        assertEquals(Collections.singletonList("Connection Guard  0.6.3 · Protection active · Enforce"), text(0));
        console.link(LINK);
        assertEquals(Collections.singletonList("Link your dashboard: " + LINK + " (valid 24 hours)"), text(1));
    }

    @Test void aLinkedServerKnownBeforeReadyStaysOnOneLine() {
        StartupConsole console = begin(false);
        console.on("api.connectionguard.net");
        console.linked("Skyline Network", false);
        StartupConsole.ready();
        assertEquals(Collections.singletonList("Connection Guard  0.6.3 · Protection active · Enforce · linked to \"Skyline Network\""), text(0));
        assertEquals(1, printed.size());
    }

    @Test void aLinkedServerConfirmedAfterTheStatusLineGetsAQuietLine() {
        StartupConsole console = begin(false);
        console.on("api.connectionguard.net");
        StartupConsole.ready();
        console.linked("Skyline Network", false);
        assertEquals(Collections.singletonList("Dashboard linked to \"Skyline Network\"."), text(1));
        assertEquals(ConsoleLine.Style.MUTED, printed.get(1).get(0).spans.get(0).style);
    }

    @Test void aLaterStartPrintsNoPrivacyNoticeAfterTheStatusLine() {
        StartupConsole console = begin(false);
        console.on("api.connectionguard.net");
        assertTrue(printed.isEmpty());
        StartupConsole.ready();
        assertEquals(Collections.singletonList("Connection Guard  0.6.3 · Protection active · Enforce"), text(0));
        assertEquals(1, printed.size());
    }

    @Test void dashboardTextCannotColourTheConsole() {
        StartupConsole console = begin(false);
        console.on("api.connectionguard.net");
        StartupConsole.ready();
        console.linked("§kRainbow§r", false);
        assertFalse(printed.get(1).get(0).spans.get(0).text.contains("§"));
    }

    @Test void aReplacedPresentationStaysSilent() {
        StartupConsole first = begin(false);
        begin(false);
        first.link(LINK);
        StartupConsole.ready();
        assertEquals(1, printed.size(), "only the current presentation prints");
    }

    private static com.github.gerolndnr.connectionguard.core.update.Updates.Offer offer(String version, com.github.gerolndnr.connectionguard.core.update.ReleaseIndex.Severity severity) {
        return new com.github.gerolndnr.connectionguard.core.update.Updates.Offer(version, "0.6.3", severity, false, null, 8, false);
    }

    @Test void aRestartNamesTheUpdateAndWhatChangedOnTheStatusLine() {
        StartupConsole console = begin(false);
        console.startup(new com.github.gerolndnr.connectionguard.core.update.Updates.Startup("0.6.2", null, Collections.<String>emptyList(),
                Collections.singletonList("updates.channel (stable)"), offer("0.6.4", com.github.gerolndnr.connectionguard.core.update.ReleaseIndex.Severity.NORMAL)));
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        assertEquals(Arrays.asList(
                "Connection Guard  0.6.3 · Protection active · Enforce · Cloud off · updated from 0.6.2 · 0.6.4 available: /cg update",
                "What is new: /cg update notes · New options: updates.channel (stable). See config.reference.yml"), text(0));
    }

    @Test void aSecurityUpdateAndProblemsAskForAttention() {
        StartupConsole console = begin(false);
        console.startup(new com.github.gerolndnr.connectionguard.core.update.Updates.Startup(null, "0.6.4", Collections.singletonList("connection-guard-0.6.1-all.jar"),
                Collections.<String>emptyList(), offer("0.6.4", com.github.gerolndnr.connectionguard.core.update.ReleaseIndex.Severity.SECURITY)));
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        List<String> lines = text(0);
        assertTrue(lines.get(0).endsWith(" · Security update 0.6.4: /cg update"), lines.toString());
        assertEquals("The prepared update to 0.6.4 was not loaded. If your host or Docker image replaces plugins at start, update there.", lines.get(1));
        assertEquals("More than one Connection Guard file in plugins/: connection-guard-0.6.1-all.jar. Delete all but one, then restart.", lines.get(2));
        for (int i = 1; i <= 2; i++) assertEquals(ConsoleLine.Style.ATTENTION, printed.get(0).get(i).spans.get(0).style);
    }

    @Test void aReleaseFoundLaterGetsOneLineOfItsOwn() {
        StartupConsole console = begin(false);
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        console.available(offer("0.6.4", com.github.gerolndnr.connectionguard.core.update.ReleaseIndex.Severity.RECOMMENDED));
        assertEquals(Collections.singletonList("Connection Guard 0.6.4 is available (you run 0.6.3): /cg update"), text(1));
        console.prepared("0.6.5", "update.takes-effect-restart");
        assertEquals(Collections.singletonList("Connection Guard 0.6.5 was prepared automatically. It loads at the next restart."), text(2));
    }

    @Test void upgradeNotesPrintOnceUnderTheStatusLineInsteadOfWarnings() {
        StartupConsole console = begin(false);
        assertTrue(StartupConsole.upgradeNote("Your provider order is unchanged."));
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        assertEquals(Arrays.asList("Connection Guard  0.6.3 · Protection active · Enforce · Cloud off", "Changes for this server:",
                "  · Your provider order is unchanged."), text(0));
        assertFalse(StartupConsole.upgradeNote("too late"), "after printing, the caller logs it itself");
    }

    @Test void aNewInstallationOfAnOldBuildSeesTheUpdateInItsTable() {
        StartupConsole console = begin(true);
        console.startup(new com.github.gerolndnr.connectionguard.core.update.Updates.Startup(null, null, Collections.<String>emptyList(),
                Collections.<String>emptyList(), offer("0.6.4", com.github.gerolndnr.connectionguard.core.update.ReleaseIndex.Severity.NORMAL)));
        console.off("cloud.enabled: false");
        StartupConsole.ready();
        assertTrue(text(0).contains("  Update      0.6.4 available: /cg update"), text(0).toString());
    }
}
