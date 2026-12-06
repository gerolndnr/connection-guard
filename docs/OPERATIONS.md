# Bounded lookups and diagnosis

Optional login workload limits: [lookup admission and cooldowns](OVERLOAD.md).
Shared raw facts and per-server rules: [Redis network cache](NETWORK_CACHE.md).
Explicit addon selection: [versioned provider contract](PROVIDER_API_V1.md).

This page describes the 0.6.0 candidate; stable 0.5.1 is still the published release. [Release qualification and pending gate](RELEASE_0_6_0.md).

**New 0.6.0 installations use ENFORCE and may deny flagged connections immediately.** Explicit VPN/proxy/Tor evidence and Blackbox aggregate listings can trigger actions; Blackbox includes hosting/cloud lists. Hosting-only ProxyCheck/zowi facts stay review. Geo lookups start Disabled; ip-check.net starts disabled. To inspect without actions, explicitly select OBSERVE and reload. Existing files retain their mode and provider choices; no upgrade silently rewrites them.

`failure-policy.vpn` and `.geo` accept `OPEN`, `OBSERVE`, `CLOSED`. Missing or incomplete answers are **UNKNOWN**, not negative. `OPEN`/`OBSERVE` allow them; `CLOSED` temporarily denies a login with a verification-unavailable message, without executing bans, normal positive-result commands or legacy TEXT webhooks. Explicit [rich decision webhooks](WEBHOOKS.md) can report that actual denial when DENY is selected. Global OBSERVE overrides denials. A healthy vote does not lower `required-positive-flags` after an outage. Positive threshold decisions remain cacheable; incomplete negative answers do not.

The following table describes the released 0.6.0 defaults; stable 0.5.1 used 2500ms for HTTP. In 0.6.0,
`lookup.http-timeout-ms` defaults to **1500 ms** (whole HTTP call, connect and read).
An explicitly configured value is retained. Since 0.6.2 a transport timeout counts
toward `lookup.circuit.failures` (3 in a row by default) like other errors; before,
a single timeout opened the circuit at once. The 30s pause and one half-open probe remain. Used-up quotas and open circuits are
rejected locally before any transport job is allocated. Available fallback sources
continue to be tried; multiple previously untested hanging sources can therefore
take more than two seconds together, within the unchanged 5000ms login ceiling.
These bounds are not a promise that every outage login completes within 300ms.

| Setting | Default | Meaning |
| --- | --- | --- |
| `lookup.deadline-ms` | 5000 | Whole-login wait budget, including identity inspection, permissions, admission, cache and provider queue |
| `lookup.http-timeout-ms` | 1500 | HTTP call deadline; cannot exceed total lifetime |
| `lookup.workers` | 32 | Maximum transport workers; HTTP calls wait on the network, so a join wave needs many |
| `lookup.queue-capacity` | 256 | Transport jobs queued for a worker. Work of a login in flight beyond it waits in order, up to twice `lookup.max-inflight` jobs, and is dropped unsent when its login stops waiting; only work beyond that is refused (`OVERLOADED`) |
| `lookup.max-inflight` | 512 | Maximum distinct active VPN/geo lookup keys and pending login checks |
| `lookup.circuit.failures` | 3 | Failures before temporarily pausing a source |
| `provider.vpn-failover.hedge-ms` | 300 in new files, 0 when missing | After this delay, the next service can start while the earlier one is pending. Its answer only decides if earlier services give no usable verdict. 0 asks strictly one after another |
| `lookup.circuit.pause-ms` | 30000 | Circuit pause; 429 honors a longer numeric Retry-After/X-Ttl |

Files written before 0.6.2 keep the workers, queue and max-inflight values they contain (then 8, 64 and 128).

The same canonical IP shares each ongoing VPN lookup and each ongoing geo lookup; cancelling one caller does not cancel everyone else. IPv4-mapped IPv6 addresses map to IPv4. No hostname resolution is offered in the new operations commands. Limits bound this plugin's work; they are not network-level DDoS protection.

Each enabled `provider.vpn.<name>` can set `daily-budget` and `minute-budget`; `provider.geo` supports them too. Zero means no locally imposed limit. `minute-budget: auto` follows 80 % of the per-minute limit the service announces in `X-RateLimit-Limit` (at most 1,000), and the built-in cap until it has announced one; new files use it for zowi. Default ProxyCheck limit is 100/day without a key, 1000/day with one; free IP-API is capped at 45/minute; IP2Location geo without a key is capped at 1000/day. VPN and geo calls to the same native service share one quota counter and the stricter nonzero configured limit. When both select ProxyCheck they also share one v2 `vpn=1&asn=1` response and one reservation per physical request. Daily counters reset at UTC midnight and when the plugin process restarts, so they are local estimates; other servers and tools also consume account quotas. Account-wide remaining quota is **not** reported. Quota exhaustion yields UNKNOWN. Numeric provider 429 backoff is bounded to one hour. Errors, queues and missing fields retain a reason code; 30-second log cooldowns avoid a repeated provider warning for each player.

Commands and permissions:

- Development 0.6.1: `/cg profile list|show <local-only|budgeted-api|observe> [daily-limit]` — read-only overlays, `connectionguard.command.profile`; [profile choices](LOOKUP_PROFILES.md). Optional shared `lookup.api-daily-budget` and explicit `lookup.api-policy` preserve existing mode/source choices by default. Doctor/providers report the conservative UTC reservation cap and its use.

