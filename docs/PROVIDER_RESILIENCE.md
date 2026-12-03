# General provider failover and offline protection (0.6.0)

## 0.6.1 defaults and confirmation

The 0.6.1 template selects local Tor/Intel → zowi → Blackbox
(fresh Intel HOSTING confirmation required) → IPQuery. ProxyCheck defaults
**off only in new files** and remains an explicitly selected late fallback;
retain your own key when enabling it. IP-API and ip-check.net remain off.
There is no migration of existing provider selections or order. IP-API remains
available as HTTP-only, non-commercial opt-in
and is always last when enabled. ip-check.net remains off by default.

Blackbox `Y` is positive only when fresh local **Connection Guard Intel HOSTING**
membership confirms the address. Without that membership it is UNKNOWN with
“Blackbox listed the address, not confirmed”; ordinary failover continues and
the next decisive normal provider decides. There is no separate confirmation
request or added confirmation recipient. The 0.6.1 template changes order as
described above; existing files are not reordered. Missing/stale Intel
cannot confirm. `N` remains negative and malformed replies remain UNKNOWN.
`provider.vpn.blackbox.require-confirmation: false` restores 0.6.0 aggregate
blocking. The default true also applies when an existing Blackbox section omits
this setting; the operator file is not rewritten. Confirmed results cannot
outlive the Intel HOSTING data they depend on.

