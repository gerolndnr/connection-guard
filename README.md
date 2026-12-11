<p align="center">
  <img src="docs/connection-guard-logo.png#gh-light-mode-only" alt="Connection Guard" width="360">
  <img src="docs/connection-guard-logo-dark.png#gh-dark-mode-only" alt="Connection Guard" width="360">
</p>

# Connection Guard

### Connection rules. Your control.

Free, open-source **VPN, proxy and country checks** for Paper, Spigot, Folia, Velocity and BungeeCord. Every login is checked before the player joins; you decide what happens when a rule matches.

[Website](https://connectionguard.net) · [Download](https://connectionguard.net/download) · [Documentation](docs/README.md) · [Discord](https://discord.gg/8q4HFCh2RK) · [Report an issue](https://github.com/gerolndnr/connection-guard/issues)

> **Current release: [0.7.0](https://github.com/gerolndnr/connection-guard/releases/tag/0.7.0).** Updates announced in the plugin and installed with `/cg update`, kick screens with a support code for `/cg explain`, `/cg doctor` that starts with what to fix, and Player Intelligence for servers linked to the dashboard. [All changes](CHANGELOG.md#070--2026-12-10)

## Get started

| Your server | Guide |
| --- | --- |
| Paper, Spigot or Folia | [Install on Paper and Spigot](docs/quickstarts/SPIGOT.md) |
| Velocity network | [Install on Velocity](docs/quickstarts/VELOCITY.md) |
| BungeeCord or Waterfall network | [Install on BungeeCord](docs/quickstarts/BUNGEECORD.md) |

One JAR runs on every platform: `connection-guard-0.7.0-all.jar` from [Modrinth](https://modrinth.com/plugin/connectionguard), [Hangar](https://hangar.papermc.io/gerolndnr/connection-guard), [SpigotMC](https://www.spigotmc.org/resources/121509/) or [GitHub](https://github.com/gerolndnr/connection-guard/releases/latest). On a network, install it on the proxy only.

**It works out of the box.** New installations refuse VPNs, proxies, Tor and hosting networks right away, using signed local lists and three free keyless services. No account and no API key are needed. To watch first, set `operation.mode: OBSERVE`. [Your policy](docs/CONFIGURATION.md).

## What you can do

- **Block VPNs, proxies and Tor** with local lists and online services you choose, in the order you choose, with your own keys or a [custom service](docs/PROVIDERS.md#custom-services). [Detection services](docs/PROVIDERS.md)
- **Allow or block countries** with an allowlist or a blocklist. [Country rules](docs/CONFIGURATION.md#country-rules)
- **Make exceptions** for an address, a range, a player's UUID, a network or an operator, permanent or for a set time: `/cg allow add 203.0.113.7 vpn 7d`. [Access rules](docs/ACCESS_RULES.md)
- **See why** with `/cg explain <player|IP|code>`, and what needs attention with `/cg doctor`. [Troubleshooting](docs/TROUBLESHOOTING.md)
- **Tell your team** in chat, in the console, by a command or in [Discord](docs/WEBHOOKS.md), in English, German, Spanish or [your own words](docs/LANGUAGES.md).
- **Use the free dashboard** at [app.connectionguard.net](https://app.connectionguard.net) for every decision, rules and settings in the browser. It is optional and off with one setting. [Dashboard](docs/CLOUD.md)
- **Know who joins:** [Player Intelligence](docs/PLAYER_INTELLIGENCE.md) warns staff about players banned on other networks or public ban lists. It informs only and never refuses a login.
- **Stay current:** new versions are announced in the console and to staff; `/cg update install` prepares a verified release for your next restart. [Updates](docs/UPDATES.md)
- **Switch easily** from FoxGate, ProxyShield, VPNGuard, KauriVPN or AdvancedAntiVPN: their settings and rules can be [imported](docs/MIGRATIONS.md).

All commands and permissions: [Commands](docs/COMMANDS.md). Everything else: [Documentation](docs/README.md).

## Your data

Online detection services receive the addresses they check; local lists send nothing. The dashboard connection sends anonymous totals and reports about the plugin's own errors until you link a server, and nothing at all with `cloud.enabled: false`. [What is sent, and to whom](docs/PRIVACY.md). External services have their own quotas and terms: free software does not mean unlimited free lookups.

## Compatibility

Paper, Spigot and BungeeCord on Java 8 or newer (built against the Spigot 1.8.8 API); Folia; Velocity 3.3 or newer on Java 17 or newer. Before its release, 0.7.0 passed startup, command, reload and shutdown checks on Paper 1.21.11, 26.3 and 26.4 (alpha), Folia 26.3, Velocity 3.4.0 and 4.3.1 and BungeeCord, as a new install and as an upgrade from 0.6.2. These checks do not prove every server version.

Connection Guard checks connections; it does not replace an anticheat, a complete antibot system or network-level DDoS protection. A detection result is a service's assessment, not proof.

## Help and contributing

Ask on [Discord](https://discord.gg/8q4HFCh2RK) or [open an issue](https://github.com/gerolndnr/connection-guard/issues) with the output of `/cg doctor full`, your versions and what you expected. Remove API keys, webhook URLs and player addresses first.

Contributions and documentation improvements are welcome: [build and contribute](CONTRIBUTING.md). Stars and honest reviews are optional. [How releases are made and tested](docs/RELEASING.md).

## License and credits

Connection Guard is [MIT licensed](LICENSE). The optional [LibertyBans addon](adapters/libertybans/README.md) and its fixture are licensed under AGPL-3.0-or-later, as stated in their directories, and are not part of the MIT plugin.

Connection Guard uses [OkHttp](https://github.com/square/okhttp), [Okio](https://github.com/square/okio), [Kotlin](https://github.com/JetBrains/kotlin), [Gson](https://github.com/google/gson), [sqlite-jdbc](https://github.com/xerial/sqlite-jdbc) and [Jedis](https://github.com/redis/jedis). License notices for bundled dependencies are included in the release JAR. The original README was adapted from [electron-markdownify](https://github.com/amitmerchant1990/electron-markdownify). [LNDNR's Anti-VPN & Geo-Blocking](https://www.spigotmc.org/resources/116744/) is the predecessor.