- `/cg doctor` — the verdict first ("Everything is set up" or the numbered problems, each with its next step), then mode, detection, country rule, cache, rules and dashboard in one line each; no external request. `/cg doctor full` lists every raw value (counters, limits, circuit state, forwarding warnings) for support; `connectionguard.command.doctor`.
- `/cg policy test [cases-name] [candidate-name]` — [offline synthetic or saved local replay](POLICY_REPLAY.md), no provider calls or player actions; `connectionguard.command.policy`.
- `/cg policy capture start [5m|15m|1h] [facts|identities]|status|stop|discard|clear` — explicitly enabled, bounded local observation capture; write operations require `connectionguard.command.policy.capture`.
- `/cg providers` — one row per source: working, paused or unused, the reason, today's use and the data age of local lists; `connectionguard.command.providers`.
- `/cg local status|prepare|reload|import|update` — optional attributed local data, freshness and atomic activation;
  `connectionguard.command.local`. See [local data setup and limits](LOCAL_DATA.md).
- `/cg stats` — refusals of the last 24 hours by reason, would-refuse and let-in counts, distinct players, then logins checked and API use since start; `connectionguard.command.stats`. Lookup worker counters are in `/cg doctor full`.
- `/cg explain <player|IP|code>` — the verdict first, then what each source found, the country and the deciding rule. A code from a kick screen also shows the decision then (codes are kept 24 hours in `recent-decisions.json`). `/cg explain <target> full` lists the raw votes and rule traces. May consume API quota; `connectionguard.command.explain` (`/cg info` is the older name).
- `/cg player <player|UUID>|status` — [Player Intelligence](PLAYER_INTELLIGENCE.md) report or counters, from Intel Cloud for linked servers; informs only; `connectionguard.command.player`.

`doctor` does not prove network access without a real lookup. Check the observed client IP against a controlled test client; an apparently public IP alone cannot prove forwarding configuration.

## Identity and permission exemptions

Exemption lists accept literal addresses and UUIDs. Claimed pre-authentication player names never bypass checks. Ordinary UUID/permission exemptions distinguish per-connection platform authentication, explicitly enabled current native Floodgate records, legacy Bukkit global online mode and the operator's `identity.trust-forwarded-uuid` declaration. A global flag or declaration is not verified authority for future conditional temporary grants. Enable declared trust only after locking down backend access and verifying forwarding; it is not a generic permission workaround. Missing UUID and missing/failing LuckPerms supply no permission grant. Read the [identity contract](NATIVE_IDENTITY.md) and [named permission evidence](PERMISSION_VALIDATION.md) for current socket binding, proof rechecks and incomplete platform/account coverage.

Velocity performs provider/identity decisions once in LoginEvent, so pre-login client-supplied identity cannot grant a bypass and expiring rules or a reload between phases cannot skip checks. Literal network denials also reject early in PreLoginEvent. Bungee uses LoginEvent; Spigot uses AsyncPlayerPreLoginEvent. LuckPerms checks use existing users, loading only when necessary; a 750 ms helper deadline bounds loading, clipped by the remaining whole-login budget. The subject context is used where available, otherwise the user's/static query options; a world context unavailable before backend join is not invented. Effective exemptions are resolved **before** provider requests. New forwarded-identity/Geyser/Floodgate compatibility must be tested for the actual installation; no blanket guarantee is made.

## Configuration and cache upgrades

Reload builds and validates a complete provider/settings draft before publishing it. Invalid limits, threshold, enabled key-requiring providers, custom URLs/fields, webhook settings and cache selection reject the draft. Cache connection changes require a restart. Changing runtime limits requires no active lookup at the moment of activation; if busy, retry after traffic subsides. Provider budgets do not reset on a normal reload.

SQLite and Redis use the v2 storage layout with an isolated SHA-256 configuration namespace including provider settings, vote threshold and rich-evidence schema version. Different configurations cannot read or clear one another's entries. Old tables/hashes stay untouched and are not imported because they lack decision provenance. The rich schema changes its namespace, preventing reuse of Boolean-only observations. SQLite serializes access to its connection, closes statements/result sets, replaces one row per key and cleans expired entries. Redis honors its ACL username, uses a serial connection with connect/read deadlines and per-key server TTL. Clear operations target the current namespace, never `FLUSHDB`/`FLUSHALL`. Rich traces and original cache time survive round trips without Java Optional reflection. Cache I/O has its own bounded queue; a cache outage cannot turn a positive verdict negative or exceed the total lookup deadline.

Use TLS for remote Redis. The four-argument legacy constructor retains its prior non-TLS behavior; the five-argument API constructor allows TLS. Set `provider.cache.redis.tls: true` for TLS using the JVM trust store; changing the connection requires a restart. Network integration evidence is recorded separately. Keep cache data and credentials private; TTLs are a retention limit, not permanent player histories.

Webhook transport has a separate finite queue, 2.5-second call deadline, no redirects, closed responses and sanitized failures. API JSON bodies are bounded to 256 KiB. Diagnostics never include request URLs, API keys, cache connection errors or webhook tokens. An explicitly requested explain command is access-controlled.

Primary API contracts used: [Velocity events](https://docs.papermc.io/velocity/dev/event-api/), [PreLoginEvent](https://jd.papermc.io/velocity/3.4.0/com/velocitypowered/api/event/connection/PreLoginEvent.html), [LoginEvent](https://jd.papermc.io/velocity/3.4.0/com/velocitypowered/api/event/connection/LoginEvent.html), [LuckPerms API](https://luckperms.net/wiki/Developer-API), [Jedis](https://github.com/redis/jedis). Tests pin the repository's LuckPerms 5.4 and Jedis 5.0 APIs rather than assuming newer client documentation is source-compatible.
