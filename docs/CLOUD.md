[← All docs](README.md)

# Dashboard (Connection Guard Cloud)

Connection Guard Cloud is a free, optional web dashboard at **https://app.connectionguard.net**. It shows what Connection Guard checked, who it refused and why, provider health and quota, and totals over 24 hours to 90 days. You can manage rules and most settings there.

The plugin works fully without it. No account is required to use Connection Guard.

## Link your server

1. Open the personal link from the console. It appears in the startup block of a new installation, and again at every start while the server is not linked. `/cg cloud link` shows it on demand. It is valid for 24 hours.
2. Sign in with Discord, name your network and accept the data processing terms.
3. The setup assistant helps you choose VPN and country rules and asks you to join your server to see a first check.

About two seconds after they join, operators (on Paper, Spigot and Folia) and staff with `connectionguard.command.cloud` (also on proxies) get a clickable hint with the link, once per person and installation. On a network with forwarding, only the proxy sends it.

**Several servers or a hosting panel:** create a network token in the dashboard and set `cloud.network-token` in each `config.yml`. New servers then join the network without a link.

## Turn it off

The dashboard connection is on by default. Any of these turns it off completely, so no request goes to connectionguard.net:

- `cloud.enabled: false` in `config.yml`
- `/cg cloud disable` (remembered across restarts; `/cg cloud enable` undoes it)
- environment variable `CONNECTIONGUARD_CLOUD=false` or JVM flag `-Dconnectionguard.cloud=false` (for hosts and CI)

The off switch covers the dashboard, error reports, network signals and Player Intelligence. It does not affect the detection services, Connection Guard Intel's list downloads or update checks through Intel; see [Privacy](PRIVACY.md) for every data flow.

## How it behaves

- **Logins never wait on the cloud.** The link runs on one background thread. If the cloud is unreachable, players join exactly as before. Entries are buffered (at most 5,000), and older ones are dropped with a counter.
- **Changes from the dashboard** arrive with the next background sync, or at once with `/cg cloud sync`.

## What is sent

