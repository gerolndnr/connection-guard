# Changelog

## Next release after 0.7.0 — unreleased

### Country lookups

- New country service **IP2Location.io**: `provider.geo.service: 'IP2Location'`. It answers over HTTPS, 1,000 lookups a day without a key and 50,000 a month with a free key in `provider.geo.ip2location.api-key`. The key travels in a request header, never in the address. Without a key Connection Guard stops at 1,000 lookups a day; with one it leaves the allowance to the service. When the keyless allowance is used up, lookups rest until 00:00 UTC instead of retrying every minute.
- IP2Location.io looks up countries only and never votes on VPNs: its free plans report open proxies alone. Its free and keyless use asks for a visible credit, for example "This server uses IP2Location.io IP geolocation web service." Existing configurations are not changed; the shipped geo service stays Disabled.

## 0.7.0 — unreleased

### Updates

- New releases are announced: in the startup line (`0.7.1 available: /cg update`), once in the console when one appears while the server runs, and as a chat notice with **What is new** and **Prepare update** buttons for staff with `connectionguard.notify.update` (default: operators). Security and critical releases, and replacements for a withdrawn version, are repeated daily.
- `/cg update install` downloads the newest release, checks it against a signed release list (ECDSA P-256 signature, exact size and SHA-256, downloads only from GitHub and Modrinth) and prepares it for the next restart. Paper, Folia and Spigot load it from `plugins/update/`; Velocity and BungeeCord replace their JAR as the last step of stopping. Nothing restarts on its own.
- `/cg update` shows the installed and newest version, `cancel` removes a prepared release, `rollback` prepares the previous version where the release list marks that safe, `notes` shows what is new, `check` asks now. `/cg update auto security|all` prepares releases by itself; the default is off.
- Settings: `updates.notify` (default `true`), `updates.channel` (`stable` or `beta`), optional `updates.auto`. Permissions `connectionguard.command.update` and `connectionguard.notify.update`.
- The release list comes from a host the server already talks to: `intel.connectionguard.net` with Intel on, otherwise the Cloud endpoint when linked; without both only `/cg update check` asks. A check sends no player data and no server identifier. See [docs/UPDATES.md](docs/UPDATES.md).
- At start the console also says when a prepared update did not load, when more than one Connection Guard JAR is in `plugins/`, and which options of the new version your `config.yml` lacks. `config.reference.yml` lists every option with its default; it is never read.
- Releases are rebuilt from their tag and must match the published JAR bit for bit before they enter the list; the build is attested (`gh attestation verify`).

### Startup console

- A new installation gets one block once the server is up; every later start gets one status line (`Connection Guard 0.7.0 · Protection active · Enforce · Cloud off`) with changes for this server below it. Notices that arrive late, such as a message-file upgrade, join that block instead of standing alone.
- The block or status line follows the server's own "Done": on Paper and Spigot on the first tick, on Velocity a quarter second after the proxy's listener is bound (no longer a fixed second after initialisation, which on a slow start could also land before "Done").
- A new installation registers with Connection Guard Cloud right away, so its block can show the personal dashboard link; so does a Cloud switched on with `/cg cloud enable`. A restart of a server whose registration has not succeeded yet, for example because the Cloud is unreachable from its host, waits 10 to 19 seconds like every other start instead of asking in its first seconds and again 5 to 9 seconds later.
- The console prints no privacy notices any more: not in the first block, not after the status line, and not when error reports, network signals or Player Intelligence contributions start. What is sent is in [Privacy](docs/PRIVACY.md); `/cg cloud status` and `/cg player status` show what is on.

### Packaging

- Added an optional thin plugin with one version-matched runtime library archive. The thin build verifies it before enabling protection and reuses the verified archive on restart. Stable thin builds can download it from their GitHub release; development builds use a preinstalled archive. If the archive cannot be loaded, for example because GitHub is unreachable, the console says why and what to do in a few aligned lines, in the server's language and without a stack trace. Archives of older versions are deleted at start. The standalone JAR is still available. [Build and install the thin distribution](CONTRIBUTING.md#thin-distribution).

### Messages and commands

