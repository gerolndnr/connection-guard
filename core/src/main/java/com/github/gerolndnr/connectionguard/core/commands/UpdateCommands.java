package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.ConnectionGuard;
import com.github.gerolndnr.connectionguard.core.update.Updates;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** /cg update [install|cancel|rollback|auto off|security|all|notes [version]|check] */
public final class UpdateCommands {
    public static final List<String> ACTIONS = Arrays.asList("install", "cancel", "rollback", "auto", "notes", "check");
    public static final List<String> AUTO = Arrays.asList("off", "security", "all");
    private UpdateCommands() { }

    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("update")) return false;
        if (!permission.test(Updates.PERMISSION_COMMAND)) { reply.accept(com.github.gerolndnr.connectionguard.core.messages.Lines.denied(ConnectionGuard.getMessages())); return true; }
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "": if (args.length == 1) { Updates.status(reply); return true; } break;
            case "install": if (args.length == 2) { Updates.install(reply); return true; } break;
            case "cancel": if (args.length == 2) { Updates.cancel(reply); return true; } break;
            case "rollback": if (args.length == 2) { Updates.rollback(reply); return true; } break;
            case "check": if (args.length == 2) { Updates.checkNow(reply); return true; } break;
            case "auto": if (args.length == 3) { Updates.auto(args[2], reply); return true; } break;
            case "notes": if (args.length <= 3) { Updates.notes(args.length == 3 ? args[2] : null, reply); return true; } break;
            default: break;
        }
        reply.accept(ConnectionGuard.getMessages().getString("update.usage"));
        return true;
    }
}
