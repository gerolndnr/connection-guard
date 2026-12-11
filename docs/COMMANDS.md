[← All docs](README.md)

# Commands and permissions

Use `/cg` or `/connectionguard` in game. In the console, leave out the `/`. `/cg help` lists only the commands you may use.

**Who may use them:** on Paper, Spigot and Folia, operators have every permission by default. On Velocity and BungeeCord nobody has them until you grant them with your permission plugin; the console always may. With LuckPerms, `connectionguard.command.*` grants all commands.

## Check players and the setup

| Command | What it does | Permission |
| --- | --- | --- |
| `/cg explain <player\|IP\|code>` | Why a login was let in or refused, verdict first: what each source found, the country and the deciding rule. A **code** is the four characters at the end of a kick screen; codes are kept 24 hours, also across restarts. Add `full` for every raw value. An address that is not cached may cost one lookup. `/cg info` is the older name. | `connectionguard.command.explain` |
| `/cg doctor` | What needs your attention, each problem with its next step, then the setup in five lines. Sends no request. `/cg doctor full` lists every raw value for support. | `connectionguard.command.doctor` |
| `/cg providers` | Each detection source: working, paused or unused, why, today's use, and the age of local lists. | `connectionguard.command.providers` |
| `/cg stats` | Refusals of the last 24 hours by reason, would-refuse and let-in counts, then checks and API use since start. | `connectionguard.command.stats` |
| `/cg player <player\|UUID>` | The [Player Intelligence](PLAYER_INTELLIGENCE.md) report of an account (linked servers only; informs only). Names work for players who joined since the last restart. | `connectionguard.command.player` |
| `/cg player status` | Whether Player Intelligence runs, its counters and the connected ban plugins. | `connectionguard.command.player` |

## Rules: allow, deny, exempt

| Command | What it does | Permission |
| --- | --- | --- |
| `/cg allow add <target> <vpn\|geo\|all> <time> [reason]` | Let a target in even if a check flags it. | `connectionguard.command.allow` |
| `/cg deny add <target> <vpn\|geo\|all> <time> [reason]` | Refuse a target. A deny always wins over allow. | `connectionguard.command.deny` |
| `/cg exempt add <target> <vpn\|geo\|all> <time> [reason]` | Skip the check for a target. | `connectionguard.command.exempt` |
| `/cg allow list` · `/cg allow remove <target>` | List or remove rules of that kind (the same for `deny` and `exempt`). | as above |

- **Target:** an IP address, a range such as `203.0.113.0/24`, a UUID, or a selector such as `asn:AS15169`, `country:DE` or `type:TOR` ([selectors](RICH_RULES.md)). Player names don't work, because a name alone proves nothing.
- **Scope:** `vpn` (the VPN check), `geo` (the country rule) or `all`.
- **Time:** `15m`, `2h`, `7d` (up to a year) or `permanent`.
- **Reason:** optional; without one the rule says "no reason given".

The reply to `add` names the command that undoes it. Details and precedence: [Access rules](ACCESS_RULES.md).

## Dashboard, data and setup

| Command | What it does | Permission |
| --- | --- | --- |
| `/cg cloud status` | Whether the dashboard link is on, linked and syncing, and what is sent. | `connectionguard.command.cloud` |
| `/cg cloud link` | Your personal link to connect this server to the dashboard (valid 24 hours). | `connectionguard.command.cloud` |
| `/cg cloud sync` | Fetch changes made in the dashboard now instead of at the next sync. | `connectionguard.command.cloud` |
| `/cg cloud settings` · `reset-settings` | Which settings come from the dashboard; remove them so `config.yml` applies again. | `connectionguard.command.cloud` |
| `/cg cloud disable` · `enable` | Turn the dashboard connection off or on; remembered across restarts. | `connectionguard.command.cloud` |
| `/cg local status\|prepare\|reload` | State of [local lists and Intel](LOCAL_DATA.md); prepare or reload them. `update <source>` and `import <source> <file> <date>` refresh one source. | `connectionguard.command.local` |
| `/cg profile list` · `show <profile>` | Ready-made [lookup profiles](LOOKUP_PROFILES.md) to copy into `config.yml`; changes nothing itself. | `connectionguard.command.profile` |
| `/cg migrate` · `preview <plugin>` · `apply <id> reviewed` · `cancel` | [Move settings and rules from another anti-VPN plugin](MIGRATIONS.md). `apply` works only in the console. | `connectionguard.command.migrate` |
| `/cg policy …` | Test a policy before it applies: [replay and capture](POLICY_REPLAY.md), [activate and roll back](POLICY_VERSIONING.md). | `connectionguard.command.policy`, plus `.policy.capture` and `.policy.activate` for changes |
| `/cg probe` | Velocity only, with the experimental connection probe on: its local view. | `connectionguard.command.probe` |

## Maintenance

| Command | What it does | Permission |
| --- | --- | --- |
| `/cg update` | Installed and newest version and what is prepared. `install`, `cancel`, `rollback`, `check`, `notes [version]` and `auto off\|security\|all`: see [Updates](UPDATES.md). | `connectionguard.command.update` |
| `/cg reload` | Reload `config.yml` and the message files. Invalid settings are refused with a reason and the old ones stay active. A changed cache connection needs a restart. | `connectionguard.command.reload` |
| `/cg clear <player\|IP>` | Forget the cached VPN and country answers for one address, so its next login is checked again. | `connectionguard.command.clear` |
| `/cg clear all` | Forget every cached answer. The next logins cost lookups again. | `connectionguard.command.clear` |
| `/cg help` | The commands you may use, in groups. | `connectionguard.command.help` |

Unknown subcommands suggest the closest one ("Did you mean /cg doctor?"), and tab completion covers arguments.

## Notifications and exemptions

These permissions are not commands. Give them to staff and players as needed.

| Permission | Effect | Default on Paper/Spigot |
| --- | --- | --- |
| `connectionguard.notify.vpn` | One chat line per VPN, proxy or Tor refusal. Click it for the reason; **Allow** puts a 7-day allow rule into the chat box. Repeats within two minutes are folded into one line. | operators |
| `connectionguard.notify.geo` | The same for country refusals. | operators |
| `connectionguard.notify.player-intel` | [Player Intelligence](PLAYER_INTELLIGENCE.md) warnings about joining players. | operators |
| `connectionguard.notify.update` | A chat notice when a new version is out. | operators |
| `connectionguard.exemption.vpn` | Skip the VPN check. Needs LuckPerms and `behavior.vpn.use-permission-exemption: true`. | nobody |
| `connectionguard.exemption.geo` | Skip the country rule. Needs LuckPerms and `behavior.geo.use-permission-exemption: true`. | nobody |

On a proxy network, grant permissions on the proxy where Connection Guard runs. Exemption permissions are checked in LuckPerms before the player is in a world, so a permission set only for a world does not count. More: [Troubleshooting](TROUBLESHOOTING.md#an-exemption-permission-does-not-work).
