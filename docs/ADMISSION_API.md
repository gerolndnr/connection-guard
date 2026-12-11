[← All docs](README.md)

# Admission hooks and punishment feeds

For addon developers: read-only checks before admission, and feeding punishments from a moderation plugin into [Player Intelligence](PLAYER_INTELLIGENCE.md). Admission hooks are available since 0.5.0, punishment feeds since 0.7.0.

Compile against `com.github.gerolndnr.connectionguard.api.v1`, provided by the running guard, with compile-only dependencies. Never shade a duplicate core/native API. Only operator-trusted addons may register: this is an in-process extension API, not a sandbox or source of account identity proof.

`ConnectionGuardApi.registerAdmissionHook(id, hook)` returns an exact closeable registration. IDs are unique `[a-z][a-z0-9-]{0,31}`, eight registered maximum, four explicitly selected maximum. Registration alone is inactive; configure `integrations.admission.enabled/ids/failure-policy` and reload after startup. Selection captures actual handles; missing/closed/replaced registrations stay UNKNOWN until deliberate reload. An old handle cannot remove a replacement.

`AdmissionRequest` contains a normalized literal IP, platform, remaining monotonic caller budget and optional current verified UUID/provenance. Declared FORWARDED/global online flags/offline names alone supply no verified UUID. Platform adapters capture and recheck current native identity through their existing validated connection contract. Addons must not promote a name/claimed UUID or introduce blocking main-thread work.

Return a non-null `CompletableFuture<AdmissionResponse>`: `clear()`, `activeBan(expiryEpochMillis)` (zero for a native permanent ban), or `unknown(reason)`. Completion must represent completion of native work. Late completion cannot amend a finished login. Core never cancels native work on caller expiry and limits outstanding callback futures to 32 across unregister/replacement/shutdown; no new worker pool. A reload refuses while native futures remain outstanding. This is a bound on trusted callback futures, not proof that arbitrary third-party internals stopped physical database work.

Native checks occur before permission factories, normal provider/cache lookups and overload admission. Manual DENY retains first precedence; known ALLOW/exemptions cannot skip selected checks. CLEAR only continues ordinary policy. ENFORCE DENY or CLOSED+UNKNOWN stops early; if that early stopping fact becomes unavailable/expired before final projection, the login stays temporarily refused because ordinary checks have not run. It never turns into an unchecked OPEN admission. OPEN+UNKNOWN normally continues ordinary policy. OBSERVE continues normal evidence while suppressing the guard's own refusal; other plugins independently enforce their decisions.

`DecisionObservation.getAdmissionChecks()` is an immutable bounded separate list with source ID, typed response/reason/expiry and duration. Native facts are not VPN votes, detector-cache entries, automatic punishments or grants. `EXTERNAL_POLICY`/`EXTERNAL_UNAVAILABLE` reasons and flag explicitly separate these decisions; unavailable admission facts remain UNKNOWN_ALLOWED if ordinary OPEN checks complete without a flag. No extra lookup is caused by observation.

The optional [LibertyBans addon](../adapters/libertybans/README.md) is separately licensed and packaged. Challenge routing/completion, conditional rule-specific verified temporary grants, pure full policy replay/shadow and final feature release remain distinct unfinished requirements. Selected installed and absent native SDK runs are recorded separately for [Paper/Folia](../ci/fixtures/native-libertybans/README.md) and [Velocity/Bungee](../ci/fixtures/native-libertybans-proxies/README.md). The synthetic core tests alone are not installed SDK or authenticated-account qualification; even the selected native fixtures do not establish genuine account authentication.

## Punishment feeds

`ConnectionGuardApi.registerPunishmentFeed(source)` lets a moderation plugin or addon contribute its punishments to [Player Intelligence](PLAYER_INTELLIGENCE.md#contributions). It is separate from admission hooks: a feed never affects a login, and Connection Guard never denies, kicks or punishes because of it. `source` is a short lowercase id (`[a-z][a-z0-9-]{0,31}`); `litebans`, `advancedban`, `libertybans` and `banmanager` are known to Intel Cloud, any other id is contributed as `other`. LiteBans, AdvancedBan and BanManager are read by Connection Guard itself; the [LibertyBans addon](../adapters/libertybans/README.md) uses this API.

```java
PunishmentFeed feed = ConnectionGuardApi.registerPunishmentFeed("mybans");
feed.issued(PunishmentRecord.builder("bans:" + id, playerUuid, PunishmentRecord.Type.BAN)
        .reason(reason)                // classified on this server, never sent
        .issuedAt(issuedAtMillis)
        .expiresAt(endMillis)          // 0 for permanent
        .ipBan(false)
        .build());
feed.revoked("bans:" + id, System.currentTimeMillis()); // lifted before it ran out
feed.close();                          // on disable
```

- `ref` identifies the punishment in your plugin and must stay the same for its revocation. Connection Guard prefixes it with the source; `source:ref` must match `[A-Za-z0-9:_.-]{1,96}`. A second report with the same ref is ignored.
- Only premium Java UUIDs (version 4) are contributed. Punishments of offline-mode or Bedrock UUIDs, and of addresses without an account, are dropped; for an IP ban of an account set `ipBan(true)` and leave the address out.
- Report a revocation only when staff lifted the punishment early. A punishment that ran out needs no call.
- Calls return at once and are safe from any thread. While contributions are off (not linked, opted out, terms not accepted), they are ignored. Call `close()` when your plugin disables.