The optional [Intel proxy list](LOCAL_DATA.md#061-optional-intel-proxies)
can block locally before APIs. Detection/performance claims require the final
independent candidate benchmark; the historical 0.6.0 defaults below remain
identified by version.


0.6.0 is published at the maintainer's explicit request. The complete
`mc-antivpn-bench` acceptance matrix remains pending and is required before
claiming comparative detection, false-positive or burst-coverage results.

## Network-first latency and burst limits in the 0.6.1 candidate

zowi is the first network source on new installs, operated by the developer of
FoxGate. Its **local 60/minute cap stays unchanged** because an upstream allowance
is not established. On exhaustion or timeout, confirmed Blackbox and IPQuery
remain ordinary fallbacks; they do not promise the same detection coverage.
A definitive zowi negative stops the chain, even when another source might
classify that address differently. No consensus is added.

The unchanged whole-login deadline is 5,000 ms and the default maximum external
attempts is 16. Existing explicit values stay in force. Previously recorded service
latency does not qualify the new candidate's actual login latency or burst accuracy;
measure its exact JAR in the same benchmark profile before release. The order is an
operator decision aimed at reducing false positives, not an independent accuracy
or latency guarantee.

Geo stays Disabled on new installations. Explicit ProxyCheck Geo still uses the
operator-selected standalone v2/v3 endpoint when ProxyCheck VPN is disabled;
when VPN is enabled, both share one v2 vpn=1 request. Disabling VPN does not switch
Geo to a new recipient. Both explicit choices still disclose the player IP to
ProxyCheck and use the operator's retained key/local quota.

## Lookup contract

`provider.vpn-failover.enabled: true` enables ordered failover for **all selected
VPN sources**: anonymous or keyed ProxyCheck, IPHub, VPNAPI, IPQualityScore,
Blackbox, ip-check.net, zowi, IPQuery, IP-API, custom HTTP providers and explicitly selected API extensions.
It is enabled by default even in existing files without a strategy selection.
It does not enable extra sources, replace keys, change an existing ENFORCE/OBSERVE
mode, or rewrite the file.

The first concrete voting POSITIVE or NEGATIVE answer in provider order decides. UNKNOWN,
quota exhaustion, open circuits, 429, transport errors and invalid/incomplete
answers advance to the next source within the same original whole-login deadline.
Non-voting enrichment cannot supply a threshold vote or terminate the chain.
A locally skipped source receives no IP. With `provider.vpn-failover.hedge-ms`
(300 in new files, 0 when missing), the next network request can start before the
earlier one finishes. Its answer is held until earlier providers give no usable
verdict, so a faster fallback cannot overrule the preferred provider. With `0`,
requests run one at a time. An overlapping or failed request can disclose the IP
to more than one enabled source. No consensus is requested while the chain is active.

```yaml
provider:
  vpn-failover:
    enabled: true
    order: [zowi, blackbox, ipquery, proxycheck, ipcheck, ip-api]
  max-external-attempts: 16
```

The displayed order is the **new-install template only**. Existing files are not
rewritten and absent new sections are disabled. A one-time upgrade notice offers
the recommendation; review the additional recipients below before adding them.
An existing empty/missing order retains local observations first, then ProxyCheck, IPQuery, other
selected sources in their declared order, and IP-API last. Set `order` to provider
section IDs such as `[ipqualityscore, iphub, corporate, proxycheck]`, or selected
extension IDs such as `extension.owned`. Unlisted enabled sources remain fallbacks;
disabled sources are never activated by this list. Local observations still precede
APIs and IP-API remains last. Duplicate, unknown or invalid IDs reject the complete
reload draft. Each source retains its own configured budgets when reordered.
Changing the order, mode or active hedge delay changes the fact-cache namespace.

To restore the previous **parallel voting** behavior, change just:

```yaml
provider:
  vpn-failover:
    enabled: false
required-positive-flags: 2 # use your previous value, normally 1
```

The existing provider selections and configured quorum remain stored. In the chain,
the effective quorum is 1; a stored higher quorum produces a diagnostic notice and
applies again when the chain is disabled. `/cg doctor full` reports the active mode,
effective threshold, order and maximum attempts. The 0.6.1 dashboard contract can switch sequential failover off before
using a multi-provider quorum, edit the partial order and adjust the maximum
attempts. Existing per-source limits remain local. [Managed paths and gating](CLOUD.md#061-provider-order-from-the-dashboard).

The earlier candidate's explicit `provider.vpn-strategy: CONSENSUS` or `FAILOVER`
remains accepted if the boolean option is absent. The new boolean takes precedence.
Malformed legacy values are rejected. The default attempt limit covers up to all
16 allowed sources; an explicitly stored `max-external-attempts: 3` stays 3.
Set it to 1 to limit a lookup to one network attempt; locally skipped circuits or
quotas can still lead to a different usable source. Restarting a process resets
local usage counters; changing the order or switch does not reset retained counters.

In 0.6.0, new files enable anonymous ProxyCheck v2 (`vpn=1`), Blackbox and zowi,
IPQuery and IP-API. ip-check.net is disabled unless explicitly enabled. The bundled Tor snapshot and then signed Connection Guard Intel precede all of them. All three new
services have a conservative **local** `minute-budget: 60`, independent of any
upstream service promise. Locally exhausted sources are skipped without sending
the IP; failures advance within the original **5,000 ms** whole-login budget.
Other keyed and custom sources remain explicitly selected by operators.

Country checks remain separately configured. New files use geo `Disabled` and
an empty country blacklist: a VPN-only login does not send an additional geo
request. Enable a geo source deliberately when configuring country restrictions.
Existing geo selections are retained.

## Evidence and provider conditions

The three new keyless recipients and their privacy/terms limitations are disclosed
in [PROVIDERS.md](PROVIDERS.md#new-keyless-recipients-in-060).
They receive the queried player's IP only when reached in the selected chain.
Malformed text/JSON, redirects, oversized replies, 429 and timeouts are UNKNOWN,
never clean answers. All three use fixed HTTPS endpoints and compressed IPv6;
ip-check.net's IP query parameter is URL-encoded.

* **Blackbox (0.6.0):** exact `Y` means aggregate-list membership and is positive; exact
  `N` is negative; `E` and all other text are UNKNOWN. Its lists also cover hosting
  and cloud. An enforced refusal is described as **Listed by Blackbox
  (VPN/proxy/Tor/hosting/cloud)**, not as an independently verified VPN flag.
  Specific VPN/hosting classifications are not fabricated from `Y`.
* **ip-check.net:** exact `TRUE` is positive, exact `FALSE` is negative; all other
  text is UNKNOWN. Only ordinary outer spaces/tabs/newlines are tolerated.
* **zowi:** explicit `security.vpn.detected`, `security.proxy` (boolean or
  `.detected`) and `security.tor` are positive. A complete all-false set is
  negative. Missing detection fields cannot establish a clean answer. A
  hosting-only response is UNKNOWN review evidence and continues failover,
  with the actual HOSTING fact retained. Residential-proxy data does not vote.

* **ProxyCheck:** [API](https://proxycheck.io/api/),
  [terms](https://proxycheck.io/terms/). 100 keyless IP queries/day;
  the operator's own free key raises that to 1,000. No key/account/IP rotation to
  circumvent limits. VPN checks use the official v2 endpoint with `vpn=1`,
  `asn=1` and `risk=1`; [ProxyCheck documents v2 support until 2035](https://proxycheck.io/api/?db=1).
  This also applies to retained `api-version: v3` configurations: v3 hosting-only
  replies missed explicit v2 VPN signals in the recorded benchmark sample.
  `proxy=yes` is positive unless the only reported type is Hosting.
  An operator name alone is never detection evidence; there is no brand-name list.
  Hosting alone is reviewed and logged, not automatically denied.
  When VPN and geo both select ProxyCheck, they share this one v2 response and
  one local quota reservation, even when a retained setting requests v3.
  The other scope can consume a completed response within the login deadline;
  repeated VPN-only lookups still obey the configured persistent cache policy.
  This bounded in-memory handoff holds at most `lookup.max-inflight` entries,
  expires eligibility after `lookup.deadline-ms`, and discards completed old
  entries on subsequent lookups/source replacement. No second API is queried
  for missing geo fields. Standalone ProxyCheck geo retains the selected API version.
* **IPQuery:** [API and terms/privacy statements](https://ipquery.io/).
  Keyless HTTPS; its official page permits commercial integration and states
  transient caching/abuse-prevention logging. Requires all `risk.is_vpn`,
  `is_proxy`, `is_tor` flags for a complete verdict. A missing flag is UNKNOWN.
  Hosting and risk score alone do not deny. This provider has no separately
  published DPA on the reviewed page; operators must assess their own data
  processing requirements. The fallback is not a claim of an executed AVV.
* **IP-API:** [terms](https://ip-api.com/docs/legal), last-resort keyless HTTP,
  45 requests/minute. Its free endpoint explicitly restricts use to
  non-commercial purposes and environments. Inclusion follows the project
  owner's explicit instruction; this document does not waive that restriction.
  Its broad `proxy` flag is positive evidence; it does not identify VPN, Proxy
  and Tor separately. Hosting alone does not deny.
* ipwho.is free has no security data; ipapi.is anonymous responses removed the
  detection flags on 1 September 2026. Neither is presented as keyless VPN detection.

IP literals are sent in compressed RFC 5952 form to ProxyCheck/IPQuery.
Equivalent compressed/expanded response keys match one canonical cache identity;
wrong or duplicate equivalent response keys are rejected.

## Offline Tor safety layer

The JAR includes an attributed Tor Project exit snapshot. A validated saved
snapshot takes precedence. Membership is checked locally before cache and APIs;
even a cached clean response cannot bypass it. A miss is not a negative verdict.
There is no login-time Tor request. Background refresh uses the official
[bulk list](https://check.torproject.org/torbulkexitlist), not player addresses,
normally every four hours, retrying failed downloads every five minutes.
Invalid/truncated downloads keep the last verified snapshot. Doctor reports age,
staleness and refresh failure. Retained stale membership still blocks: it cannot
cover newly introduced exits and may include formerly active exits. Staff can
use a scoped `/cg allow` exception. `CONNECTIONGUARD_TOR_REFRESH=false` disables
background downloads for controlled tests or fully offline deployments.

## Failure visibility and recovery

Console warnings name the provider and typed failure, without IPs, keys or URLs.
`/cg doctor full` includes provider counters, local quota estimates and circuit state;
the existing Cloud `last_reason`/`paused` fields carry the same facts without new
personal data or new enum values. Local counters are not the provider account's
remaining balance. Circuits honor `lookup.circuit.pause-ms` (the unchanged
30-second shipped default), then allow only one half-open probe. Explicit HTTP 429 Retry-After is honored (up to 24 hours); older
in-flight successful answers cannot erase a rate-limit pause.

Redis startup does not depend on a successful network connection. A bounded
10,000-entry Memory cache is ready immediately; a dedicated daemon probes Redis
every two seconds and reconnects. No Redis credentials enter errors. Memory is
not persistent; local warm entries are retained through recovery. Outage-time
cache clears are reconciled before remote reads resume. SQLite remains supported.

## Modes and acceptance

Only new configuration files default to ENFORCE. Existing explicit OBSERVE or
ENFORCE values and the legacy missing-mode ENFORCE behavior remain unchanged.
A persisted notice is emitted once. VPN denial messages append a localized way
to request a staff `/cg allow` exception, including existing custom translations.

The owner has explicitly approved Blackbox's broader aggregate listing as an
exception to the ProxyCheck/zowi hosting-only review policy. The release was approved
before the full comparison; comparative acceptance still requires an immutable
artifact pin against 0.5.0 in `mc-antivpn-bench`. Detection must meet the
best competitor on the same measured cohorts, false positives must not increase,
burst concrete-check coverage must reach 95%, all four API faults must retain Tor
denial, cold p50 must remain approximately below 300 ms; warm latency is advisory
at the owner's instruction. The new candidate additionally needs keyless/keyed
692-address comparisons and the original five-second timeout check,
and stampede/rejected-reload protection must pass. Core simulations and startup
smokes alone do not establish those comparative results.

## Unchecked admissions and comparison boundaries

Every actual CG-allowed login with an UNKNOWN VPN result increments a bounded,
anonymous coverage counter, even with Cloud and external observers disabled.
A successful fallback (negative or positive), an intentional VPN exception, a
CG-denied login, and `/cg explain` do not increment it. An incomplete consensus
without a conclusive result is counted. One login contributes once, with the
first failed voting source's reason; coalescing does not collapse login counts.

`/cg doctor full` and `/cg cloud status` show `uncheckedAllowed`, the current summary
window and cumulative reasons. Every five minutes the console warns with the
window's count and reasons; zero windows stay quiet. Shutdown reports a final
partial window. Reload retains the counters. No IP, UUID, name or key is kept.
Cloud status includes optional `vpn_unchecked_allowed` anonymous totals, with
same-batch/sequence fallback for APIs that have not deployed this field yet.
Local counts remain exact if an older API rejects the extension; doctor/cloud
status explicitly report that compatibility limit.

Each unchecked admission also counts, once per voting source that stayed UNKNOWN,
a hint `<source>.hosting` (no evidence, but the source saw a hosting address),
`<source>.no_evidence` (for Blackbox: listed, not confirmed by Intel) or
`<source>.failed` (any failure reason), plus the address family. Keys are capped
at 32 (the rest as `other`); the cloud receives them as `signals` and `families`.
They tell "nobody knew" apart from "a data-centre address nobody lists as a VPN".

Logins from non-public addresses (loopback, RFC 1918, fc00::/7, 100.64.0.0/10,
link-local, unspecified) skip VPN and country lookups entirely: these addresses
mean a backend behind a proxy without IP forwarding, a LAN or a tunnel, and
providers answer them inconsistently. They are counted per address class, warned
about on the first login and then at most every six hours, and reported to the
cloud as `local_address_logins`. Deny access rules still apply.

HTTP calls default to 1,500 ms in 0.6.0; explicit older 2,500 ms settings are retained.
The 8 workers, queue 64, max-inflight 128 and circuit pause
30,000 ms retain 0.5.1 defaults. There is no hidden one-second circuit override.
Geo is Disabled for new installs. Controlled test limits are explicit fixture
settings, not evidence that shipped defaults satisfy the burst/recovery gates.
This changed candidate requires a new exact-JAR comparison: detection/FPR,
all four API faults with local Tor, recovery, cold latency, ≥95% concrete burst
checks including failover, stampede, bad reload, and periodic unchecked warnings.
Historical measurements of the earlier operator-name candidate cannot qualify
this one. The owner's temporary warm-latency waiver remains separate.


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

## Historical new-install decisions (0.6.0)

New installations use **ENFORCE** and can deny flagged connections immediately. Geo stays Disabled. `provider.vpn.ipcheck.enabled` defaults to **false**; explicitly enable it only after reviewing its lack of published operator, terms and privacy policy. Blackbox, zowi and IPQuery remain selected network fallback services. Existing selections, mode, keys, timeouts and ordering are retained. An order entry alone never enables a provider.

## Released latency behavior (0.6.0)

The external HTTP attempt default is now 1500ms, supported by the measured ProxyCheck
response timings and the hanging-host regression. Existing explicit timeouts remain
operator choices. The first TIMEOUT opens that provider's circuit immediately; late
success from an already-running request cannot erase the pause. One half-open probe
rechecks the provider after the configured pause. Local quota/circuit refusal allocates
no transport jobs. Pools, queues, in-flight limits, pause and the 5000ms whole-login
ceiling remain unchanged. Failover to available sources is preserved, as confirmed by
Gero: if several untested sources time out sequentially, aggregate latency may exceed
2s until their circuits are open. Measured limits must be reported per case.

Signed Intel startup disk validation/index building is asynchronous and temporarily
UNKNOWN; queries use immutable binary-search indexes without index locks and do not
queue behind transport workers. This does not establish competitive burst percentiles;
the new exact candidate is measured separately.