- New kick screens in English, German and Spanish: what happened and one next step, without staff commands. Each ends with a four-character code (for example `K7QM`); `/cg explain <code>` shows the decision for 24 hours, also after a restart (`recent-decisions.json`, readable only by the server's user).
- Staff with `connectionguard.notify.vpn` or `connectionguard.notify.geo` get one line per refusal: `⛨ Steve refused: VPN · Mullvad  [Allow]`. A click on the line shows why (`/cg explain`); **Allow** puts a 7-day allow rule into the chat box. Repeats of the same player within two minutes become one line with `×3`. Both permissions are now declared in `plugin.yml` (default: op).
- Chat notices and command replies start with Connection Guard's shield `⛨`; buttons are their label in grey brackets. Staff lines, Player Intelligence warnings, update notices and the dashboard hint fit the default chat width (320 pixels) in English, German and Spanish; a value that does not fit, such as a long VPN operator, is shortened with `…` and shown whole on hover. The console keeps its plain lines.
- The console gets one line per refusal with the code, at most 30 a minute; the rest is summed up in one line.
- `/cg explain <player|IP|code>` and `/cg doctor` start with the verdict. `/cg doctor` lists each problem with its next step, then the setup in five lines; `/cg doctor full` and `/cg explain <target> full` show every raw value for support. `/cg info` is now `/cg explain`.
- `/cg help` shows only the commands you may use, in groups. Unknown subcommands suggest the closest one ("Did you mean /cg doctor?"); tab completion covers arguments.
- `/cg providers` and `/cg stats` are tables: each source with its state and today's use; refusals of the last day by reason.
- Rules are removed by target (`/cg deny remove 192.0.2.1`); the reply to `add` names the undo command. The reason is optional (`/cg allow add 192.0.2.1 vpn 7d`); without one the rule says "no reason given". Dates are shown as dates, not milliseconds.
- Changed: `/cg clear` without a target no longer empties the whole cache; use `/cg clear all`.
- A source that stops answering is reported once, and once when it is back; a used-up daily API budget once a day. The library download line is gone.
- Discord webhooks use plain words ("Login refused", "Found it / clean / no answer").
- Hex colours in message files: `&#ff5500` or `&x&f&f&5&5&0&0`, the same on Paper, Folia, Spigot, Velocity and BungeeCord ([#122](https://github.com/gerolndnr/connection-guard/issues/122)). Clients and Spigot servers before 1.16 get the nearest named colour. Player Intelligence warnings now read the same codes as every other message. [Colours](docs/LANGUAGES.md#colours).
- Fixed: the console no longer shows `§` codes after `/cg reload`. The VPN kick screen no longer shows a staff command or an unreplaced `<your IP>`. `/cg update` answers in one line.

### Message files

- Texts you never changed follow the new defaults after an update; texts you wrote stay. An `en`, `de` or `es` file that still holds old defaults is rewritten once from the current template with your own texts in place; if it had own texts, the old file is kept as `translation/<lang>.yml.bak`. [Languages](docs/LANGUAGES.md).
- The help page and the `/cg info` template are no longer lists in the message file; their old values are ignored.

### VPN and proxy detection

- A join wave that reaches the plugin in one clump no longer admits players unchecked because the lookup queue is full. Paper releases its waiting pre-logins together after a stall, so a few hundred logins can ask within a millisecond. Work beyond `lookup.queue-capacity` now waits in order for a worker within its login's deadline (up to twice `lookup.max-inflight` jobs) and is dropped unsent if the login stops waiting. With the shipped limits and 400 logins arriving at once, 92 were admitted unchecked before; now none are.
- A service request whose login has already given up (`lookup.deadline-ms`) is no longer sent once a lookup worker frees up. Under a join wave such late requests held workers and quota that the next logins needed; a request already on the wire still runs to its own HTTP timeout.
- The five-minute warning about logins admitted without a conclusive VPN check names every source and its reason (`sources={blackbox.budget_exhausted=3, ipquery.timeout=3, zowi.budget_exhausted=3}`) next to the first reason. The counts in `/cg doctor` and cloud status keep their keys.
- Hedged VPN lookups now honor the configured provider order. A fast fallback can no longer admit a proxy while the preferred provider is still checking it. Requests still overlap during slowdowns; failover uses a new cache namespace so earlier verdicts are checked again.

### Player Intelligence

- New module next to VPN and Geo detection, for servers linked to Connection Guard Cloud: when Connection Guard admits a login whose account it verified, the player's report is requested from Intel Cloud right away, and staff with `connectionguard.notify.player-intel` are told about its flags, for example a ban in force on other networks or public ban lists. It only informs: no deny, kick, delay or command, and reports never feed rules. [Player Intelligence](docs/PLAYER_INTELLIGENCE.md).
- On by default (`behavior.player-intelligence`), but an unlinked server never sends a UUID, and the hosted cloud answers only after an owner or admin of the network accepted the terms that cover it. The lookup sends the UUID only: no IP, no name.
- Only verified accounts are looked up: online-mode logins and UUIDs from proxy forwarding Connection Guard verified. Offline-mode, Floodgate and unverified forwarded UUIDs are skipped.
- Sections that are still being fetched are asked again after the delay Intel Cloud names; only new flags are announced. `notify-severity: notice` also announces notices.
- New `/cg player <player|UUID>` (whole report) and `/cg player status` (`connectionguard.command.player`); `/cg providers` shows the module's counters.
- Replaces Account Intelligence of earlier development builds, which asked Mizan directly. Intel Cloud answers instead, from public ban lists it reads itself; `behavior.account.*`, `provider.account.*` and `provider.cache.expiration.account` are ignored and can be removed.
- Linked servers contribute to Intel Cloud, so a ban on one network shows up on the next as a count, never with the network's name: logins of verified players (UUID, name, Mojang-signed skin, and the address for alt-account counts only where no source marked it as VPN, relay or hosting; Intel Cloud hashes it at once) and the bans, mutes, warnings and kicks of LiteBans, AdvancedBan and BanManager, read directly, and of LibertyBans through its addon. The reason is sorted into a category on the server (cheating, evasion, chat and others, in several languages); the reason text and staff names are never sent. [Contributions](docs/PLAYER_INTELLIGENCE.md#contributions).
- Contributions start only after an owner or admin of the network accepted the terms that cover Player Intelligence, and only kinds Intel Cloud asks for are collected. Off with `cloud.contribute-player-intel: false` or for the whole network in the dashboard. A one-time console notice says what is sent. `/cg player status` and `/cg providers` show their state and the connected ban plugins.
- New API `ConnectionGuardApi.registerPunishmentFeed(source)` for other moderation plugins. [Punishment feeds](docs/ADMISSION_API.md#punishment-feeds).
- With Plan Player Analytics installed, linked servers can contribute playtime: the minutes Plan counted per UTC day for the verified players whose login was contributed (on a proxy summed over Plan's servers, on a game server its own). Nothing is collected until Intel Cloud takes `playtime`; reports then show the minutes of the last 30 days. Each day is sent up to three times as late sessions are stored, and Intel Cloud keeps the highest value, so nothing counts twice. Read-only through Plan's Query API; sessions, servers and AFK time are never sent. [Plan Player Analytics](docs/PLAYER_INTELLIGENCE.md#plan-player-analytics).

### Connection probe (Velocity)

- Velocity: with signals on, an observe-only connection probe measures each login (TCP segment size and options, ping gap, client brand, address typed, Bedrock device, locale against country, login timing, new accounts, accounts and shared skins per prefix) and sends only counts per value and verdict, so the data can show which traits are worth building into detection. It never blocks and adds no request; unlinked servers do not run it. `experimental.connection-probe.enabled: true` runs it anywhere, with `/cg probe` and an optional local journal. [Details](docs/CLOUD.md#connection-probe-counts-velocity).

## 0.6.2 — 2026-11-28

- Changed: Connection Guard Intel's privacy-relay and hosting networks now count as VPN by default. `provider.local.connectionguard-intel.relay` defaults to `VPN` in new installations and files without the key; an explicit `relay: ALLOW` is kept. The new `provider.local.connectionguard-intel.hosting` defaults to `BLOCK`, also on existing installations with Intel enabled; `REVIEW` restores review-only hosting, including Blackbox confirmation. An allowed relay or booster node inside a hosting range keeps its own setting. Existing installations see one console notice.
- Added: Connection Guard Intel's `P2P` label (exits of peer-to-peer VPNs: VPN Gate, Mysterium, Hola, Urban VPN) and `provider.local.connectionguard-intel.p2p`, default `VPN`: such an exit counts as VPN. `ALLOW` leaves the label informational. `/cg explain` names the label.

### Player names in the dashboard

- Linked servers can send the name reported at login with each decision, including offline-mode and pre-authentication decisions. The hosted dashboard stores and lets you search it only after an authorised owner or admin accepts the [updated data processing agreement](https://connectionguard.net/dpa) for the network. The dashboard marks names from unverified identities. Successfully received older decisions without a stored name are not backfilled.
- Names go only to the built-in cloud observer: addon decision observers and the public `DecisionObservation` stay without names. Unlinked servers send none. An older cloud API that rejects the field gets the same batch again without names, and no names until restart. [Cloud](docs/CLOUD.md).

### Player in rich webhooks

- New opt-in `include-player: true` on an EMBED webhook destination (`behavior.vpn.send-webhook` / `behavior.geo.send-webhook`) adds a Player field with the reported name and trusted UUID. Moderators who use manual DENY rules as bans can now see in Discord who was refused, not only that someone was. Default `false`; existing configurations send the same payload as before.
- Same rules as `include-ip`: one combined VPN+geo message includes the player only when both destinations opt in; the footer says whether it was included. Names are shown literally (no Discord formatting or mentions). This setting applies only to rich webhooks. [Webhooks](docs/WEBHOOKS.md#know-who-was-refused).

### Join waves

- New files check a join wave instead of admitting most of it unchecked. Lookups wait on the network, not the CPU, yet new files ran 8 workers with a queue of 64 and at most 128 checks at once. In a wave of 1,000 joins within 20 seconds that admitted about 85 % of players without a check, as UNKNOWN under the OPEN failure policy. New files use 32 workers, a queue of 256 and at most 512 checks at once; missing keys use the same values. Existing files keep theirs.
- A single slow answer no longer pauses a service for 30 seconds. Until now one HTTP timeout opened that source's circuit at once, so in a join wave one IPQuery answer over 1,500 ms left most later players unchecked. Timeouts now count toward `lookup.circuit.failures` (3 in a row by default) like other errors. Explicit rate limits (HTTP 429) and used-up quotas still pause the source at once. This applies to existing files too.
- New: `minute-budget: auto` follows 80 % of the per-minute limit a service announces in `X-RateLimit-Limit` (at most 1,000), and the built-in cap until it has announced one. New files use it for zowi, which announced 250 a minute on 22 Nov 2026, so the local cap becomes 200 instead of 60. A number still sets a fixed cap, so existing files are unchanged.

### Hanging services

- A login no longer waits out one HTTP timeout per hanging service. The VPN check asked its services strictly one after another, so with zowi, Blackbox and IPQuery all hanging a home player waited 3 × 1.5 s = 4.5 s before getting in under the OPEN failure policy (measured on 22 Nov 2026, the same in 0.6.1). A service that has not answered after `provider.vpn-failover.hedge-ms` (default 300 ms) is now joined by the next one; the first answer still decides. With every service hanging the wait drops to about 2.1 s, and a slow first service no longer delays a fast second one. New files get 300 ms; existing files keep asking one after another until `hedge-ms` is added (0 is the old order).

### Provider responses

- zowi is asked for its security-only answer (`feature=security`), the mode its operator introduced for detection. It carries the same VPN, proxy, Tor and hosting flags without geolocation and registry data, which Connection Guard never read. Parsing, order, budgets and deadlines are unchanged. In a check on 22 Nov 2026 (30 Tor exits, each asked in both modes), the median answer took 177 ms instead of 648 ms (90th percentile 211 ms instead of 1,201 ms; slowest 388 ms instead of 3,239 ms, above the 1,500 ms HTTP timeout), and the flags were identical for 30 of 30 addresses.
- Fixed: an IPQuery answer for an address without an announcing network (`AS0`) was treated as a provider failure. Its VPN, proxy and Tor verdict is now used. Reserved zero ASN metadata is treated as absent across providers; malformed and out-of-range ASN values remain errors.
- Fixed: a vpnapi.io answer without a `security` verdict crashed its parser. It now counts as an invalid response from that source.

### Rules file and reload

- Fixed: after `access-rules.json` was edited by hand or deleted, every `/cg reload` was rejected and every rule command failed until a restart. `/cg reload` now loads the changed file first (a deleted file means no rules, as on a restart); an invalid file is rejected and the active rules stay. A removed versioned policy file is still rejected rather than dropped silently. Rule commands that meet a changed file say to run `/cg reload`.
- A rejected reload now names its reason after the existing message, for example `failure-policy.vpn must be OPEN, CLOSED or OBSERVE.` or the message key that is invalid in the selected language file. Values stay redacted; exception types that can carry the raw input give no reason line.

### Error reports

- Error reports are for plugin faults only. These are no longer reported: provider and cloud timeouts, DNS, TLS and connection failures (they still count in provider health and `/cg cloud status`), rejected reloads and invalid rule input (the operator gets the answer), and a plugin folder that refuses writes. That last case now says so in `/cg cloud status` and warns once in the console, instead of claiming the network is unavailable.

### Private network addresses

- Logins from loopback, private (RFC 1918, fc00::/7), CGNAT/Tailscale (100.64.0.0/10), link-local and unspecified addresses skip VPN and country lookups. No lookup can judge them, and Blackbox lists every private address, so a backend behind a proxy without IP forwarding refused nearly every join. Deny access rules still apply; documentation ranges (192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24, 2001:db8::/32) stay public.
- The console warns on the first such login and then at most every six hours, with counts per address class and a hint to enable IP forwarding or install Connection Guard on the proxy. `/cg cloud status` shows the counts; cloud status sends the lifetime total as `local_address_logins`. No addresses are kept.

### Grey-zone hints

- Unchecked VPN admissions now also count which voting source left which hint (`<source>.hosting`, `<source>.no_evidence`, `<source>.failed`, at most 32 keys) and the address family (IPv4/IPv6). `/cg doctor` shows them, and cloud status sends them as `signals` and `families` inside `vpn_unchecked_allowed`. No addresses or identities are kept.
- An older cloud API that rejects the new fields gets one same-batch retry without them before the existing coverage and capability fallbacks.

### Network signals for Connection Guard Intel

- Cloud sync of linked servers carries network signals. `cloud.contribute-signals: auto` enables them for new links; existing links stay off on upgrade unless the operator explicitly sets `true` (unlinked servers send none): per IPv4 /24 or IPv6 /48 prefix, counts of logins, distinct accounts, VPN-positive checks, refusals, logins of banned accounts and operator allowances. Never a full address, account, name or rule; at most 512 prefixes per six-hour window. Intel aggregates them across servers to find shared exits such as residential proxies.
- `cloud.contribute-signals: false` turns them off. Existing installations get a one-time console notice; `/cg cloud status` shows the state. An older Cloud API that rejects the field gets one same-batch retry without it. [Details](docs/CLOUD.md#network-signals).

### Intel labels: boosters, mobile carriers, shared exits

- Connection Guard Intel's new label lists are read when the manifest carries them. Gaming booster nodes (Mudfish) are let in by default (`provider.local.connectionguard-intel.booster: ALLOW`); `booster: VPN` counts them as VPN. Explicit VPN, Tor and proxy hits still win.
- `/cg explain <IP>` names mobile carriers (carrier-grade NAT: an IP ban or IP-based alt check hits innocent players) and exits that many accounts share across servers. These labels never block. [Details](docs/LOCAL_DATA.md#062-intel-labels).


## 0.6.1 — 2026-10-13

Published at the maintainer's request. The full independent competitive benchmark of this combined artifact remains pending; no improved detection/FPR or latency claim is made. [Release notes and checksums](https://github.com/gerolndnr/connection-guard/releases/tag/0.6.1).
- Dashboard-gated provider order, sequential/parallel strategy,1..16external-attempt limit and IPQuery/IPQualityScore controls. Normal in-place reload validates the whole change, reports invalid order IDs safely, preserves local/last ordering, retains managed values on reload and separates reordered cache facts. API-key snapshots stay redacted; existing files are never rewritten.

- New-install 0.6.1 provider order: local Tor/Intel, zowi, confirmed Blackbox, IPQuery; ProxyCheck off by default and optional as a late fallback. Existing config choices/order/keys unchanged; ip-check.net/IP-API off, zowi's local 60/minute cap and 5,000-ms deadline retained. Explicit standalone ProxyCheck Geo remains available on its selected API version. Exact combined detection/latency/burst acceptance remains pending.


### API budget and lookup profiles

- Add explicit `lookup.api-policy: LOCAL_ONLY` to suppress API/custom/extension VPN and API Geo source calls while retaining selected local/Tor/cache evidence and UNKNOWN/failure-policy semantics. Keep configured consensus thresholds and isolate the local-only cache namespace from earlier API facts.
- Add optional shared `lookup.api-daily-budget` across VPN/Geo external-call reservations, alongside existing source quotas. Shared ProxyCheck uses one reservation; local/cache hits consume none. Reload, clear, limit/profile changes do not replenish the counter. Default CONFIGURED/0 preserves existing source choices, strategies, mode, timeouts and cache namespace.
- Show sanitized policy/reservation status in doctor/providers, warn on exhaustion and provide ready-made local-only, budgeted-api and observe overlays through read-only `/cg profile show`. No preset auto-activation or new Cloud field. [Profile choices and limits](docs/LOOKUP_PROFILES.md).

### Local policy observation replay

- Add an explicit `/cg policy capture` workflow for local provider-fact samples. Default facts mode redacts real IPs/UUIDs and preserves resolved trust/exemptions; explicit identities mode enables literal-rule replay with private local identifiers. Capture stays off until started, is bounded to one hour/32 cases/256 KiB and seven-day cleanup, writes atomically after stop, and is never synced/reported. Replay chooses current or captured timestamps, preserves failover/quorum/reasons, and rejects identity rules in redacted mode. Recording never performs disk I/O or waits for a competing recorder. [Capture, replay and privacy limits](docs/POLICY_REPLAY.md).

### Custom webhook message variables

- Expand existing TEXT templates (`messages.vpn-webhook` and `messages.geo-webhook`) with `%UUID%`, `%IS_VPN%`, `%LOCATION%`, `%COUNTRY%`, `%CITY%`, `%ISP%` and UTC `%TIME%`, alongside `%NAME%` and `%IP%`. Operators choose exactly which fields to send and their order; preserve customized files, existing triggers, EMBED output and privacy controls.
- Render once literally from captured identity/check/location facts after the admission decision. Unknown or unchecked data stays UNKNOWN; no extra geo/API lookup, offline UUID fabrication or new Cloud/addon data field. Keep safe reload retirement, bounded delivery and mention suppression. [Template setup](docs/WEBHOOKS.md#custom-messages-and-variables).

### Everyday joins

- Put a bounded 10,000-entry Memory tier in front of SQLite and coherent Redis. Fresh cache hits and local-list results complete on the caller thread; persistence reads happen only on Memory misses. Keep fact age, source expiry, namespace isolation and invalidation fences.
- Use SQLite WAL/NORMAL, reusable statements, separate reads and coalesced background transactions every second or 100 pending facts. Write pressure drops best-effort copies without reporting CACHE_ERROR; clean shutdown flushes accepted writes. A crash can lose the last uncommitted cache batch.
- Track Redis invalidations using an optional Redis 6+ client-tracking connection. Unsupported server/ACL configurations retain remote reads while Redis is online; offline bounded Memory fallback and reconnect behavior remain. Explicit connected clears wait for the remote deletion.
- Build decision reports/webhook payloads on the bounded observer workers after releasing the login policy lease. Preserve the final decision, duration and inline unchecked-admission counters; reports remain best effort under pressure.
- Bundle and isolate the existing BoostedYAML 1.3.6 runtime; construct Libby only on demand for optional database drivers.
- Initialize optional SQLite/Redis libraries and persistence off the Velocity enable thread. Early logins use Memory and continue the normal source chain; /cg doctor shows persistence as starting or unavailable. Preserve early fact timestamps when handing them to persistence. Memory/Disabled cache modes are unchanged.
- These changes ship in 0.6.1 at the maintainer's request. Full independent, same-run comparative performance/detection/failure acceptance of the combined artifact remains pending. [Performance scope](docs/PERFORMANCE.md).

### Competitor migrations

- Automatically detect FoxGate, ProxyShield, VPNGuard, KauriVPN and AdvancedAntiVPN configuration folders. Preview compatible mode/country/provider-key settings and explicit IP/CIDR/range/UUID/ASN admin rules; reviewed console application stages a validated migration for the next restart.
- Read known SQLite and Kauri H2 admin-list schemas locally, without importing provider caches, name-prefix bypasses, foreign commands or remote database credentials. Unknown formats/conditional modules require an explicit complete local export; Java 11+ is required for the on-demand H2 reader.
- Keep CG failover/local detection, validated runtime limits and individually configured CG fields. Disclose changed scoring/hosting/identity/country-source semantics and final enabled IP recipients before apply; no equivalent/improved benchmark result is claimed.
- Preserve source files and private backups; detect stale plans/active competitor JARs and recover interrupted commits without overwriting external edits. Existing Cloud overlays/versioned policies require explicit release. [Migration guide](docs/MIGRATIONS.md).


Website and downloads: [Connection Guard](https://connectionguard.net) · [Download and docs](https://connectionguard.net/download).

### False-positive handling and signed Intel proxy data

- Require fresh local Connection Guard Intel HOSTING membership to confirm a Blackbox `Y` by default. Otherwise return UNKNOWN and continue normal failover. `provider.vpn.blackbox.require-confirmation: false` restores the broader 0.6.0 behavior. Explain and decision source observations identify an unconfirmed listing; no extra confirmation HTTP request is made.
- Disable VPN IP-API only in the new-install template. Existing choices remain untouched; HTTP-only IP-API remains an explicit non-commercial opt-in, last in failover.
- Load optional signed `additional_lists.PROXY` data without changing the four required manifest lists. Fresh proxy membership is positive and takes priority over RELAY ALLOW. Invalid or unavailable optional data is skipped with visible status while valid base lists still activate. All accepted files share the atomic generation and rollback protection; no player IP is sent to Intel.
- Show proxy availability, entry counts and signed publication time in local/provider diagnostics; preserve existing Cloud PROXY type/data-time fields. Invalidate older cached Blackbox decisions and partition cache identity when optional proxy availability changes.
- Add signed loopback/response regressions and a contract test that executes the byte-for-byte frozen 0.6.0 manifest validator. Final independent candidate detection/failure/performance acceptance remains pending; these tests do not establish a comparative accuracy claim.

## 0.6.0 — 2026-10-06

Published at the maintainer's request; the full exact-artifact competitive benchmark remains pending. [Release notes and checksums](https://github.com/gerolndnr/connection-guard/releases/tag/0.6.0).

- New installations use ENFORCE and can immediately block VPN/proxy/Tor evidence and Blackbox aggregate listings; Geo stays Disabled. ip-check.net is opt-in and defaults off. Existing modes and provider choices are retained.
- Anonymous error reports are on with Cloud; disable `cloud.error-reports`. [Published disclosure](https://connectionguard.net/privacy#error-reports).
- Bound external HTTP attempts to 1500ms by default and open a source circuit on its first timeout; preserve explicit timeout choices, source failover and existing pool/pause/login limits. Local quota skips allocate no transport work.
- Load saved signed Intel bundles asynchronously at platform startup and keep Intel UNKNOWN until ready. Immutable local membership bypasses HTTP workers and shares one parsed address across four indexes.

- Add built-in **Connection Guard Intel** before VPN APIs on new installations;
  existing configurations require explicit opt-in. Daily background fetches from
  https://intel.connectionguard.net/ send no player IP. Verify an ECDSA P-256
  signed manifest, SHA-256, sizes/counts and activate all four local indexes
  together; failed updates retain the last good generation. Fresh VPN/TOR hits
  stop VPN failover, missing/unlisted/stale data is UNKNOWN after72h, HOSTING is
  review only, and RELAY defaults to ALLOW with a VPN option. Explicit VPN/TOR
  takes priority over overlapping relay ranges. Explain and Cloud retain type
  and signed publication time. Managed Intel enabled/relay switches and the
  agreed optional source fields `types`/`data_as_of` require the Cloud-first
  schema deployment. Full exact-candidate benchmark acceptance remains pending.

- General sequential VPN failover defaults on for every selected keyed, anonymous, custom HTTP or extension source. Configure provider.vpn-failover.enabled/order; disabling restores parallel voting and the stored required-positive-flags. Existing modes, provider selections and keys are retained. A mode/order change invalidates old fact namespaces while preserving selected source quota usage.
- New installs use ENFORCE with local Tor → signed Connection Guard Intel → anonymous ProxyCheck v2 (`vpn=1`) → Blackbox → zowi → IPQuery → IP-API. ip-check.net is off by default; opt-in places it between Blackbox and zowi. Existing provider selections, order and enforcement modes remain unchanged; a durable once-only upgrade recommendation requires explicit opt-in to the new recipients.
- Add native keyless HTTPS adapters `blackbox`, `ipcheck`, `zowi`, each capped locally at 60 requests/minute by default. Malformed/unknown answers never count as clean; the original 5,000 ms login deadline and attempt limit apply. Blackbox Y also covers hosting/cloud lists and the explanation names this broader reason; zowi hosting-only remains UNKNOWN review evidence.
- The new fallback services receive player IPs. Blackbox is operated by Cameron Munroe / ipinfo.app, has published privacy information but no written terms; ip-check.net publishes no operator, terms or privacy policy; zowi is operated by the developer of competing FoxGate. Include recipients in server privacy information before opting in. [Recipients, controls and sources](docs/PROVIDERS.md#new-keyless-recipients-in-060).
- Expose only explicit new-provider enabled switches to managed Cloud settings and stable health/event IDs `vpn-blackbox`, `vpn-ipcheck`, `vpn-zowi`. Event enums remain unchanged; the Intel addendum agrees optional types/data_as_of source fields; the dashboard must label a positive Blackbox source as the broader list. Dashboard allowlist/display deployment is coordinated separately before merge.
- An embedded Tor bulk snapshot is checked locally before caches/APIs. Periodic list refresh never sends a player's IP. Stale lists remain visible in doctor and retain Tor protection, with documented false-positive/staleness limits.
- Use ProxyCheck v2 with `vpn=1`, officially supported until 2035, for VPN verdicts including retained v3 configurations. Share the same answer and quota reservation with ProxyCheck geo; retain hosting-only review without a VPN-operator name list. Normalize IPv6 requests and equivalent response keys.
- Add sanitized recorded responses for all 18 VPN misses in the 140-subject candidate sample and 52 unflagged residential/mobile controls; these regression fixtures do not establish full competitive detection acceptance.
- Surface local/remote quota exhaustion and circuit outages. Count CG-allowed UNKNOWN VPN logins independently of observers, show totals/reasons in doctor and Cloud status, and warn every five minutes. Preserve configured circuit pauses and Retry-After.
- Retain established HTTP timeout, worker, queue, inflight and circuit defaults pending comparative load/failure evidence; new-install Geo stays Disabled.
- Redis outages at startup use a bounded Memory cache and background reconnect. Reload/invalidation cannot wait on the reconnect probe.
- VPN kick messages tell players to ask staff for a scoped `/cg allow` exception.
- Add `/cg cloud sync` for linked operators to fetch/apply dashboard settings immediately on the background worker, with a shared ten-second cooldown, version/result replies and regular scheduling preserved. Advertise `sync_command`; Cloud 429 preserves the pending batch without increasing transport-error backoff.

- Make the optional Cloud Dashboard prominent with a framed native-colored console notice and a clickable staff/operator join hint, once per installation across clean restarts. Forwarded backends defer in-game hints to the proxy; linked/disabled Cloud stays quiet.

- Implement separately authorized local policy activation/rollback with reviewed candidate/base hashes, a bounded private history, one atomic decision-settings/rules document and pending-login guards. Native activation/restart/rollback qualification passes on four pinned loopback platforms; no stable release has been published. Existing dashboard rule writers use the same journal, while conflicting decision-field ownership is rejected.
- Send bounded anonymous metadata for Connection Guard's own exceptions with regular Cloud sync, without exception messages, player data or foreign frames. `cloud.error-reports: false` or any Cloud off switch disables capture and reporting; older Clouds receive the same pending sync without the optional field. [Data and controls](docs/PRIVACY.md).
- Add bounded local synthetic policy replay using the same VPN/geo evaluator as live platform checks. Candidate comparisons perform no lookups, actions or activation; literal DENY rules added during a pending lookup take precedence over earlier permission exemptions.
- Add an explicitly enabled, in-memory live policy shadow comparison. It reuses final policy facts, retains counters rather than observed identities, and stops on reload, rule changes, expiry or its sample limit. It cannot activate candidates or roll back a policy.

The full comparative benchmark acceptance remains open. Hosting-only facts from ProxyCheck/zowi do not block, but the separately approved Blackbox aggregate list includes hosting/cloud. No stable release or accuracy claim is made by this candidate.

## 0.5.1 — 2026-10-05

- Initialize Velocity bStats with the verified project ID 22913, bundle its injected factory and stop its Metrics instance on shutdown. Statistics errors keep connection checks active; global bStats opt-out remains available.
- Pin the unchanged MIT LimboAPI 1.1.26 compilation archive and verify its SHA-256, so clean addon builds do not depend on the unavailable upstream Maven path. It remains compile-only and is excluded from all runtime JARs.
- Link the plugin descriptors and documentation to the canonical Connection Guard website.
- Replace the README cartoon logo and remove obsolete listing graphics with unverified protection/performance claims.
- Add a reproducible developer benchmark suite with artifact-bound policy, provider-failure and recovery checks in CI, native comparison receipts and a preregistered latency-study preflight. These tools do not change detection behavior or establish better detection accuracy or measured performance.

Upgrade from 0.5.0: stop the server/proxy, replace the main JAR with `connection-guard-0.5.1-all.jar` and restart; keep only one main JAR. Configuration and the Cloud protocol/defaults are unchanged. Cloud remains optional and on by default; [privacy and controls](https://connectionguard.net/privacy#plugin). [Release checks and limits](docs/RELEASE_0_5_1.md).

Download and docs: https://connectionguard.net/download

## 0.5.0 — 2026-10-04

### Rules, providers and reliability

- New scoped allow/deny/exempt rules for IPv4/IPv6, CIDR and trusted UUIDs, with persistent time limits. Explicit DENY retains priority over ALLOW; an expired rule never grants access.
- Source-specific country, ASN, ISP/operator, classification, risk and confidence selectors; explain output keeps missing and conflicting evidence separate.
- Attributed local address lists and optional Geo/ASN MMDB sources with bounded imports and freshness checks.
- Optional native IPQualityScore (off by default), ProxyCheck v2/v3 selection and exact decimal risk in local decisions, caches and API observations.
- Whole-login deadlines, bounded transport/cache queues, shared lookups, circuit pauses and local provider request budgets. UNKNOWN is explicit and follows the scoped OPEN/OBSERVE/CLOSED policy.
- Optional login admission/cooldown limits; SQLite/Redis namespaced rich-fact storage and Redis TLS selection.
- Validated whole-draft reloads preserve active settings on rejection, account for native permissions/current connection identity and run Bukkit/Folia work on the correct platform scheduler.
- Versioned provider, observer and read-only admission APIs. Separate optional LibertyBans and native challenge adapters retain their explicit selection, licensing and documented test limits.
- German and Spanish messages alongside English; custom files remain intact. Rich decision webhooks use actual completed facts, bounded delivery, mention suppression and private defaults.
- Bundle and relocate Gson and the bStats runtime; keep the 0.4.11 hotfix in actual source history. All platform versions derive from the same build value.

### Optional Cloud dashboard

- Free dashboard at https://app.connectionguard.net for decisions, provider health, quotas, network rules and supported configuration.
- **Cloud is on by default.** Until linked, it sends anonymous installation/platform information, health and aggregate counters; no player IPs or UUIDs. After linking and accepting processing terms, it sends individual decisions with IPs and trusted UUIDs. [Full privacy disclosure](https://connectionguard.net/privacy#plugin) and [plugin controls](docs/CLOUD.md).
- Turn it off with `cloud.enabled: false`, `/cg cloud disable` (persistent) or `CONNECTIONGUARD_CLOUD=false`. Logins never wait on Cloud; bounded background sync handles outages.
- Remote settings are validated atomically and layered over local config without rewriting `config.yml`. Rejected drafts keep the old configuration. Remote console-command execution is unavailable.
- Time-limited dashboard rules report `rule_expiry`, preserve absolute deadlines locally and stop matching offline. Already-expired commands are acknowledged without creating a rule.
- Advanced IPQualityScore/rich-webhook settings remain local; protocol v1 uses the legacy integer risk display. Exact local policy risk remains unchanged.

### Upgrade and rollback

Back up the plugin directory and stop the server/proxy. Replace the old JAR with `connection-guard-0.5.0-all.jar`; keep only one main JAR. Restart and inspect `/cg doctor` and `/cg cloud status`.

**New installs start in OBSERVE with an empty country blocklist.** Existing files without `operation.mode` retain ENFORCE. Existing translations, provider keys and actions are preserved. Compare new options with the bundled template; do not replace your config blindly. Native IPQualityScore, local data and optional integrations are disabled until selected.

New rich-fact cache namespaces intentionally do not reuse older Boolean-only entries; expect provider lookups while the new cache warms. Provider budgets are process-local estimates, not account-wide remaining quota. Review provider terms before use.

To roll back, stop the server/proxy, restore the backed-up 0.4.11 plugin directory and its JAR, and restart. 0.4.11 does not understand Cloud, managed access rules or the new native integrations; restore its configuration and remove optional 0.5 addons. Disable Cloud before downgrade if desired.

### Qualification

Reproducible builds, structured regression reports, package/version-history gates and selected native runtime tests qualify the exact release artifact. [Final release scope](docs/RELEASE_0_5_0.md) records the tests and limits. Synthetic login fixtures do not prove authenticated Java/Bedrock account support, every Minecraft version, provider accuracy or production pilot outcomes.

Verified identity-bound challenge grants, complete replay/shadow/rollback and persistent account-wide API budgets are future work; this release does not claim those full differentiation contracts.

## 0.4.11 — 2026-10-03

Urgent maintenance hotfix based on published 0.4.10.

- Bundle and relocate bStats Base 3.0.2. Its missing `MetricsBase` class could prevent Connection Guard from enabling on Bukkit/Paper and BungeeCord.
- Verify the bStats runtime classes in the combined JAR. Existing configuration and detection behavior are retained.

Stop the server/proxy, replace the Connection Guard JAR with `connection-guard-0.4.11-all.jar`, and restart. Do not keep both JARs installed.

Validation: regression tests and combined artifact verification; a controlled Paper 1.21.11 build 132 startup/enable/shutdown test qualifies the packaging fix. This hotfix adds no new platform compatibility claim.

## 0.4.10 — 2026-10-02

Maintenance release for Spigot, BungeeCord and Velocity.

### Fixes

- Wait for cache initialization before registering connection checks and commands. A failed or stalled cache setup stops plugin initialization with a bounded timeout.
- Retry VPN detection after incomplete provider responses instead of caching an unreliable negative verdict. Healthy provider votes still count towards the configured threshold.
- Bundle and isolate OkHttp, Okio and Kotlin dependencies so HTTP detection does not depend on libraries supplied by another plugin.
- Reuse a bounded HTTP client, close responses, reject unsuccessful HTTP responses and malformed/missing detection fields, and keep provider URLs, API keys and response messages out of failure logs.
- Use HTTPS for ProxyCheck and IPHub requests. The free IP-API endpoint remains HTTP.
- Cache successful geo lookups and treat failed geo lookups as unavailable so later queries can retry. IP-API error responses no longer require location fields.
- Read both custom-provider nested fields using the documented `#` separator, preserve colons in header values and substitute `%IP%` in headers.
- Substitute message placeholders literally, including ISP names containing dollar signs or backslashes.
- Restore reproducible builds, verify all three plugin descriptors and runtime HTTP dependencies, and run regression tests in CI.
- Preserve Velocity's pre-login authentication mode when Connection Guard allows a connection.

### Upgrade

Stop the server/proxy, replace the existing Connection Guard JAR with `connection-guard-0.4.10-all.jar`, and restart. Existing configuration and translations are retained. Provider and cache changes require a restart; `/cg reload` reloads configuration and messages.

Older versions may have cached negative VPN verdicts during a provider outage. After upgrading, use `/cg clear <IP>` for affected addresses or `/cg clear` to clear the whole cache (permission: `connectionguard.command.clear`). Clearing the cache also clears geo entries and increases provider requests until it fills again.

The existing availability policy is unchanged: missing VPN votes do not count as positive votes; if the threshold is not met, the connection proceeds. A missing geo response supplies no geo verdict. This is not a fail-closed mode.

### Validation and compatibility

- 48 Java 8 regression tests, including local HTTP fixtures, thresholds, provider recovery, geo caching and cache startup.
- Combined JAR packaging and Java bytecode checks: Java 8 for core/Spigot/BungeeCord, Java 17 for Velocity; server software can require a newer Java version.
- Real Velocity 3.4.0 build 566 on Java 21: startup, controlled HTTP VPN detection, pre-login rejection, SQLite cache reuse, provider HTTP-503 recovery, negative verdict passing the plugin, command output, reload and shutdown.
- Repeated builds compared by SHA-256. GitHub CI checks the archive independently.

Spigot and BungeeCord retain their existing APIs. This release does not claim a new Minecraft version range. Full backend joins, all server versions, LuckPerms/Floodgate integration and Redis runtime operation are not covered by this release's proxy fixture. Provider fixtures establish behavior for controlled responses, not real-world detection accuracy.

## 0.4.9

See the [previous release](https://github.com/gerolndnr/connection-guard/releases/tag/0.4.9) and its comparison with 0.4.8.
