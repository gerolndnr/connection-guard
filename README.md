<p align="center">
  <img src="docs/connection-guard-logo.png#gh-light-mode-only" alt="Connection Guard" width="360">
  <img src="docs/connection-guard-logo-dark.png#gh-dark-mode-only" alt="Connection Guard" width="360">
</p>

> Release **0.7.0**: signed update notices with `/cg update`, kick screens with a support code, `/cg doctor` and `/cg explain` that start with the verdict, Player Intelligence for servers linked to Connection Guard Cloud, hex colours in message files, and join waves that no longer overflow the lookup queue. [Changes and upgrade notes](CHANGELOG.md#070--2026-12-06).


# Connection Guard

### Connection rules. Your control.

Free, open-source **VPN/proxy checks and country rules** for Spigot, BungeeCord and Velocity. Choose your detection providers and what happens when a rule matches.

[Website](https://connectionguard.net) · [Download](https://connectionguard.net/download) · [Set up your server](docs/README.md) · [Get help](https://github.com/gerolndnr/connection-guard/issues) · [Discord](https://discord.gg/8q4HFCh2RK)

**Release: [0.7.0](https://github.com/gerolndnr/connection-guard/releases/tag/0.7.0).** [Changes and upgrade guide](CHANGELOG.md).

**MIT licensed.** No Connection Guard account or GitHub star is required. An optional free dashboard is available, on by default and off with one setting; see [docs/CLOUD.md](docs/CLOUD.md). External detection providers have their own quotas and usage terms; free software does not imply unlimited free lookups.

## What you can control

- **VPN/proxy checks:** select supported providers or configure a custom REST API provider.
- **Actions:** reject a flagged connection, notify staff, execute a configured console command or send a Discord webhook.
- **Player Intelligence (linked servers):** when a verified player is admitted, Intel Cloud's report warns staff about bans in force on other networks or public ban lists. It informs only and never refuses a login. Punishments from LiteBans, AdvancedBan, BanManager and LibertyBans are contributed as categories, never as reason texts. [Player Intelligence](docs/PLAYER_INTELLIGENCE.md).
- **Country rules:** choose an allowlist or blocklist and the response to a match.
- **Provider failover:** sequential checks are the default; explicitly disable failover to restore parallel voting and its positive threshold.
- **Caching:** reuse lookup results to reduce repeated provider requests.
- **Access policy:** scoped IPv4/IPv6 CIDR, trusted UUID and time-limited rules; optional ASN, ISP, country and source-specific risk selectors. [Rules](docs/ACCESS_RULES.md).
- **Local data:** attributed address lists and optional Geo/ASN MMDB files, with freshness checks. [Local sources](docs/LOCAL_DATA.md).
- **Provider control:** native IPQualityScore, local request budgets, bounded timeouts and explicit UNKNOWN behavior. [Provider operations](docs/OPERATIONS.md).
- **Diagnosis:** `/cg doctor`, `/cg providers`, `/cg stats` and `/cg explain <player|IP|code>` explain configuration, source health and decisions, verdict first.
- **Optional cloud:** see checks and manage supported settings at [app.connectionguard.net](https://app.connectionguard.net), with background sync and an explicit off switch.
- **Messages:** English, German and Spanish, plus private-by-default rich decision webhooks. [Languages](docs/LANGUAGES.md) · [Webhooks](docs/WEBHOOKS.md).

From 0.6.0, enabled Cloud sync also carries bounded anonymous metadata for Connection Guard's own exceptions, without exception messages or player data. `cloud.error-reports: false` disables these reports; every Cloud off switch does too. [Data and controls](docs/PRIVACY.md).

## Start here

| Your setup | Guide |
| --- | --- |
| Standalone Spigot or compatible server | [Spigot quickstart](docs/quickstarts/SPIGOT.md) · [Anti-VPN for Paper and Spigot](https://connectionguard.net/paper-anti-vpn) |
| BungeeCord proxy network | [BungeeCord quickstart](docs/quickstarts/BUNGEECORD.md) · [Anti-VPN for BungeeCord](https://connectionguard.net/bungeecord-anti-vpn) |
| Velocity proxy network | [Velocity quickstart](docs/quickstarts/VELOCITY.md) · [Anti-VPN for Velocity](https://connectionguard.net/velocity-anti-vpn) |

The combined JAR is available from [GitHub](https://github.com/gerolndnr/connection-guard/releases/latest), [Spigot](https://www.spigotmc.org/resources/121509/), [Modrinth](https://modrinth.com/plugin/connectionguard) and [Hangar](https://hangar.papermc.io/gerolndnr/connection-guard). To build it yourself, follow [CONTRIBUTING.md](CONTRIBUTING.md).

Review the generated configuration before accepting live players. **New 0.6.0 installations use ENFORCE and can deny flagged connections immediately.** To evaluate before acting, explicitly select OBSERVE. Existing configurations retain their chosen mode and settings. [Choose your policy](docs/CONFIGURATION.md).

**Default provider order for new files:** local Tor/Intel → zowi → Blackbox (fresh Intel HOSTING confirmation required) → IPQuery. ProxyCheck is disabled by default and can be enabled with your own key as a late fallback; ip-check.net and IP-API remain opt-in. Existing installations keep their provider selections, order and keys. In 0.6.2 new files use zowi's automatic minute budget; configured numeric limits stay in effect. Geo stays Disabled; expressly selected ProxyCheck Geo still works on its selected standalone API version. [Providers, quotas and recipients](docs/PROVIDERS.md) · [Upgrade notes](CHANGELOG.md#062--2026-11-28).

## Commands and permissions

Use `/cg` or `/connectionguard` in game, and omit `/` in the console.

| Command | Purpose | Permission |
| --- | --- | --- |
| `/cg help` | Show the commands you may use, grouped | `connectionguard.command.help` |
| `/cg explain <player\|IP\|code>` | Why a login is let in or refused, verdict first. A code is the four characters on a kick screen (kept 24 h). Add `full` for every raw value | `connectionguard.command.explain` |
| `/cg doctor` | What needs your attention, then the setup in five lines. `/cg doctor full` shows every raw value for support | `connectionguard.command.doctor` |
| `/cg providers` · `/cg stats` | State of each detection source · refusals in the last day | `connectionguard.command.providers` · `connectionguard.command.stats` |
| `/cg allow\|deny\|exempt add <target> <vpn\|geo\|all> <time> [reason]` | Add a rule; `list` shows them, `remove <target>` removes them | `connectionguard.command.allow` · `.deny` · `.exempt` |
| `/cg cloud sync` | Request immediate background Cloud sync (from 0.6.0) | `connectionguard.command.cloud` |
| `/cg player <player\|UUID>` | Player Intelligence report from Intel Cloud (linked servers, informs only) | `connectionguard.command.player` |
| `/cg reload` | Validate and reload settings/messages; cache connection changes require a restart | `connectionguard.command.reload` |
| `/cg clear <player\|IP>` | Forget the cached answers for one address | `connectionguard.command.clear` |
| `/cg clear all` | Forget every cached answer, temporarily increasing provider requests | `connectionguard.command.clear` |

`explain` and `clear` also accept an online player name or UUID; `/cg info` is the older name of `/cg explain`. Staff with `connectionguard.notify.vpn` or `connectionguard.notify.geo` get one line per refusal: a click on it shows why, **Allow** adds an allow rule; repeats of the same player within two minutes are folded into one line. `connectionguard.notify.player-intel` covers Player Intelligence. [Troubleshoot flagged players and exemptions](docs/TROUBLESHOOTING.md).

## Reliability and compatibility

0.6.0 adds provider failover, signed local Intel, visible unchecked admissions, Redis startup fallback, policy tools and immediate Cloud sync. Its exact master CI passed 863 tests; three archives are reproducible and match the qualified JAR. Six named runtime start/help/reload/stop checks passed. The full competitive benchmark remains pending. [0.6.0 checks and limits](docs/RELEASE_0_6_0.md).

The 0.5.1 maintenance release fixes Velocity bStats and adds reproducible developer benchmark checks. [0.5.1 checks and limits](docs/RELEASE_0_5_1.md).

The 0.5.0 release combines the tested rule, provider, identity, scheduler and cloud work since 0.4.11. Its exact combined JAR is checked through reproducible builds, packaging guards and controlled native startup/login/reload/shutdown fixtures. [Release checks and limits](docs/RELEASE_0_5_0.md).

Core/Spigot/BungeeCord bytecode targets Java 8. The Spigot adapter builds against the 1.8.8 API. The Velocity adapter targets the 3.3 API and requires Java 17 or newer. Follow your server software's Java requirements. Build targets do not prove every server version was tested; additional startup, command, reload and shutdown checks passed on Paper 26.3-151, Folia 26.2-7, Velocity 4.2.0-30 and 4.2.1-SNAPSHOT-36 with Java 25. Selected Paper 1.21.11, Folia 1.21.11, Bungee build 2100 and Velocity 3.4.0 fixtures have separate [named platform/identity evidence](docs/PERMISSION_VALIDATION.md) and [native challenge/backend evidence](docs/NATIVE_CHALLENGE.md).

Incomplete lookups are UNKNOWN; your scoped OPEN/OBSERVE/CLOSED failure policy decides how they affect access. Global OBSERVE suppresses enforcement. Explicit rules, geo policy and other plugins also apply. See [provider failures and caching](docs/PROVIDER_FAILURES.md). Tests do not establish real-world detection accuracy. Connection Guard does not replace an anticheat, a complete antibot system or network-level DDoS protection.

## Help and contribution

[Open an issue](https://github.com/gerolndnr/connection-guard/issues) or use [project Discord](https://discord.gg/8q4HFCh2RK). Share plugin, platform and Java versions, reproduction steps and sanitized settings. Remove keys, webhook URLs and personal connection data.

Contributions and documentation improvements are welcome. [Development guide](CONTRIBUTING.md) · [MIT license](LICENSE). Stars and honest reviews are optional. The separately built, optional [LibertyBans addon](adapters/libertybans/README.md) and its native fixture are licensed under AGPL-3.0-or-later, as specified in their directories; they are excluded from the MIT combined plugin.

## Credits

Connection Guard uses [OkHttp](https://github.com/square/okhttp), [Okio](https://github.com/square/okio), [Kotlin](https://github.com/JetBrains/kotlin), [Gson](https://github.com/google/gson), [sqlite-jdbc](https://github.com/xerial/sqlite-jdbc) and [Jedis](https://github.com/redis/jedis). License notices for bundled dependencies are included in the release JAR. The original README was adapted from [electron-markdownify](https://github.com/amitmerchant1990/electron-markdownify).

[LNDNR's Anti-VPN & Geo-Blocking](https://www.spigotmc.org/resources/116744/) is the predecessor. Current documentation and downloads are linked above.

### Switch from another anti-VPN plugin

[Automatic competitor migrations](docs/MIGRATIONS.md) detect FoxGate, ProxyShield, VPNGuard, KauriVPN and AdvancedAntiVPN. Preview compatible settings and explicit rules with `/cg migrate preview <source>`; applying requires a reviewed console command and restart. Connection Guard retains its own failover/local detection and preserves customized CG settings. Non-equivalent modules and unknown databases require review; no cached verdict becomes a permanent bypass. Available in the next development build; stable 0.6.0 does not include migrations.
