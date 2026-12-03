package com.github.gerolndnr.connectionguard.core.config;

import com.github.gerolndnr.connectionguard.core.startup.StartupConsole;
import java.util.logging.Logger;

/**
 * One-time notes about what an upgrade changed for this server. They are information, not warnings: the startup
 * console prints them together under its status line; without a console they are logged at INFO.
 */
public final class UpgradeNotices {
    private UpgradeNotices() { }

    public static void show(Logger logger, String text) {
        String note = text.startsWith("Connection Guard upgrade: ") ? capitalize(text.substring("Connection Guard upgrade: ".length())) : text;
        if (!StartupConsole.upgradeNote(note)) logger.info(text);
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