| State | Sent to `api.connectionguard.net` | Never sent |
| --- | --- | --- |
| Off | Nothing | — |
| On, not linked (default) | Anonymous install ID, platform and version, plugin and Java version, mode (OBSERVE/ENFORCE), totals per interval (checks, admitted, refused, VPN found, cache hits, latency p50/p95, counts per country and reason), provider health (attempts, answers, local daily usage; no keys) | Player IPs, UUIDs, names, network signals, API keys, webhook URLs, console commands |
| Linked, terms accepted | Additionally, one entry per check: time, IP, verified UUID where available, verdict and reason, what each provider said (country, ASN, ISP, risk), matched rules and the name reported at login if available; [network signals](#network-signals) if enabled | API keys, console commands |
| Linked, [Player Intelligence](PLAYER_INTELLIGENCE.md) on (default) | Additionally, to `/v1/intel/lookup`: the UUID of each admitted player whose account this server verified, and of each `/cg player` lookup | IP addresses and names in lookups |
| Linked, terms covering Player Intelligence accepted, [contributions](PLAYER_INTELLIGENCE.md#contributions) on (default) | Additionally, to `/v1/intel/contributions`: for verified players who joined, UUID, name, verification, signed skin, address class and, only for an address no source marked as VPN, relay or hosting, the address; punishments of supported ban plugins as UUID, type, time, end, IP ban yes or no and reason category, and early revocations; with Plan installed and once Intel Cloud takes playtime, minutes per UTC day of those players; first a request without player data asking whether the network contributes | Reason texts, staff names, server names, the address of an IP ban, rules |

The hosted Cloud only stores a reported name if the network has accepted the [data processing agreement of 28 November 2026](https://connectionguard.net/dpa) or a later version covering it. Otherwise it discards the name on receipt and keeps the rest of the decision. An authorised network owner or admin can accept from the dashboard banner. The Decisions search matches stored names; an unverified identity is marked "Not verified".

Cloud sync also carries anonymous reports about Connection Guard's own errors (exception type and Connection Guard code lines only, never messages or player data). `cloud.error-reports: false` turns them off on their own. [Details](PRIVACY.md#error-reports).

The exact wire format is open source: `packages/protocol` in [gerolndnr/connection-guard-cloud](https://github.com/gerolndnr/connection-guard-cloud).

## Network signals

A sync every six hours carries network signals for [Connection Guard Intel](https://connectionguard.net/intel), on servers linked to a network. Unlinked servers send none (only the anonymous totals above); logins before linking are not counted later. Per IPv4 /24 or IPv6 /48 prefix seen in the six-hour window, the plugin sends counts: logins, distinct accounts, VPN-positive checks, refusals, logins of accounts with an active ban (from a selected ban addon), and logins the operator allowed with an access rule. At most 512 prefixes per six-hour window; the rest is a single overflow count.

- **Never sent:** full addresses, UUIDs, names, rule IDs or reasons. Accounts are counted in memory for the current window only. Private, loopback, CGNAT and link-local addresses are skipped.
- **Purpose:** many accounts from one prefix on many unrelated servers point to a shared exit such as a residential proxy; bans and operator allowances label such prefixes. Connection Guard aggregates the signals of all servers and publishes only prefixes reported by several networks, as a review-only list in Intel.
- **Storage:** raw signals are kept 7 days; the aggregate keeps prefixes and totals only.
- **Default:** `cloud.contribute-signals: auto` turns them on for servers linked after installing 0.6.2 or later. Servers that were already linked when they upgraded stay off unless you set `true`.
- **Off:** `cloud.contribute-signals: false` and `/cg reload`, or any Cloud off switch. `/cg cloud status` and `/cg doctor full` show the state.

### Connection-probe counts (Velocity)

With network signals on, Velocity servers also measure each login's connection, observe only, and send counts with the same six-hour sync. The probe never blocks, never changes a verdict and adds no request; unlinked servers and servers with `cloud.contribute-signals: false` do not run it at all.

- **What is measured, on the server:** the segment size and TCP options of the player's connection, the kernel round trip against the game's ping (a gap means a proxy in between), protocol version, client brand (as one of a few known names or "other"), how the server address was typed (name or bare IP), Bedrock device (Floodgate), whether the locale's country matches the lookup's country, login timing, whether the account is new, and per network prefix: number of accounts, spread of their pings, skins shared by several accounts.
- **Counts (all versions):** per six-hour window, how often each value occurred on logins Connection Guard judged VPN, hosting or clean or could not judge, for example "segment size of a WireGuard tunnel: 40 on VPN logins, 2 on clean ones". Windows with fewer than five logins wait for the next one.
- **One record per login (from 0.7.1):** after each window, one cleaned record per measured login, in batches of up to 1,000 to `POST /v1/probe/records`, so traits can be compared per login and retries of one player told apart. A record holds the measured values (exact segment size, TCP options, round trips in whole milliseconds, login timings to 10 ms), the check's result (decision, reason, each source's answer, the exact AS number and the country), the UTC hour, and two weekly pseudonyms: one for the account, one for its /24 or /48, made with this server's key and the calendar week, so they change every week and cannot be reversed by the Cloud. Never the address, prefix, UUID, name, skin, locale, typed server address or exact time. At most 4,096 records per window.
- **Local state:** `experiments/key` (a random key that never leaves the server) and `experiments/seen-accounts` (keyed hashes of accounts seen, at most 200,000) so new accounts can be told apart. The raw per-login records are held in memory for the window only.
- **Purpose:** to measure which of these traits identify VPNs and proxies, and which mark ordinary home connections, before any of them is used for detection.
- **Storage:** the hosted Cloud sums each day's windows into daily totals per value the next day and deletes the windows; the daily totals are kept 24 months (days from before that change 90 days). Records are kept 24 months in Cloudflare R2 in the EU, then deleted, and earlier when the network is deleted. The period allows comparisons across two full years and plugin versions; both are evaluated for statistical purposes only. Both are read only as totals across servers.
- **Off:** `cloud.contribute-probe-records: false` stops the records and keeps the counts; `cloud.contribute-signals: false` stops both. `/cg cloud status` shows both lines.
- **Local experiment:** `experimental.connection-probe.enabled: true` runs the probe on any Velocity server, logs one line per player, enables `/cg probe` and can keep a local journal ([fixture notes](../ci/fixtures/connection-probe/README.md)); that journal is never sent.

## Storage and roles

- **Storage:** entries are kept 30 days, hourly totals 13 months, unlinked installs without contact are deleted after 30 days. Data is stored in the EU.
- **Roles:** the server operator is the controller for their players' data; Connection Guard processes it only to show the dashboard. Network signals, connection-probe counts and records are the exception: Connection Guard uses them for its own purpose, Intel lists and detection for every server.

<a id="061-provider-order-from-the-dashboard"></a><a id="configuring-the-plugin-from-the-dashboard"></a><a id="apply-dashboard-changes-now-from-060"></a>

## Change settings in the dashboard

Most everyday settings can be changed under **Settings**, in plain language instead of YAML:

- protection mode (OBSERVE or ENFORCE)
- VPN services, their order, API keys and whether they are asked one after another or in parallel
- country rules (off, block selected, allow only selected) and the country lookup service
- what happens on a hit: refuse, notify staff, post to a Discord webhook
- what happens when a lookup fails
- exemptions (player names or IPs)
- cache durations

How it works:

- **Dashboard values take priority over `config.yml`.** They are stored in `cloud/managed-config.json` in the plugin folder (owner-readable only) and layered over `config.yml` in memory on every load and reload. **`config.yml` itself is never written**, and every setting you did not change in the dashboard still comes from it.
- **Same validation as `/cg reload`.** A change is applied without a restart. If the server rejects it (for example, more required votes than enabled providers), the previous settings stay active and the dashboard shows the reason.
- **API keys and webhook URLs** are sent once, encrypted at rest in the cloud until the server confirms them, and then deleted from the cloud. Afterwards the dashboard only shows whether a key is set and its last four characters.
- **Never configurable remotely:** console commands on a hit (`execute-command`), the cache type and Redis connection, identity and forwarding, transport/worker tuning, overload limits, integrations, local-list definitions and custom-provider definitions. These stay in `config.yml` only.
- **Apply now:** `/cg cloud sync` fetches pending changes at once instead of at the next sync (at most once every ten seconds).
- **Back to `config.yml`:** use "Reset to config.yml" in the dashboard, or `/cg cloud reset-settings` on the server (works even with the cloud off). `/cg cloud settings` lists which values come from the dashboard.

Choosing an order never turns a service on, and local sources always stay first. Advanced options such as IPQualityScore strictness, risk rules and rich webhook fields stay in `config.yml`.

## What else the dashboard can do on your server

Besides settings, only a fixed set of actions is carried out by the plugin itself:

- add or remove an allow, deny or exempt access rule, permanent or until a set time (keep the server clock correct; an expired rule never lets anyone in)
- clear cache entries
- unlink

Anything outside this set is refused and reported as failed. The dashboard can never run a console command.

## Self-hosting

The backend is open source (AGPL-3.0). Point `cloud.endpoint` at your own deployment (HTTPS required; plain HTTP only for `localhost`). A self-hosted endpoint has no Intel Cloud, so Player Intelligence is unavailable there.

## Commands

`/cg cloud status | link | sync | settings | reset-settings | enable | disable`, permission `connectionguard.command.cloud`. `/cg doctor` includes the cloud state. [All commands](COMMANDS.md).
