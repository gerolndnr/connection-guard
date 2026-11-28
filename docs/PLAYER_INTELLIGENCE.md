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

> Connection Guard | Steve_1 - Banned for cheating on 1 other network, ban still in force. Not proof: /cg player Steve_1

The same line goes to the console even with `notify-staff: false`. A player is announced at most once every 10 minutes for the same flags, so reconnects don't flood the chat. Flag texts come from Intel Cloud in English; new kinds of flags appear without a plugin update.

## Commands

- `/cg player <player|UUID>` shows the whole report: all flags, then punishments (in force, totals, other networks, the last entries with their source), the account (first seen, a lower bound for its age, names), gameplay statistics, alt-account counts, servers it was seen on, and the sources that answered. Names work for players who joined since the last restart, a UUID works for anyone. Permission: `connectionguard.command.player`.
- `/cg player status` shows whether the server is linked, the notification settings and the counters: lookups, players, cache hits, warnings, follow-ups, joins without a verified decision, players skipped because the queue was full, failures and any pause. `/cg providers` shows the same line.

Both are operator-only by default on Paper/Spigot; grant them with your permission plugin on Velocity and BungeeCord.

## What is sent, and to whom

| When | Sent to your `cloud.endpoint` | Never sent |
| --- | --- | --- |
| A verified login is admitted | The player's UUID | IP address, name, reason, rules |
| `/cg player <player>` | That UUID | IP address, name |

Requests go only to the cloud endpoint you configured, with this server's install credential, and only while the server is linked. The cloud API checks the link and the accepted terms and hands the UUIDs to Intel Cloud, which answers from public ban lists (for example Mizan), what linked networks reported and public game statistics. Each report names its sources. This version only asks; it sends no ban records of its own.

Reports are kept in memory only, for `provider.cache.expiration.player` minutes (default 30, at most 1440), never in SQLite, Redis or on disk. A report with sections still being fetched is kept only until Intel Cloud said it is worth asking again. Unlinking drops the cache.

Name Player Intelligence in your server's privacy information. [Privacy](PRIVACY.md#player-intelligence-linked-servers).

## Limits

- At most 64 requests wait in the local queue. A join wave larger than that leaves the rest without a report until they join again; `/cg player status` counts them as skipped.
- When Intel Cloud answers that it is busy (HTTP 429), lookups pause for the time it names. `/cg player` waits for that pause too.
- No flag does not mean a clean history: public ban lists cover mostly smaller servers, and large networks rarely publish their bans.
