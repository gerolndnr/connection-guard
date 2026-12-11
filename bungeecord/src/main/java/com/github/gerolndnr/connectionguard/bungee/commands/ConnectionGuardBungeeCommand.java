package com.github.gerolndnr.connectionguard.bungee.commands;

import com.github.gerolndnr.connectionguard.bungee.ConnectionGuardBungeePlugin;
import com.github.gerolndnr.connectionguard.core.commands.BasicCommands;
import com.github.gerolndnr.connectionguard.core.commands.OperationsCommands;
import com.github.gerolndnr.connectionguard.core.identity.Exemptions;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.plugin.Command;
import net.md_5.bungee.api.plugin.TabExecutor;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** /cg on BungeeCord: core answers every subcommand; this class only sends the replies and knows the online players. */
public class ConnectionGuardBungeeCommand extends Command implements TabExecutor {
    public ConnectionGuardBungeeCommand() {
        super("connectionguard", "connectionguard.command", "cg");
        BasicCommands.platform(new BasicCommands.Platform() {
            @Override public CompletableFuture<Optional<BasicCommands.Target>> player(String nameOrUuid) {
                ProxiedPlayer player = online(nameOrUuid);
                if (player == null || !(player.getSocketAddress() instanceof InetSocketAddress)
                        || ((InetSocketAddress) player.getSocketAddress()).getAddress() == null) return CompletableFuture.completedFuture(Optional.empty());
                try {
                    String ip = Exemptions.normalize(((InetSocketAddress) player.getSocketAddress()).getAddress().getHostAddress());
                    return CompletableFuture.completedFuture(Optional.of(new BasicCommands.Target(ip, player.getName())));
                } catch (IllegalArgumentException unresolved) { return CompletableFuture.completedFuture(Optional.empty()); }
            }
            @Override public void reload() { ConnectionGuardBungeePlugin.getInstance().reloadAllConfigs(); }
        });
    }

    private static ProxiedPlayer online(String nameOrUuid) {
        ProxiedPlayer byName = ProxyServer.getInstance().getPlayer(nameOrUuid);
        if (byName != null) return byName;
        try { return ProxyServer.getInstance().getPlayer(UUID.fromString(nameOrUuid)); }
        catch (IllegalArgumentException notUuid) { return null; }
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        try {
            int version = sender instanceof ProxiedPlayer ? ((ProxiedPlayer) sender).getPendingConnection().getVersion() : 0;
            OperationsCommands.handle(args, sender::hasPermission, text -> sender.sendMessage(com.github.gerolndnr.connectionguard.bungee.BungeeChat.legacy(text, version)),
                    !(sender instanceof ProxiedPlayer));
        }
        catch (RuntimeException | LinkageError failure) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); throw failure; }
    }

    @Override
    public Iterable<String> onTabComplete(CommandSender sender, String[] args) {
        List<String> players = new ArrayList<>(), ids = new ArrayList<>();
        for (ProxiedPlayer player : ProxyServer.getInstance().getPlayers()) { players.add(player.getName()); ids.add(player.getUniqueId().toString()); }
        return OperationsCommands.suggest(args, sender::hasPermission, players, ids);
    }
}
