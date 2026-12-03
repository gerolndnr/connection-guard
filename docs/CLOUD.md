# Connection Guard Cloud (optional dashboard)

Available in Connection Guard 0.5.0.

Connection Guard Cloud is a free, optional web dashboard at **https://app.connectionguard.net**. It shows what Connection Guard checked, who it refused and why, provider health and quota, and totals over 24 hours to 90 days.

The plugin works fully without it. No account is required to use Connection Guard.

## How it behaves

- **Logins never wait on the cloud.** The link runs on one background thread. If the cloud is unreachable, players join exactly as before. Entries are buffered (at most 5,000), and older ones are dropped with a counter.
- **On by default, off in one line.** Any of these turns it off completely, so no request goes to connectionguard.net:
  - `cloud.enabled: false` in `config.yml`
  - `/cg cloud disable` (remembered across restarts; `/cg cloud enable` undoes it)
  - environment variable `CONNECTIONGUARD_CLOUD=false` or JVM flag `-Dconnectionguard.cloud=false` (for hosts and CI)
- **Linking.** A fresh installation shows a framed console block with a bright title and setup URL through the platform's native console renderer. When the background API provides the server link, it shows that link on its own line (valid for 24 hours). An unlinked server shows its current link again after a restart or code change; a confirmed linked server has no setup prompt. `/cg cloud link` shows the current link on demand. About two seconds after joining, operators (Paper/Spigot/Folia) or staff with `connectionguard.command.cloud` (including proxies) receive a colored clickable setup hint **once per person per installation**, including across reloads and clean restarts. Only the proxy sends the in-game hint when backend forwarding is enabled. If registration is still in progress, a fresh installation points to the dashboard and `/cg cloud link`; existing identities await confirmed link state. No hint or player task is scheduled when Cloud is disabled. Notice suppression uses bounded UUID hashes in `cloud/staff-dashboard-notices-v1.json`, kept locally and never sent to Cloud. Console/join/command setup links carry `src=console|join|command` for the dashboard's existing setup-source attribution. Open the link, sign in with Discord, name your network and accept the data processing terms. The setup assistant helps choose VPN/country rules and asks you to join your server to see a check.
- **Fleets.** For networks or hosting panels, create a network token in the dashboard and set `cloud.network-token`. New servers then join the network without a link.

## What is sent

