[← All docs](../README.md)

# Install on Paper and Spigot

For a single Paper, Spigot or Folia server. Running a proxy network? Install Connection Guard on the proxy instead: [Velocity](VELOCITY.md) or [BungeeCord](BUNGEECORD.md).

## What you need

- A Paper, Spigot or Folia server. The plugin is built against the Spigot 1.8.8 API and runs on Java 8 or newer; use the Java version your server software requires.
- No account and no API key. The default detection services are free and keyless.

Before its release, 0.7.0 passed startup, command, reload and shutdown checks on Paper 1.21.11, 26.3 and 26.4 (alpha) and Folia 26.3, both as a new install and as an upgrade from 0.6.2. That does not prove every server version; tell us on [Discord](https://discord.gg/8q4HFCh2RK) if yours misbehaves.

## 1. Install

1. Download `connection-guard-0.7.0-all.jar` from [Modrinth](https://modrinth.com/plugin/connectionguard), [Hangar](https://hangar.papermc.io/gerolndnr/connection-guard), [SpigotMC](https://www.spigotmc.org/resources/121509/) or [GitHub](https://github.com/gerolndnr/connection-guard/releases/latest).
2. Stop the server and put the JAR into `plugins/`. Keep only one Connection Guard JAR there.
3. Using another anti-VPN plugin? Remove it, or let Connection Guard [take over its settings and rules](../MIGRATIONS.md). Two anti-VPN plugins check every login twice.
4. Start the server.

## 2. Read the startup message

Once the server is up, the console shows one block:

```text
  Connection Guard  0.7.0
  Your server is protected. Every login is checked before the player joins.

  Mode       Enforce · VPNs, proxies, Tor and hosting networks are refused
  Detection  Connection Guard Intel, Tor exit list, 3 lookup services
  Dashboard  https://app.connectionguard.net/…
             Every login with its reason, plus rules and alerts, in your browser.
             Personal link for this server, valid 24 hours. Again: /cg cloud link
  Help       /cg help · connectionguard.net/guides
```

The dashboard is optional: open the link if you want it, ignore it if not. [More about the dashboard](../CLOUD.md), including how to turn the connection off.

Later starts show one status line, such as `Connection Guard 0.7.0 · Protection active · Enforce`, and the link again while the server is not linked.

## 3. Observe or enforce

New installations start in **Enforce**: logins from VPNs, proxies, Tor and hosting networks are refused right away, with a kick screen that tells the player what to do.

To watch first without refusing anyone, set this in `plugins/ConnectionGuard/config.yml` and run `/cg reload`:

```yaml
operation:
  mode: OBSERVE
```

The console then logs lines such as `Would refuse Steve: VPN · code K7QM (observe mode)` instead. Switch back to `ENFORCE` when you are happy with what you see. [Everything about your policy](../CONFIGURATION.md).

## 4. Check that it works

1. Run `/cg doctor`. It says "Everything is set up" or lists each problem with its next step.
2. Join the server, then run `/cg explain <your name>`: the verdict, what each source found and the country.
3. Optional: join with a VPN. You should see the kick screen, ending with a four-character code. `/cg explain <code>` shows why.

## 5. Tell your staff

Operators get one chat line per refusal, with a click for the reason and an **Allow** button. To include other staff, give them `connectionguard.notify.vpn` and `connectionguard.notify.geo` with your permission plugin. All commands and permissions: [Commands](../COMMANDS.md).

## Next steps

- [Block or allow countries](../CONFIGURATION.md#country-rules)
- [Let a player in despite a flag](../ACCESS_RULES.md), or [find out why someone was refused](../TROUBLESHOOTING.md)
- [Change the kick screens and staff lines](../LANGUAGES.md)
- [Post refusals to Discord](../WEBHOOKS.md)

## Behind a proxy?

If this server sits behind Velocity or BungeeCord, install Connection Guard on the proxy, not here: only the proxy sees the player's real address. A backend that receives logins from private addresses (for example `127.0.0.1` or `10.x`) skips their checks and warns in the console. If you need Connection Guard on the backend too, set up [IP forwarding](https://connectionguard.net/guides/minecraft-ip-forwarding) first.

## Upgrading

From 0.7.0 on, `/cg update install` prepares a new version for your next restart; see [Updates](../UPDATES.md). From older versions, replace the JAR and restart. Your `config.yml`, rules and own texts stay; the console lists options your file does not have yet, and `config.reference.yml` shows every option with its default. Read the [changelog](../../CHANGELOG.md) for what changed.
