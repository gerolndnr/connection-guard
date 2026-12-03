package com.github.gerolndnr.connectionguard.core.config;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.logging.Logger;

/** A durable one-time notice, without editing an operator's config or selected mode. */
public final class OperationModeNotice {
    private OperationModeNotice() { }
    public static void show(Path directory, boolean existingInstallation, boolean observe, Logger logger) {
        Path marker = directory.resolve("operation-mode-v052.notice");
        try {
            Files.createDirectories(directory);
            Files.write(marker, (observe ? "OBSERVE\n" : "ENFORCE\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (FileAlreadyExistsException alreadyShown) { return; }
        catch (IOException unavailable) { logger.warning("Could not persist the operation-mode notice; check plugin directory permissions."); return; }
        // A new installation's mode is part of the startup console block (StartupConsole); only upgrades need a word here.
        if (!existingInstallation) return;
        UpgradeNotices.show(logger, "Connection Guard upgrade: your " + (observe ? "OBSERVE" : "ENFORCE")
                + " mode is unchanged. New installations use ENFORCE. ProxyCheck/zowi hosting-only facts are review evidence; Blackbox listing may also cover hosting/cloud. Inspect /cg doctor.");
    }
}