| State | Sent to `api.connectionguard.net` | Never sent |
| --- | --- | --- |
| Off | Nothing | — |
| On, not linked (default) | Anonymous install ID, platform and version, plugin and Java version, mode (OBSERVE/ENFORCE), totals per interval (checks, admitted, refused, VPN found, cache hits, latency p50/p95, counts per country and reason), provider health (attempts, answers, local daily usage; no keys) | Player IPs, UUIDs, names, network signals, API keys, webhook URLs, console commands |
| Linked, terms accepted | Additionally, one entry per check: time, IP, verified UUID where available, verdict and reason, what each provider said (country, ASN, ISP, risk), matched rules and, from 0.6.2, the name reported at login if available; [network signals](#network-signals) if enabled | API keys, console commands |
| Linked, [Player Intelligence](PLAYER_INTELLIGENCE.md) on (default) | Additionally, to `/v1/intel/lookup`: the UUID of each admitted player whose account this server verified, and of each `/cg player` lookup | IP addresses and names in lookups |
| Linked, terms covering Player Intelligence accepted, [contributions](PLAYER_INTELLIGENCE.md#contributions) on (default) | Additionally, to `/v1/intel/contributions`: for verified players who joined, UUID, name, verification, signed skin, address class and, only for an address no source marked as VPN, relay or hosting, the address; punishments of supported ban plugins as UUID, type, time, end, IP ban yes or no and reason category, and early revocations; with Plan installed and once Intel Cloud takes playtime, minutes per UTC day of those players; first a request without player data asking whether the network contributes | Reason texts, staff names, server names, the address of an IP ban, rules |

The hosted Cloud only stores a reported name if the network has accepted the [data processing agreement of 28 November 2026](https://connectionguard.net/dpa) or a later version covering it. Otherwise it discards the name on receipt and keeps the rest of the decision. An authorised network owner or admin can accept from the dashboard banner. The Decisions search matches stored names; an unverified identity is marked “Not verified”.

The exact wire format is open source: `packages/protocol` in `gerolndnr/connection-guard-cloud`.

From 0.6.0, Cloud sync can also send bounded anonymous metadata for Connection Guard's own exceptions to error tracking and the linked dashboard, without exception messages or player data. `cloud.error-reports: false` disables it independently; all Cloud off switches disable it too. [Report fields, limits and privacy controls](PRIVACY.md).

## Network signals

From 0.6.2, a sync every six hours carries network signals for [Connection Guard Intel](https://connectionguard.net/intel), on servers linked to a network. Unlinked servers send none (only the anonymous totals above); logins before linking are not counted later. Per IPv4 /24 or IPv6 /48 prefix seen in the six-hour window, the plugin sends counts: logins, distinct accounts, VPN-positive checks, refusals, logins of accounts with an active ban (from a selected ban addon), and logins the operator allowed with an access rule. At most 512 prefixes per six-hour window; the rest is a single overflow count.

- **Never sent:** full addresses, UUIDs, names, rule IDs or reasons. Accounts are counted in memory for the current window only. Private, loopback, CGNAT and link-local addresses are skipped.
- **Purpose:** many accounts from one prefix on many unrelated servers point to a shared exit such as a residential proxy; bans and operator allowances label such prefixes. Connection Guard aggregates the signals of all servers and publishes only prefixes reported by several networks, as a review-only list in Intel.
- **Storage:** raw signals are kept 7 days; the aggregate keeps prefixes and totals only.
- **Default:** `cloud.contribute-signals: auto` enables contribution for new links only. Already-linked upgrades remain off, including after restart; `true` explicitly opts them in. No signals are sent before linking.
- **Off:** `cloud.contribute-signals: false` and reload, or any Cloud off switch. Existing installations get a one-time console notice once linked; `/cg cloud status` and `/cg doctor full` show the state. An older Cloud API that rejects the field gets one same-batch retry without it.

### Connection-probe counts (Velocity)

With network signals on, Velocity servers also measure each login's connection, observe only, and send counts with the same six-hour sync. The probe never blocks and never changes a verdict; its only request is the session check below. Unlinked servers and servers with `cloud.contribute-signals: false` do not run it at all.

- **What is measured, on the server:** the segment size and TCP options of the player's connection, the kernel round trip against the game's ping (a gap means a proxy in between), protocol version, client brand (as one of a few known names or "other"), how the server address was typed (name or bare IP), Bedrock device (Floodgate), whether the locale's country matches the lookup's country, login timing, whether the account is new, and per network prefix: number of accounts, spread of their pings, skins shared by several accounts.
- **Session check (online mode):** after Velocity has authenticated a player, the plugin asks Mojang's session server once more with the same username and server hash, now adding the player's IP address, as Velocity itself does with `prevent-client-proxy-connections`. The result is one of `match`, `mismatch` (Mojang registered the join from another network than the game connection, so the game traffic took another path: a SOCKS or game proxy, bots behind proxy lists, a service joining for the player), `unknown` (Mojang no longer answers for that join), `error`, `skipped` or `enforced` (Velocity already checks). Mojang already knows the address from the client's own join request; the plugin sends nothing else. At most 60 checks a minute; any error or rate limit pauses it for at least ten minutes, so the proxy's own logins never compete with it. The cloud's sync response can lower the share of logins checked (`probe.session_check`), and `experimental.connection-probe.session-check: false` turns it off. To compute the server hash the plugin reads the client's encrypted shared secret on its way to Velocity, decrypts it with the proxy's key in memory, hashes it and wipes it.
- **What is sent:** per six-hour window, how often each value occurred on logins Connection Guard judged VPN, hosting or clean or could not judge, for example "segment size of a WireGuard tunnel: 40 on VPN logins, 2 on clean ones". Besides single values, the plugin counts combinations of seven coarse traits (segment size, ping gap, session check, brand, locale match, new account, how the login ended) as a short code, because only combinations show how traits work together. A combination is sent only once at least three logins on the server had it; rarer ones wait up to seven days and are then counted only as "suppressed". If a window has more than 600 single-value counts, the rarest values of the signals with the most values are counted together as `_other`, so totals stay exact. Never a single login, address, prefix, account, name, skin or locale. Windows with fewer than five logins wait for the next one. Each window carries `schema`, the version of these definitions (`ProbeCounts.SCHEMA`).
- **Local state:** `experiments/key` (a random key) and `experiments/seen-accounts` (keyed hashes of accounts seen, at most 200,000) so new accounts can be told apart. The per-login records are held in memory for the window only.
- **Purpose:** to measure which of these traits identify VPNs and proxies, before any of them is used for detection.
- **Storage:** the hosted Cloud sums each day's windows into daily totals per network, schema and value the next day and deletes the windows. The daily totals are kept 90 days, or until the network is deleted. They stay per network so a finding can be checked on several networks; anything published is a total across networks. Codebook and analysis notes: the cloud repository's `docs/PROBE_DATA.md`.
- **Local experiment:** `experimental.connection-probe.enabled: true` runs the probe on any Velocity server, logs one line per player and can keep a local journal (`ci/fixtures/connection-probe/README.md`); that journal is never sent.

- **Storage:** entries are kept 30 days, hourly totals 13 months, unlinked installs without contact are deleted after 30 days. Data is stored in the EU.
- **Roles:** the server operator is the controller for their players' data; Connection Guard processes it only to show the dashboard. Network signals and connection-probe counts are the exception: Connection Guard uses them for its own purpose, Intel lists and detection for every server.

## Configuring the plugin from the dashboard

The 0.6.0 candidate allowlist additionally accepts explicit Boolean switches
`provider.vpn.blackbox.enabled`, `provider.vpn.ipcheck.enabled` and
`provider.vpn.zowi.enabled`. Missing local selections snapshot as `false` and
are never automatically activated on upgrade. Their health and event IDs are
`vpn-blackbox`, `vpn-ipcheck`, `vpn-zowi`. A positive `vpn-blackbox` source means
aggregate VPN/proxy/Tor/hosting/cloud membership and must be labelled that way
by the dashboard. The existing strict event schema and `VPN_FLAG` enum are
retained; no extra reason field or personal-data category is sent. Dashboard
allowlist/display deployment is required before merge and does not change
provider order automatically.
[Player-IP recipients and opt-in](PROVIDERS.md#new-keyless-recipients-in-060).

Most everyday settings can be changed in the dashboard under **Settings**, in plain language instead of YAML:

- protection mode (OBSERVE or ENFORCE)
- VPN providers, with their API keys and the number of votes needed
- country rules (off, block selected, allow only selected) and the country lookup service
- what happens on a hit: refuse, notify staff, post to a Discord webhook
- what happens when a lookup fails
- exemptions (player names or IPs)
- cache durations

How it works:

- **Dashboard values take priority over `config.yml`.** They are stored in `plugins/<plugin>/cloud/managed-config.json` (owner-readable only) and layered over `config.yml` in memory on every load and reload. **`config.yml` itself is never written**, and every setting you did not change in the dashboard still comes from it.
- **Same validation as `/cg reload`.** A change is applied without a restart through the normal reload. If the server rejects it (for example, more required votes than enabled providers), the previous settings stay active and the dashboard shows the reason.
- **API keys and webhook URLs** are sent once, encrypted at rest in the cloud until the server confirms them, and then deleted from the cloud. Afterwards the dashboard only shows whether a key is set and its last four characters.
- **Never configurable remotely:** console commands on a hit (`execute-command`), the cache type and Redis connection, identity and forwarding, transport/worker tuning, overload limits, integrations, local-list definitions and custom-provider definitions. These stay in `config.yml` only.
- **Back to `config.yml`:** use "Reset to config.yml" in the dashboard, or `/cg cloud reset-settings` on the server (works even with the cloud off). `/cg cloud settings` lists which values come from the dashboard; `/cg doctor` shows the cloud state.

## 0.6.1: provider order from the dashboard

The plugin snapshot unlocks the dashboard's existing Order control, sequential/
parallel switch, services-per-player limit, IPQuery and IPQualityScore switches,
and the protected IPQualityScore key. Older plugins keep these gated controls
read-only. This package changes the plugin contract, not the deployed dashboard.

Managed paths: `provider.vpn-failover.order` (up to16IDs, each up to64characters),
`provider.vpn-failover.enabled`, `provider.max-external-attempts` (1..16),
`provider.vpn.ipquery.enabled`, `provider.vpn.ipqualityscore.enabled` and
`provider.vpn.ipqualityscore.api-key`. Choosing an order never enables a service.
Unknown or duplicate IDs reject the entire change with a safe dashboard reason;
existing active settings and overlay are preserved. Declared custom/extension
sources remain accepted; their definitions and URLs still belong to config.yml.

Partial lists are valid: other enabled sources follow under existing ranking
rules, local Tor/Intel always precede APIs and IP-API stays last even if listed.
An empty list is valid. The configured list is reported exactly, including local
legacy extension IDs longer than64characters; such IDs cannot be rewritten by
the dashboard's narrower64-character input contract. They are not truncated.

Dashboard values take precedence in memory on every normal reload, with no
restart or config.yml rewrite. A changed effective source chain gets a separate
cache namespace so answers from a different chain are not reused. Returning to
the same effective chain may reuse still-valid facts from its matching namespace. `/cg cloud settings` reports the
managed paths; reset restores local settings. An absent order in an older file
is displayed as the bundled new-install template recommendation, as requested;
the legacy runtime's missing-order behavior is unchanged until an operator
actually saves a managed order. Missing new provider switches snapshot as off.
API keys use the existing keep/clear/redacted-state contract; the full key never
appears in snapshots. Existing per-source budgets and the optional process-wide
API cap are not reset by an order change. No new player event or data type.

## What else the dashboard can do on your server

Besides settings, only a fixed set of actions is enforced by the plugin itself:

- add or remove an allow, deny or exempt access rule
- clear cache entries
- unlink

Anything outside this set is refused and reported as failed.

## Self-hosting

The backend is open source (AGPL-3.0). Point `cloud.endpoint` at your own deployment (HTTPS required; plain HTTP only for `localhost`).

## Commands and permission

`/cg cloud status | link | sync | settings | reset-settings | enable | disable` needs `connectionguard.command.cloud`. `/cg doctor` includes the cloud state.

## Current development coverage

The integrated bridge currently matches the original protocol-1 settings: ProxyCheck, IP-API, IPHub and VPNAPI, country settings, basic webhook routing, exemptions, mode and cache duration. IPQualityScore, local/custom/addon sources and richer webhook options remain available through `config.yml`; the dashboard must gain compatible fields before it can manage them. Fractional risk values are retained by the native decision engine; the older Cloud event schema can represent only integer risk values.

This bridge does not yet report the newer `rule_expiry` capability, so a compatible dashboard must keep its time-limited rule controls unavailable for this build. Existing generic dashboard access rules are separate from the planned verified identity/challenge-specific temporary exemptions.

Versioned local qualification drivers and their limits are in `ci/fixtures/cloud/README.md`. Native Paper, Folia and Bungee tests exercise complete accepted/rejected configuration drafts, custom-language retention, reset, persisted switch-off, real synthetic logins and shutdown during a deliberately hanging Cloud request. The separate browser fixture uses the existing setup/settings UI and an immutable **3e8771ee8ba19de0d59ec7f8f20764b05082a2e7** Cloud source copy on loopback; its hard-coded protocol fixture label refers to that source. No production Cloud, Discord OAuth or real operator onboarding is claimed by these tests.

## Dashboard access rules and compatibility

IP/CIDR rules can be permanent or time limited. Version 0.5.0 reports `rule_expiry`: UTC deadlines persist locally, expired rules never permit access, and background sync removes expired records. An invalid or already expired deadline rejects the command. These are operator access rules; they are not automatic identity-bound challenge grants.

The coordinated dashboard also exposes the keyless-provider and Intel controls listed above. Configure native IPQualityScore, precise source-risk policy and advanced rich-webhook fields locally using their guides; those controls are not yet exposed in the dashboard. Cloud protocol v1 displays legacy integer risk; local decisions, caches, explain output and rich webhooks retain exact decimal risk. Unsupported remote fields reject the whole draft instead of partially applying it.


## Connection Guard Intel — 0.6.0

Fresh installations select the built-in signed local Intel bundle before VPN APIs;
existing installations must opt in. Daily background HTTPS downloads contact
https://intel.connectionguard.net/ without transmitting player IPs, UUIDs or names.
All four lists activate together after ECDSA P-256 signature, size and SHA-256
verification. Missing/unlisted/stale data is UNKNOWN (default72h); VPN/TOR blocks,
RELAY (Cloudflare WARP, iCloud Private Relay) and HOSTING count as VPN by default (`relay: VPN`, `hosting: BLOCK`); `relay: ALLOW` and `hosting: REVIEW` restore the earlier behaviour.
Endpoint/key are bundled and cannot be managed remotely. See
[local setup, precedence, attribution and test boundaries](LOCAL_DATA.md#built-in-connection-guard-intel-060).
Cloud source `connectionguard-intel` uses the coordinated optional source fields
`types` and `data_as_of`; unknown values are omitted. These features are included in 0.6.0.
The full competitive benchmark of the published artifact remains pending.
### Apply dashboard changes now (from 0.6.0)

Run `/cg cloud sync` to request one immediate check-in on the background worker. The command acknowledges immediately and then reports the applied settings version, that settings are up to date, or the existing failure state. It uses the same validation, reload and rollback path as automatic sync. Delivered settings are reported back after the existing five-second minimum delay; regular sync continues afterwards. If the server is busy, settings stay pending and retry automatically.

Only linked servers with Cloud running can use this command, with `connectionguard.command.cloud`. At most one manual sync is accepted every ten seconds across callers and reloads, and one request can be queued or running at a time. An unlinked/off server sends no request from the command. A Cloud 429 keeps the pending sequence/batch and honors the retry delay without increasing transport-error backoff. No additional data fields or recipient are introduced by a manual sync.

The server advertises `sync_command` in `status.capabilities`; the dashboard may show the command hint only for capable servers.
