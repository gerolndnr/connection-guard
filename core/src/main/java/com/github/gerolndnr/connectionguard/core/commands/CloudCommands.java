package com.github.gerolndnr.connectionguard.core.commands;

import com.github.gerolndnr.connectionguard.core.cloud.CloudSync;
import java.io.IOException;
import java.util.Locale;
import com.github.gerolndnr.connectionguard.core.messages.Lines;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** /cg cloud controls. Network/config work stays on the background Cloud worker. */
public final class CloudCommands {
    private CloudCommands() { }
    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply) { return handle(args, permission, reply, false); }
    public static boolean handle(String[] args, Predicate<String> permission, Consumer<String> reply, boolean console) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("cloud")) return false;
        final com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages = com.github.gerolndnr.connectionguard.core.ConnectionGuard.getMessages();
        if (!permission.test("connectionguard.command.cloud")) { reply.accept(Lines.denied(messages)); return true; }
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "status";
        switch (action) {
            case "sync":
                CloudSync.SyncRequest request = CloudSync.requestSync();
                reply.accept(request.initialMessage);
                request.completion.thenAccept(message -> { if (message != null) reply.accept(message); });
                return true;
            case "status":
                status(new Lines.Out(reply, console), messages);
                return true;
            case "link":
                if (!CloudSync.isRunning()) reply.accept(messages.getString("cloud.off-help"));
                else if (CloudSync.isLinked()) reply.accept(messages.getString("cloud.already-linked"));
                else reply.accept(CloudSync.linkUrl("command").map(url -> messages.text("cloud.link-expiry", url))
                            .orElse(messages.getString("cloud.registering-help")));
                return true;
            case "settings":
                try { CloudSync.describeSettings().forEach(reply); }
                catch (IllegalArgumentException invalid) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(invalid, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); reply.accept(messages.getString("cloud.local-error")); }
                return true;
            case "reset-settings":
                try { reply.accept(messages.translate(CloudSync.resetSettingsLocally())); }
                catch (IllegalStateException notReady) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(notReady, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); reply.accept(messages.getString("cloud.not-ready")); }
                catch (IllegalArgumentException invalid) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(invalid, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); reply.accept(messages.getString("cloud.local-error")); }
                return true;
            case "enable":
            case "disable":
                try { reply.accept(messages.translate(CloudSync.setDisabledByCommand(action.equals("disable")))); }
                catch (IOException | IllegalStateException failure) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); reply.accept(messages.getString("cloud.change-error")); }
                return true;
            default:
                reply.accept(messages.getString("cloud.usage"));
                return true;
        }
    }

    static void status(Lines.Out out, com.github.gerolndnr.connectionguard.core.messages.MessageCatalog messages) {
        CloudSync.Status status = CloudSync.status();
        long now = System.currentTimeMillis();
        out.title(messages, messages.getString("cloud.title"));
        String state = !status.on ? (status.offReason == null ? messages.getString("cloud.state-off-plain") : messages.text("cloud.state-off", Lines.clean(status.offReason)))
                : status.registering ? messages.text("cloud.state-registering", status.host)
                : !status.linked ? messages.getString("cloud.state-unlinked")
                : status.networkName == null ? messages.getString("cloud.state-linked-unnamed") : messages.text("cloud.state-linked", Lines.clean(status.networkName));
        out.row(messages.getString("cloud.label-status"), state);
        if (status.on) out.row(messages.getString("cloud.label-sync"), status.lastSyncAt == 0 ? messages.getString("cloud.sync-never") : Lines.ago(messages, status.lastSyncAt, now));
        if (status.on && status.lastError != null) out.row(messages.getString("cloud.label-problem"), Lines.ATTENTION + Lines.clean(status.lastError));
        out.row(messages.getString("cloud.label-sends"), messages.getString(!status.on ? "cloud.sends-off" : status.linked ? "cloud.sends-linked" : "cloud.sends-unlinked"));
        CloudSync.linkUrl("command").ifPresent(url -> out.row(messages.getString("cloud.label-link"), Lines.COMMAND + url + Lines.MUTED + " " + messages.getString("cloud.link-validity")));
        out.hint(messages.getString(status.on ? "cloud.hint-on" : "cloud.hint-off"));
    }
}