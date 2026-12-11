[← All docs](../README.md)

# Install on BungeeCord

For a network behind a BungeeCord or Waterfall proxy. Install Connection Guard **on the proxy only**: it checks every login before the player reaches a backend, and the backends don't need a copy.

## What you need

- BungeeCord or Waterfall. The plugin runs on Java 8 or newer; use the Java version your proxy requires.
- A permission plugin on the proxy, such as LuckPerms, or BungeeCord's own permission groups, to give staff their permissions. Only the console has them by default.
- No account and no API key. The default detection services are free and keyless.

Before its release, 0.7.0 passed startup, command, reload and shutdown checks on BungeeCord, both as a new install and as an upgrade from 0.6.2. That does not prove every version; tell us on [Discord](https://discord.gg/8q4HFCh2RK) if yours misbehaves.

## 1. Install

1. Download `connection-guard-0.7.0-all.jar` from [Modrinth](https://modrinth.com/plugin/connectionguard), [SpigotMC](https://www.spigotmc.org/resources/121509/) or [GitHub](https://github.com/gerolndnr/connection-guard/releases/latest). The same JAR runs on Paper, Velocity and BungeeCord.
2. Stop the proxy and put the JAR into the **proxy's** `plugins/` folder. Keep only one Connection Guard JAR there.
3. Remove other anti-VPN plugins from the proxy and the backends, or let Connection Guard [take over their settings and rules](../MIGRATIONS.md).
4. Start the proxy.

Settings are in `plugins/ConnectionGuard/config.yml`.

## 2. Read the startup message

Once the proxy is up, the console shows one block: the mode, the detection sources, a personal link to the optional [dashboard](../CLOUD.md) (valid 24 hours) and where to get help. Later starts show one status line, such as `Connection Guard 0.7.0 · Protection active · Enforce`.

## 3. Observe or enforce

New installations start in **Enforce**: logins from VPNs, proxies, Tor and hosting networks are refused right away, with a kick screen that tells the player what to do.

To watch first without refusing anyone, set this in `plugins/ConnectionGuard/config.yml` and run `cg reload` in the console:

```yaml
operation:
  mode: OBSERVE
```

The console then logs lines such as `Would refuse Steve: VPN · code K7QM (observe mode)`. Switch back to `ENFORCE` when you are happy with what you see. [Everything about your policy](../CONFIGURATION.md).

## 4. Check that it works

1. Run `cg doctor` in the console. It says "Everything is set up" or lists each problem with its next step.
2. Join the network, then run `cg explain <your name>`. The address shown must be your real public address. If it is the address of another machine in your network, the proxy does not see the players' real addresses: fix that before you rely on the checks.
3. Optional: join with a VPN. You should see the kick screen, ending with a four-character code. `cg explain <code>` shows why.

## 5. Give your staff permissions

In your proxy's permission plugin, give staff at least:

- `connectionguard.notify.vpn` and `connectionguard.notify.geo`: one chat line per refusal, with a click for the reason and an **Allow** button.
- `connectionguard.command.explain`, `connectionguard.command.doctor` and the rule commands they should use.

With LuckPerms on BungeeCord, for example: `/lpb group mod permission set connectionguard.notify.vpn true`. All commands and permissions: [Commands](../COMMANDS.md).

## Backends, Floodgate and Player Intelligence

- **Backends** behind the proxy don't need Connection Guard. If you install it there too, every login is checked twice, and with a linked dashboard [Player Intelligence](../PLAYER_INTELLIGENCE.md) warnings arrive twice; turn `behavior.player-intelligence.enabled` off on the backends.
- **Secure the backends** with `ip_forward: true` on the proxy and BungeeCord mode on the backends, and make sure nobody can connect to them directly. Connection Guard does not replace that.
- **Geyser and Floodgate:** Bedrock players are checked like everyone else. Their Floodgate identity counts for UUID rules and exemptions only after you enable `identity.floodgate`; read [Proxy forwarding, Floodgate and identity](../NATIVE_IDENTITY.md) first.

## Next steps

- [Block or allow countries](../CONFIGURATION.md#country-rules)
- [Let a player in despite a flag](../ACCESS_RULES.md), or [find out why someone was refused](../TROUBLESHOOTING.md)
- [Change the kick screens and staff lines](../LANGUAGES.md)
- [Post refusals to Discord](../WEBHOOKS.md)

## Upgrading

From 0.7.0 on, `cg update install` prepares a new version; BungeeCord swaps the JAR as the last step of stopping, so the next start runs it. See [Updates](../UPDATES.md). From older versions, replace the JAR and restart. Your `config.yml`, rules and own texts stay; the console lists options your file does not have yet, and `config.reference.yml` shows every option with its default. Read the [changelog](../../CHANGELOG.md) for what changed.
