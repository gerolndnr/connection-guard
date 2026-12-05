# Player Intelligence

Player Intelligence is the third module next to VPN and Geo detection. VPN and Geo detection judge the connection. Player Intelligence looks at the account: when Connection Guard admits a login, it asks **Intel Cloud** for the player's report and tells your staff about anything worth checking, such as a ban in force on other networks or on public ban lists.

**It only informs.** It never denies, kicks or delays a login, it runs no command, and nothing in a report feeds access rules. The lookup runs on workers of its own, so a slow or unreachable Intel Cloud costs your players nothing.

A ban elsewhere is that server's claim, not proof. Ban lists also mark the victims of hacked accounts, and a famous name can collect bans from impersonators. Read the report, then decide yourself. Banning a player only because of a report is against the terms of Intel Cloud.

## Requirements

- The server is [linked to Connection Guard Cloud](CLOUD.md) (`/cg cloud link`). **An unlinked server never sends a UUID.** The plugin asks only after the cloud API has confirmed the link.
- An owner or admin of the network has accepted the terms that cover Player Intelligence in the dashboard. Until then, `/cg player` says so and join lookups pause; they are tried again every ten minutes, so accepting takes effect soon.
- The hosted cloud (`api.connectionguard.net`). A self-hosted `cloud.endpoint` has no Intel Cloud; `/cg player status` then shows it as unavailable.

Player Intelligence is on by default (`behavior.player-intelligence.enabled: true`), so a linked server needs no further setup:

```yaml
behavior:
  player-intelligence:
    enabled: true
    notify-staff: true
    notify-severity: warning
provider:
  cache:
    expiration:
      player: 30
```

## How a report arrives

1. Connection Guard admits a login whose account it verified (see below). The report is requested right away, before the player has finished joining. Admissions within 250 ms share one request of up to 100 players.
2. When the player has joined, staff are told about the report's flags, usually within a second or two of the join.
3. Some sources answer more slowly. Their sections are marked as still being fetched; Connection Guard asks again after the delay Intel Cloud names (at most twice) and announces only flags that are new.

## Who is looked up

Only accounts this server verified: an online-mode login (Mojang authenticated the account), or a UUID from a proxy whose forwarding Connection Guard verified. The UUID must be a premium Java UUID (version 4). An offline-mode ("cracked") UUID is derived from the name alone, so everyone who picks that name shares it; such logins are skipped, and so are Bedrock players through Floodgate and forwarded UUIDs Connection Guard could not verify.

When both the proxy and its backends run Connection Guard and are linked, each looks up on its own and staff get the warning twice. Turn it off on the backends (`behavior.player-intelligence.enabled: false`) and keep it on the proxy.

## What staff see

Each flag has a severity: **warning** (check before trusting the account), **notice** (worth a look) or **info** (context). `notify-severity: warning` (default) announces warnings only; `notice` also announces notices. Players with `connectionguard.notify.player-intel` get one line, for example:

> ⛨ Steve_1: Banned for cheating on… (+1) · not proof  [Details]

It fits the chat: as many flags as fit, the rest counted, every flag in full on hover. A click on the line or on **Details** runs `/cg player Steve_1`. The console line has every shown flag in full; it goes to the console even with `notify-staff: false`. A player is announced at most once every 10 minutes for the same flags, so reconnects don't flood the chat. Flag texts come from Intel Cloud in English; new kinds of flags appear without a plugin update.

## Commands

