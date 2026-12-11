package com.github.gerolndnr.connectionguard.velocity.commands;

import com.github.gerolndnr.connectionguard.core.commands.BasicCommands;
import com.github.gerolndnr.connectionguard.core.commands.OperationsCommands;
import com.github.gerolndnr.connectionguard.core.identity.Exemptions;
import com.github.gerolndnr.connectionguard.velocity.ConnectionGuardVelocityPlugin;
import com.github.gerolndnr.connectionguard.velocity.VelocityChat;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.proxy.Player;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** /cg on Velocity: core answers every subcommand; this class only sends the replies and knows the online players. */
public class ConnectionGuardVelocityCommand implements SimpleCommand {
    public ConnectionGuardVelocityCommand() {
        BasicCommands.platform(new BasicCommands.Platform() {
            @Override public CompletableFuture<Optional<BasicCommands.Target>> player(String nameOrUuid) {
                return CompletableFuture.completedFuture(online(nameOrUuid).map(player -> {
                    try { return new BasicCommands.Target(Exemptions.normalize(player.getRemoteAddress().getAddress().getHostAddress()), player.getUsername()); }
                    catch (IllegalArgumentException | NullPointerException unresolved) { return null; }
                }));
            }
            @Override public void reload() throws Exception { ConnectionGuardVelocityPlugin.getInstance().getCgVelocityConfig().reloadValidated(); }
        });
    }

    private static Optional<Player> online(String nameOrUuid) {
        Optional<Player> byName = ConnectionGuardVelocityPlugin.getInstance().getProxyServer().getPlayer(nameOrUuid);
        if (byName.isPresent()) return byName;
        try { return ConnectionGuardVelocityPlugin.getInstance().getProxyServer().getPlayer(UUID.fromString(nameOrUuid)); }
        catch (IllegalArgumentException notUuid) { return Optional.empty(); }
    }

    @Override
    public void execute(Invocation invocation) {
        try { executeGuard(invocation); }
        catch (RuntimeException | LinkageError failure) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); throw failure; }
    }

    private void executeGuard(Invocation invocation) {
        CommandSource sender = invocation.source();
        String[] args = invocation.arguments();
        if (args.length == 1 && args[0].equalsIgnoreCase("probe") && sender.hasPermission("connectionguard.command.probe")) {
            com.github.gerolndnr.connectionguard.core.probe.ConnectionProbes probes = ConnectionGuardVelocityPlugin.getInstance().getConnectionProbes();
            if (probes == null) sender.sendMessage(VelocityChat.text("§7Connection probe is off (experimental.connection-probe.enabled)."));
            else probes.describe().forEach(line -> sender.sendMessage(VelocityChat.text("§7" + line)));
            return;
        }
        OperationsCommands.handle(args, sender::hasPermission, text -> sender.sendMessage(VelocityChat.text(text)), sender instanceof ConsoleCommandSource);
    }

    @Override
    public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        return CompletableFuture.supplyAsync(() -> {
            List<String> players = new ArrayList<>(), ids = new ArrayList<>();
            for (Player player : ConnectionGuardVelocityPlugin.getInstance().getProxyServer().getAllPlayers()) { players.add(player.getUsername()); ids.add(player.getUniqueId().toString()); }
            String[] args = invocation.arguments().length == 0 ? new String[]{""} : invocation.arguments();
            return OperationsCommands.suggest(args, invocation.source()::hasPermission, players, ids);
        });
    }
}
