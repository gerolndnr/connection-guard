package com.github.gerolndnr.connectionguard.core.update;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class UpdatesTest {
    @TempDir Path temp;
    private ReleaseFixture host;
    private Path data, plugins, running;
    private byte[] oldJar, newJar;
    private final Map<String, Object> config = new HashMap<>();
    private final List<Updates.Startup> startups = new CopyOnWriteArrayList<>();
    private final List<Updates.Offer> later = new CopyOnWriteArrayList<>();
    private final List<String> prepared = new CopyOnWriteArrayList<>();

    @BeforeEach void setUp() throws Exception {
        host = new ReleaseFixture();
        plugins = Files.createDirectories(temp.resolve("plugins"));
        data = Files.createDirectories(plugins.resolve("ConnectionGuard"));
        oldJar = ReleaseFixture.jar("0.6.2"); newJar = ReleaseFixture.jar("0.6.3");
        running = plugins.resolve("connection-guard-0.6.2-all.jar");
        Files.write(running, oldJar);
        host.files.put("0.6.3.jar", newJar);
        host.files.put("0.6.2.jar", oldJar);
        System.setProperty(Updates.PROPERTY_ENDPOINT, host.base());
        System.setProperty(Updates.PROPERTY_TRUST_KEY, host.trustFile(temp).toString());
        Updates.firstCheckMillis = 3_600_000;
    }

    @AfterEach void tearDown() throws Exception {
        Updates running = Updates.current();
        Updates.stop();
        // A staff notice saves the state on the worker (takeStaffNotice); the temporary folder can only be deleted once
        // that write has finished, or JUnit fails the test while cleaning up.
        if (running != null) awaitWorker(running);
        host.close();
        System.clearProperty(Updates.PROPERTY_ENDPOINT);
        System.clearProperty(Updates.PROPERTY_TRUST_KEY);
        Updates.firstCheckMillis = 30_000;
    }

    private void start(String version, UpdateInstaller installer) {
        Updates.start(new Updates.Platform(data, config::get, installer, version, Updates.Role.SERVER, Logger.getLogger("test")));
        Updates.attach(new UpdateConsole() {
            public void startup(Updates.Startup facts) { startups.add(facts); }
            public void available(Updates.Offer offer) { later.add(offer); }
            public void prepared(String version, String mechanismKey) { prepared.add(version); }
        });
    }

    private static void awaitWorker(Updates updates) throws Exception {
        java.lang.reflect.Field field = Updates.class.getDeclaredField("executor");
        field.setAccessible(true);
        assertTrue(((java.util.concurrent.ExecutorService) field.get(updates)).awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));
    }
    private UpdateInstaller folder() { return UpdateInstaller.updateFolder(plugins.resolve("update"), running); }

    private String release(String version, String severity, byte[] jar, String extra) {
        return ReleaseFixture.release(version, "stable", severity, jar, host.base() + version + ".jar", extra);
    }

    private static List<String> await(Consumer<Consumer<String>> command, String until) throws Exception {
        List<String> lines = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        command.accept(line -> { lines.add(line); if (line.contains(until)) done.countDown(); });
        assertTrue(done.await(20, TimeUnit.SECONDS), "no reply containing '" + until + "': " + lines);
        return lines;
    }

    @Test void aServerLearnsOfANewReleaseInstallsItAndSaysSoAfterTheRestart() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.2", "normal", oldJar, "\"rollback_safe_to\":\"0.6.0\""),
                release("0.6.3", "recommended", newJar, "\"rollback_safe_to\":\"0.6.2\",\"config\":[{\"key\":\"updates.channel\",\"default\":\"stable\"}]")));
        start("0.6.2", folder());
        assertNull(startups.get(0).offer, "nothing known before the first check");
        List<String> status = await(Updates::checkNow, "Install: /cg update install");
        assertTrue(status.stream().anyMatch(line -> line.startsWith("Connection Guard 0.6.3 is available, you run 0.6.2 (recommended")), status.toString());
        assertTrue(status.contains("  · Note for 0.6.3"), status.toString());
        assertTrue(status.stream().anyMatch(line -> line.contains("New options: updates.channel (stable)")), status.toString());

        List<String> install = await(Updates::install, "prepared");
        assertTrue(install.stream().anyMatch(line -> line.contains("verified (signature, size, SHA-256) and prepared. It loads at the next restart")), install.toString());
        Path staged = plugins.resolve("update").resolve(running.getFileName());
        assertArrayEquals(newJar, Files.readAllBytes(staged), "staged under the running JAR's file name");
        assertArrayEquals(oldJar, Files.readAllBytes(data.resolve("updates/previous/connection-guard-0.6.2.jar")), "the old version is kept");
        assertEquals(0, Files.list(data.resolve("updates/downloads")).count(), "no download left behind");

        // The platform applies plugins/update/ at the next start.
        Files.move(staged, running, StandardCopyOption.REPLACE_EXISTING);
        Updates.stop(); startups.clear();
        start("0.6.3", folder());
        Updates.Startup facts = startups.get(0);
        assertEquals("0.6.2", facts.updatedFrom);
        assertNull(facts.notApplied);
        assertNull(facts.offer, "up to date now, from the cached signed list");
        assertEquals(Collections.singletonList("updates.channel (stable)"), facts.newOptions);
        List<String> rollback = await(Updates::rollback, "prepared again");
        assertTrue(rollback.get(0).startsWith("Connection Guard 0.6.2 is prepared again"), rollback.toString());
        assertArrayEquals(oldJar, Files.readAllBytes(plugins.resolve("update").resolve(running.getFileName())));
        assertTrue(await(Updates::cancel, "removed").get(0).contains("The prepared update to 0.6.2 was removed; 0.6.3 stays"));
        assertFalse(Files.exists(plugins.resolve("update").resolve(running.getFileName())));
    }

    @Test void aDownloadThatDoesNotMatchTheSignedListChangesNothing() throws Exception {
        host.files.put("0.6.3.jar", ReleaseFixture.jar("tampered"));
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.3", "normal", newJar, "")));
        start("0.6.2", folder());
        await(Updates::checkNow, "available");
        List<String> install = await(Updates::install, "nothing was changed");
        assertTrue(install.get(install.size() - 1).startsWith("The download did not match the signed release list"), install.toString());
        assertFalse(Files.exists(plugins.resolve("update")), "nothing staged");
        assertArrayEquals(oldJar, Files.readAllBytes(running));
    }

    @Test void aListSignedByAnotherKeyOrOlderThanOneSeenIsRejected() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.3", "normal", newJar, "")));
        start("0.6.2", folder());
        await(Updates::checkNow, "available");
        host.publish(ReleaseFixture.index("2026-12-01T12:00:00Z", release("0.6.2", "normal", oldJar, "")));
        assertTrue(await(Updates::checkNow, "failed").get(1).contains("sent an older list than one seen before"));
        byte[] forged = ReleaseFixture.index("2026-12-20T12:00:00Z", release("0.6.4", "normal", newJar, "")).getBytes(StandardCharsets.UTF_8);
        host.files.put("releases.json", forged);
        host.files.put("releases.json.sig", ReleaseFixture.sign(ReleaseFixture.keyPair().getPrivate(), forged));
        assertTrue(await(Updates::checkNow, "failed").get(1).contains("the signature of the release list did not verify"));
        assertTrue(await(Updates::status, "Install").get(0).startsWith("Connection Guard 0.6.3 is available"), "the verified list stays");
    }

    @Test void rollbackNeedsTheReleaseListToCallItSafe() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.3", "normal", newJar, "")));
        start("0.6.2", folder());
        await(Updates::checkNow, "available");
        await(Updates::install, "prepared");
        Files.move(plugins.resolve("update").resolve(running.getFileName()), running, StandardCopyOption.REPLACE_EXISTING);
        Updates.stop();
        start("0.6.3", folder());
        assertTrue(await(Updates::rollback, "not marked safe").get(0).startsWith("Going back from 0.6.3 to 0.6.2 is not marked safe"));
        assertFalse(Files.exists(plugins.resolve("update").resolve(running.getFileName())));
    }

    @Test void aPreparedUpdateThatDidNotLoadIsReported() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.3", "normal", newJar, "")));
        start("0.6.2", folder());
        await(Updates::checkNow, "available");
        await(Updates::install, "prepared");
        Updates.stop(); startups.clear();
        start("0.6.2", folder()); // the host replaced plugins at start, or the folder was not processed
        assertEquals("0.6.3", startups.get(0).notApplied);
        assertNull(startups.get(0).updatedFrom);
        assertFalse(Files.exists(plugins.resolve("update").resolve(running.getFileName())), "the stale copy is removed");
    }

    @Test void aManualUpdateIsRecognisedToo() throws Exception {
        start("0.6.2", folder());
        Updates.stop(); startups.clear();
        start("0.6.3", folder());
        assertEquals("0.6.2", startups.get(0).updatedFrom);
    }

    @Test void automaticPreparationTakesOnlyWhatTheOperatorChose() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.3", "normal", newJar, "")));
        start("0.6.2", folder());
        assertTrue(await(reply -> Updates.auto("security", reply), "Security updates are now").size() == 1);
        Updates.current().check(false, null);
        assertTrue(prepared.isEmpty(), "a normal release waits for /cg update install");
        assertEquals(1, later.size(), "but the console is told once");
        host.publish(ReleaseFixture.index("2026-12-11T12:00:00Z", release("0.6.3", "security", newJar, "")));
        Updates.current().check(false, null);
        assertEquals(Collections.singletonList("0.6.3"), prepared);
        assertArrayEquals(newJar, Files.readAllBytes(plugins.resolve("update").resolve(running.getFileName())));
        assertEquals(1, later.size(), "the same version is announced once per process");
        config.put("updates.auto", false);
        Updates.reload(config::get);
        assertTrue(await(reply -> Updates.auto("all", reply), "config.yml sets").get(0).contains("updates.auto: off"));
    }

    @Test void staffHearOncePerVersionAndDailyWhileItIsUrgent() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.3", "normal", newJar, "")));
        start("0.6.2", folder());
        Updates.current().check(false, null);
        UUID staff = UUID.randomUUID();
        Optional<Updates.StaffNotice> notice = Updates.takeStaffNotice(staff);
        assertEquals("This server: update 0.6.3 is available.", notice.get().text);
        assertEquals("Connection Guard 0.6.3, installed: 0.6.2", notice.get().hover);
        assertFalse(Updates.takeStaffNotice(staff).isPresent());
        UpdateState state = new UpdateState(data.resolve("updates"));
        assertTrue(state.reserveStaff(staff, "0.6.3", true, 1) && !state.reserveStaff(staff, "0.6.3", true, 1) && state.reserveStaff(staff, "0.6.3", true, 2));
        config.put("updates.notify", false);
        Updates.reload(config::get);
        assertFalse(Updates.takeStaffNotice(UUID.randomUUID()).isPresent());
    }

    @Test void aWithdrawnVersionIsReplacedEvenByAnOlderOne() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.2", "normal", oldJar, ""),
                release("0.6.3", "normal", newJar, "\"withdrawn\":{\"reason\":{\"en\":\"Logins failed on Folia.\"},\"use\":\"0.6.2\"}")));
        start("0.6.3", folder());
        Updates.current().check(false, null);
        Updates.Offer offer = later.get(0);
        assertTrue(offer.withdrawn && offer.urgent());
        assertEquals("0.6.2", offer.version);
        assertEquals("Logins failed on Folia.", offer.withdrawnReason);
        await(Updates::install, "prepared");
        assertArrayEquals(oldJar, Files.readAllBytes(plugins.resolve("update").resolve(running.getFileName())));
    }

    @Test void withoutIntelOrCloudNothingIsAskedUnlessTheOperatorDoes() throws Exception {
        System.clearProperty(Updates.PROPERTY_ENDPOINT);
        System.clearProperty(Updates.PROPERTY_TRUST_KEY);
        Updates.Platform platform = new Updates.Platform(data, config::get, folder(), "0.6.2", Updates.Role.SERVER, Logger.getLogger("test"));
        Updates.start(platform);
        Updates updates = Updates.current();
        assertNotNull(updates, "the bundled release keys load");
        assertEquals(Updates.Source.NONE, sourceOf(updates, false));
        assertEquals(Updates.Source.INTEL, sourceOf(updates, true));
    }

    private static Updates.Source sourceOf(Updates updates, boolean explicit) throws Exception {
        java.lang.reflect.Method method = Updates.class.getDeclaredMethod("source", boolean.class);
        method.setAccessible(true);
        return (Updates.Source) method.invoke(updates, explicit);
    }

    @Test void duplicateJarsAreNamed() throws Exception {
        Files.write(plugins.resolve("connection-guard-0.6.1-all.jar"), ReleaseFixture.jar("0.6.1"));
        Files.write(plugins.resolve("other-plugin.jar"), new byte[]{1, 2, 3});
        start("0.6.2", folder());
        assertEquals(Collections.singletonList("connection-guard-0.6.1-all.jar"), startups.get(0).duplicates);
    }

    @Test void aProxySwapsItsJarOnlyWhenItStops() throws Exception {
        host.publish(ReleaseFixture.index("2026-12-10T12:00:00Z", release("0.6.3", "normal", newJar, "")));
        start("0.6.2", UpdateInstaller.shutdownSwap(running));
        await(Updates::checkNow, "available");
        List<String> install = await(Updates::install, "prepared");
        assertTrue(install.get(install.size() - 1).contains("It replaces the current file when the proxy stops"), install.toString());
        assertArrayEquals(oldJar, Files.readAllBytes(running), "untouched while running");
        try (DirectoryStream<Path> jars = Files.newDirectoryStream(plugins, "*.jar")) {
            int count = 0; for (Path ignored : jars) count++;
            assertEquals(1, count, "the pending copy is not a *.jar the proxy would load");
        }
        Updates.shutdown();
        assertArrayEquals(newJar, Files.readAllBytes(running));
        assertFalse(Files.exists(plugins.resolve("." + running.getFileName() + ".cg-update")));
    }

    @Test void theConfigReferenceListsEveryOptionAndIsRefreshed() throws Exception {
        start("0.6.2", folder());
        String reference = new String(Files.readAllBytes(data.resolve("config.reference.yml")), StandardCharsets.UTF_8);
        assertTrue(reference.startsWith("# Reference only, never read: every option of Connection Guard 0.6.2"));
        assertTrue(reference.contains("updates:\n"));
    }
}