- `/cg player <player|UUID>` shows the whole report: all flags, then punishments (in force, totals, other networks, the last entries with their source), the account (first seen, a lower bound for its age, names), gameplay statistics, alt-account counts, servers it was seen on, and the sources that answered. Names work for players who joined since the last restart, a UUID works for anyone. Permission: `connectionguard.command.player`.
- `/cg player status` shows whether the server is linked, the notification settings and the counters: lookups, players, cache hits, warnings, follow-ups, joins without a verified decision, players skipped because the queue was full, failures and any pause. A second line shows [contributions](#contributions): their state, the connected ban plugins and the counts of queued, accepted, rejected and dropped items. `/cg providers` shows the same lines.

Both are operator-only by default on Paper/Spigot; grant them with your permission plugin on Velocity and BungeeCord.

## What is sent, and to whom

| When | Sent to your `cloud.endpoint` | Never sent |
| --- | --- | --- |
| A verified login is admitted | Lookup: the player's UUID | IP address, name, reason, rules |
| `/cg player <player>` | Lookup: that UUID | IP address, name |
| A verified player has joined | [Contribution](#contributions): UUID, name, how the account was verified, the signed skin, the address class and, only if nothing marked the address as a VPN, relay or hosting network, the address | Rules, verdict reasons, provider answers |
| A ban plugin punishes or lifts a punishment | [Contribution](#contributions): UUID, ban, mute, warning or kick, time, end, IP ban yes or no, category of the reason | Reason text, staff names, the IP of an IP ban, server names |
| A day ends (UTC), with Plan installed and once Intel Cloud takes playtime | [Contribution](#contributions): for verified players who joined that day, UUID, the day and the minutes Plan counted | Sessions, servers, AFK time, anything else Plan knows |

Requests go only to the cloud endpoint you configured, with this server's install credential, and only while the server is linked. The cloud API checks the link and the accepted terms and hands lookups and contributions to Intel Cloud, which answers from public ban lists it reads itself (the web pages of LiteBans, LibertyBans and AdvancedBan), what linked networks reported and public game statistics. Each report names its sources.

Reports are kept in memory only, for `provider.cache.expiration.player` minutes (default 30, at most 1440), never in SQLite, Redis or on disk. A report with sections still being fetched is kept only until Intel Cloud said it is worth asking again. Unlinking drops the cache.

Name Player Intelligence in your server's privacy information. [Privacy](PRIVACY.md#player-intelligence-linked-servers).

## Contributions

What linked networks report is one of Intel Cloud's sources. A linked server contributes too, so a ban on your network shows up on the next network the player joins, as a count ("banned on 1 other network") and never with your network's name.

Intel Cloud counts a network's reports for others once the network has been linked for 7 days and has seen at least 20 verified players in 30 days. A ban counts only if the player had joined that network before it, and a network's bans count only up to a daily share of its logins. What your own network reported never counts as another network in the reports you get.

Contributions start only when all of these hold:

- The server is linked and the cloud API has confirmed the link. Nothing is collected before, and unlinking drops everything not yet sent.
- An owner or admin of the network has accepted the terms that cover Player Intelligence.
- Contributions are on for the network in the dashboard (default for new links) and here: `cloud.contribute-player-intel: true` (default). `false` keeps everything on this server.

Before it collects anything, the plugin asks Intel Cloud which kinds it takes, with a request that carries no player data. The answer says whether contributions are on for the network and which kinds Intel Cloud takes. It asks again about every hour, so a dashboard switch takes effect without a restart. Kinds Intel Cloud does not take yet are not collected at all. The first time contributions start, the console says what is sent.

### What is contributed

- **Logins of verified accounts:** when a verified player (the same accounts as for lookups, see [Who is looked up](#who-is-looked-up)) has joined, Connection Guard sends the UUID, the name, how the account was verified and the skin and cape exactly as Mojang signed them. Intel Cloud checks Mojang's signature, so nobody can claim a name or skin for an account. From these logins Intel Cloud learns first and last sightings, names, skins and on which days an account played. A login is sent only after the player is in, never for a refused login.
- **The address, for alt-account counts only:** with the login, the address class (VPN, relay, hosting or unknown) is sent. The address itself is sent only if the class is unknown and the address is public. Intel Cloud hashes it at once with a secret key and the current month, never stores the address, keeps the hash 30 days and reports only how many accounts share an address, never which.
- **Punishments from ban plugins:** ban, mute, warning or kick, the UUID, when it was issued and when it ends, and whether it is an IP ban. The reason is sorted into a category on this server (cheating, evasion, chat, griefing, exploit, bot, scam, harassment, other or unknown), with terms in several languages. Only the category is sent. Lifting a punishment before it ends (unban, unmute, pardon) is sent as well, so Intel Cloud does not count it as in force. A punishment ending on time sends nothing.

- **Playtime from Plan Player Analytics** (only once Intel Cloud takes `playtime`; until then nothing is collected): for each verified player whose login was contributed, the minutes Plan counted on that UTC day, at most 1,440. On a proxy that is the sum over every server in Plan's database, the network's playtime; on a game server, that server's own sessions. Plan stores a session when it ends, so each day is sent just after midnight UTC, at noon and the next midnight, but only when the minutes changed. Intel Cloud keeps the highest value per player, network and day, so a proxy and a game server that both send never count a day twice. Reports show the minutes of the last 30 days, summed over trusted networks and your own.

Never sent: the reason text, staff names, server names, the address of an IP ban, punishments of offline-mode or Bedrock UUIDs, punishments of addresses without an account, and Plan's sessions, servers or AFK time.

### Ban plugins

| Plugin | Platforms | Install |
| --- | --- | --- |
| LiteBans | Paper/Spigot, Velocity, BungeeCord | Nothing more; Connection Guard reads LiteBans' events |
| AdvancedBan | Paper/Spigot, BungeeCord | Nothing more |
| BanManager | Paper/Spigot, Velocity, BungeeCord | Nothing more |
| LibertyBans 1.1.4 | Paper/Spigot, Velocity, BungeeCord | The [LibertyBans addon](../adapters/libertybans/README.md) |

Connection Guard only listens: it never changes a punishment, reads no database and keeps none of the ban plugin's classes. Punishments issued while Connection Guard runs are contributed; older ones are not uploaded. When a network runs its ban plugin on the proxy, install Connection Guard there too. `/cg player status` lists the connected ban plugins.

Other ban plugins can feed punishments through the [API](ADMISSION_API.md#punishment-feeds).

### Plan Player Analytics

Plan 5 with its Query API, on Paper/Spigot, Velocity or BungeeCord: nothing more to install. Connection Guard asks Plan through its public Query API (`CommonQueries#fetchPlaytime`), on a thread of its own and with a short pause between players. It reads only the minutes per day, never writes, and keeps none of Plan's classes. Players that joined while Connection Guard was stopped, and days older than six days, are not sent. `/cg player status` shows `plan` among the connected plugins and the counts of player-days waiting, reported and failed.

### Delivery

Contributions wait in memory (at most 5,000) and go out about every 30 seconds in compressed batches of up to 500, in a request of their own, never with the dashboard sync. A failed batch is sent again with the same ID, so Intel Cloud counts nothing twice; after two days or 48 attempts it is dropped. Nothing is written to disk, so a restart drops what was not sent yet. `/cg player status` counts queued, accepted, rejected and dropped items.

## Limits

- At most 64 requests wait in the local queue. A join wave larger than that leaves the rest without a report until they join again; `/cg player status` counts them as skipped.
- When Intel Cloud answers that it is busy (HTTP 429), lookups pause for the time it names. `/cg player` waits for that pause too.
- No flag does not mean a clean history: public ban lists cover mostly smaller servers, and large networks rarely publish their bans.
