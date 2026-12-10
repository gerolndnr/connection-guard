package com.github.gerolndnr.connectionguard.spigot.commands;

import com.github.gerolndnr.connectionguard.core.commands.BasicCommands;
import com.github.gerolndnr.connectionguard.core.commands.OperationsCommands;
import com.github.gerolndnr.connectionguard.core.identity.Exemptions;
import com.github.gerolndnr.connectionguard.spigot.ConnectionGuardSpigotPlugin;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** /cg on Bukkit: core answers every subcommand; this class only sends the replies on the right thread and finds online players. */
public class ConnectionGuardSpigotCommand implements TabExecutor {
    public ConnectionGuardSpigotCommand() {
        BasicCommands.platform(new BasicCommands.Platform() {
            @Override public CompletableFuture<Optional<BasicCommands.Target>> player(String nameOrUuid) {
                CompletableFuture<Optional<BasicCommands.Target>> found = new CompletableFuture<>();
                ConnectionGuardSpigotPlugin.getInstance().tasks().target(nameOrUuid, target -> {
                    try { found.complete(Optional.of(new BasicCommands.Target(Exemptions.normalize(target.ip), target.display))); }
                    catch (IllegalArgumentException unresolved) { found.complete(Optional.empty()); }
                }, () -> found.complete(Optional.empty()));
                return found;
            }
            @Override public void reload() { ConnectionGuardSpigotPlugin.getInstance().reloadAllConfigs(); }
        });
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        try {
            OperationsCommands.handle(args, sender::hasPermission, text -> ConnectionGuardSpigotPlugin.getInstance().tasks().reply(sender, text),
                    sender instanceof org.bukkit.command.ConsoleCommandSender || sender instanceof org.bukkit.command.RemoteConsoleCommandSender);
            return true;
        }
        catch (RuntimeException | LinkageError failure) { com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.record(failure, com.github.gerolndnr.connectionguard.core.cloud.PluginErrorReports.Context.COMMAND); throw failure; }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> players = new ArrayList<>(), ids = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) { players.add(player.getName()); ids.add(player.getUniqueId().toString()); }
        return OperationsCommands.suggest(args, sender::hasPermission, players, ids);
    }
}
