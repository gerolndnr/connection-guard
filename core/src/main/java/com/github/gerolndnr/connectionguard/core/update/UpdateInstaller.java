package com.github.gerolndnr.connectionguard.core.update;

import java.io.IOException;
import java.nio.file.*;
import java.util.function.Consumer;

/**
 * How a verified JAR replaces the running one at the next start. Paper, Folia and Spigot load plugins/update/ on start;
 * Velocity and BungeeCord have no such folder, so the plugin swaps its own file as the last step of shutting down.
 * Neither ever restarts the server.
 */
public abstract class UpdateInstaller {
    protected final Path running;

    protected UpdateInstaller(Path running) { this.running = running == null ? null : running.toAbsolutePath().normalize(); }

    /** The JAR this server runs, or null when the platform does not tell (then only the instructions are offered). */
    public final Path runningJar() { return running; }

    /** Places the verified JAR for the next start. */
    abstract void stage(Path verified) throws IOException;
    /** Removes a staged JAR; true when one was there. Never touches a file the plugin did not stage. */
    abstract boolean unstage(String sha256) throws IOException;
    /** Whether a staged JAR with this SHA-256 is in place. */
    abstract boolean staged(String sha256) throws IOException;
    /** Called as the very last step of the plugin's shutdown. */
    void shutdown(String sha256, Consumer<String> problem) { }
    /** Message key that says how the update takes effect. */
    abstract String mechanism();

    /** Paper, Folia and Spigot: plugins/update/ under the running JAR's file name (Spigot matches by file name). */
    public static UpdateInstaller updateFolder(Path updateFolder, Path running) { return new UpdateFolder(updateFolder, running); }
    /** Velocity and BungeeCord: swap the own JAR when the proxy stops. */
    public static UpdateInstaller shutdownSwap(Path running) { return new ShutdownSwap(running); }

    static void copyAtomically(Path source, Path target) throws IOException {
        Path directory = target.getParent();
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, ".cg-update-", ".tmp");
        try {
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(temp); }
    }

    static boolean matches(Path file, String sha256) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && UpdateDownloader.sha256(file).equals(sha256);
    }

    private static final class UpdateFolder extends UpdateInstaller {
        private final Path folder;
        UpdateFolder(Path folder, Path running) { super(running); this.folder = folder.toAbsolutePath().normalize(); }
        private Path target() throws IOException {
            if (running == null) throw new UpdateProblem("update.problem.jar-unknown");
            return folder.resolve(running.getFileName().toString());
        }
        @Override void stage(Path verified) throws IOException { copyAtomically(verified, target()); }
        @Override boolean unstage(String sha256) throws IOException {
            Path target = target();
            if (!matches(target, sha256)) return false;
            Files.delete(target); return true;
        }
        @Override boolean staged(String sha256) throws IOException { return matches(target(), sha256); }
        @Override String mechanism() { return "update.takes-effect-restart"; }
    }

    private static final class ShutdownSwap extends UpdateInstaller {
        ShutdownSwap(Path running) { super(running); }
        /** Next to the JAR so the final rename stays on one file system; proxies only load *.jar, so this is never loaded. */
        private Path pending() throws IOException {
            if (running == null) throw new UpdateProblem("update.problem.jar-unknown");
            return running.resolveSibling("." + running.getFileName() + ".cg-update");
        }
        @Override void stage(Path verified) throws IOException { copyAtomically(verified, pending()); }
        @Override boolean unstage(String sha256) throws IOException {
            Path pending = pending();
            if (!Files.exists(pending, LinkOption.NOFOLLOW_LINKS)) return false;
            Files.delete(pending); return true;
        }
        @Override boolean staged(String sha256) throws IOException { return matches(pending(), sha256); }
        @Override void shutdown(String sha256, Consumer<String> problem) {
            try {
                Path pending = pending();
                if (!Files.exists(pending, LinkOption.NOFOLLOW_LINKS)) return;
                if (sha256 == null || !matches(pending, sha256)) { Files.delete(pending); return; }
                // On Linux and macOS the running proxy keeps reading its open copy; Windows refuses to replace an open file.
                Files.move(pending, running, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | RuntimeException refused) {
                problem.accept(String.valueOf(running));
            }
        }
        @Override String mechanism() { return "update.takes-effect-stop"; }
    }
}
