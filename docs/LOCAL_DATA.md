[← All docs](README.md)

# Connection Guard Intel and your own lists

Local sources answer on your server, without sending the player's address anywhere:

- **Connection Guard Intel** is built in and on in new installations: signed lists of VPN, proxy, Tor, privacy-relay and hosting networks, published by Connection Guard and downloaded once a day.
- **The Tor exit list** comes from the Tor Project and is refreshed about every four hours.
- **Your own lists and databases** are optional: address lists you choose, and country or ASN databases (MMDB) you import.

Local sources are always checked before any online service. An address they don't list is UNKNOWN, never "clean", so the next source is asked.

<a id="built-in-connection-guard-intel-060"></a>

## Connection Guard Intel

```yaml
provider:
  local:
    connectionguard-intel:
      enabled: true
      update-hours: 24    # 0 disables automatic downloads; /cg local update connectionguard-intel still works
      max-age-hours: 72   # older data counts as UNKNOWN
      relay: VPN          # privacy relays such as Cloudflare WARP, iCloud Private Relay. ALLOW lets them in
      hosting: BLOCK      # data centres and cloud providers. REVIEW: hosting alone only adds information
      booster: ALLOW      # gaming boosters such as Mudfish. VPN counts them as VPN
      p2p: VPN            # exits of peer-to-peer VPNs. ALLOW: the label alone decides nothing
```

The lists are downloaded from **https://intel.connectionguard.net/**. The download sends **no player IP, UUID or name**; the host sees only the server's own connection. Switching the dashboard off does not switch Intel off. Installations that started before Intel existed keep it off until you set `enabled: true`. Sources and licences of the data are listed in the signed manifest and in the [public Intel repository](https://github.com/gerolndnr/connection-guard-intel).

### What each setting means

- `relay: VPN` (default): a privacy-relay address counts as VPN, so a banned player cannot switch WARP on and come back, and a player can switch it off as easily. `relay: ALLOW` makes a relay-only hit a "no VPN" answer that stops the chain; it is not an exemption from rules. Explicit Intel VPN or Tor hits win over overlapping relay ranges.
- `hosting: BLOCK` (default): a hosting-only hit counts as VPN, because players rarely connect from rented servers. With `hosting: REVIEW`, hosting alone stays UNKNOWN information, lets the next source decide, and can still confirm a Blackbox listing. An allowed relay or a booster node inside a hosting range keeps its own setting.
- `booster: ALLOW` (default) makes a booster-only hit a "no VPN" answer, so a player who tunnels for a better ping gets in. `booster: VPN` counts it as VPN ("Gaming booster node"). Explicit VPN, Tor and proxy hits take priority.
- `p2p: VPN` (default) counts an exit of a peer-to-peer VPN (Intel's `P2P` label: VPN Gate, Mysterium, Hola, Urban VPN) as VPN. These exits are usually someone else's home connection and rotate often; Intel keeps them only for a few days and leaves out mobile carrier addresses. `p2p: ALLOW` makes the label informational only.
- The labels `MOBILE` (mobile carriers behind carrier-grade NAT) and `SHARED` (exits that many accounts use across several servers) never block. They appear in `/cg explain <IP>` as a note, because an IP ban or an IP-based alt check on such an address hits innocent players.

The dashboard can switch Intel on or off and choose `relay`; `hosting`, `booster` and `p2p` are set in `config.yml` only.

### Freshness and status

Data counts as stale, and therefore UNKNOWN, once the signed publication time plus `max-age-hours` has passed; stale data can neither block nor feed rules. A failed download keeps the last good data. `/cg local status`, `/cg providers` and `/cg doctor full` show the state, entry counts per list and the publication time; `/cg explain <IP>` names the Intel source and the types it found. `/cg local update connectionguard-intel` downloads now (permission `connectionguard.command.local`).

### How the data is verified

The bundled ECDSA P-256 key authenticates the exact manifest bytes with Java 8 `SHA256withECDSA`. The endpoint and trust key cannot be changed by YAML or Cloud; key rotation requires a plugin update. A bounded manifest (64 KiB) and signature (256 bytes) are verified before any lists are fetched. VPN, TOR, RELAY and HOSTING files must match the signed size, SHA-256 and record count. List limits are 4 MiB and 100,000 networks each. Evaluation-only, future-dated, rollback and malformed bundles are rejected.

All lists activate together behind one atomic disk-generation pointer. Every load rechecks signature and file hashes. An update failure keeps the last good generation; an in-flight login never sees a partially replaced set. At startup, the saved data is verified on a separate worker, and Intel is UNKNOWN until that completes; logins never wait for it. Lookups in the lists take no HTTP worker and no lock.

<a id="061-optional-intel-proxies"></a><a id="062-intel-labels"></a>

The optional lists `PROXY` (`proxy.txt`) and the labels `BOOSTER`, `MOBILE` and `SHARED` (in `additional_lists` of the manifest) are verified the same way. A missing or broken optional list is skipped (`PROXY=SKIPPED` in the status) and never touches the base lists. A proxy hit is positive with type PROXY and takes priority over `relay: ALLOW`. The generation, the freshness setting and the relay, hosting and booster choices each get their own cache namespace, so a changed setting never reuses an older answer.

In parallel voting mode, Intel takes part like any other source, and APIs may still be asked. A separately selected country service still runs its own check.

## Your own lists and databases

Operator-provided local sources are optional and off by default. They do not send player IPs to a detection API. A configured public list download contacts its host to fetch the list, without a player IP. No data subscription or automatic licence acceptance is performed. Attribution declares your actual data source and licence; it does not grant a licence or validate the accuracy of that source.

### Evidence and freshness

- A fresh VPN, PROXY, TOR or RELAY list membership contributes one positive generic VPN vote, with that specific
  classification. No membership means UNKNOWN / `NO_EVIDENCE`, **never a clean negative**. A list is not proof that
  every unlisted address is residential. Multiple sources may be correlated.
- HOSTING membership records `HOSTING=true` for explicit metadata rules. HOSTING, GEO and ASN are enrichment
  sources, excluded from the generic positive threshold and its complete-negative count. A hosting network alone
  does not prove VPN use; Connection Guard Intel's own hosting list still blocks by default (`hosting: BLOCK`),
  because players rarely connect from rented servers. A metadata rule can deny an observed hosting type even when the generic VPN status is UNKNOWN.
- Missing data is UNKNOWN; stale data is UNKNOWN / `STALE_DATA` with no usable stale metadata. Normal OPEN/CLOSED/
  OBSERVE failure policy applies. No list type is implicitly given additional permissions or exemptions.
- Imports take an explicit UTC `as-of` timestamp for a list. Download age uses HTTP `Last-Modified` when present;
  otherwise the diagnostic explicitly says `FETCH`, an acquisition timestamp rather than a claimed publication date.
  MMDB age always uses the database's embedded `build_epoch`, **not the import date**. Recopying a database cannot
  make old data fresh. All sources use their configured `max-age-hours`; the setting is required to reflect your use case.
- `/cg local status`, `/cg providers` and `/cg doctor full` show active type, readiness, content SHA-256, data age, fetch age,
  time basis, family coverage/database type and source/license/notice. No download endpoint appears in these diagnostics.
- Local content or data-time/configuration changes create a different cache namespace. Cached source facts also carry
  an expiry; they cannot outlive their local data just because the normal SQLite/Redis cache TTL is longer.
  The three login adapters and explain also check at the final decision time, after both scopes have finished.
  Expired source facts become UNKNOWN; still-fresh voting sources are reaggregated using the captured threshold,
  which is not lowered. Expired enrichment cannot erase an independent fresh positive.

### Configuration

Use your own licensed list first. This example uses synthetic attribution placeholders, not a supplied production list:

```yaml
required-positive-flags: 1
provider:
  vpn:
    proxycheck: {enabled: false}
    ip-api: {enabled: false}
    iphub: {enabled: false}
    vpnapi: {enabled: false}
    custom: {enabled: false}
    local: {enabled: true}
  local:
    update-hours: 0
    sources:
      - id: vpn-list
        type: VPN
        source: 'Your actual public source or operator-provided dataset'
        license: 'Your actual license'
        notice: 'Actual copyright/attribution notice'
        max-age-hours: 168
      - id: hosting-list
        type: HOSTING
        source: 'Your actual source'
        license: 'Your actual license'
        notice: 'Actual attribution'
        max-age-hours: 168
  geo:
    service: Disabled
```

Disable every other enabled custom/native API source when choosing local-only operation. Geo can be `Disabled`
(no lookup/location) or `Local`; IP-API/ProxyCheck still query their APIs if selected. Keep a threshold that your actual voting
sources can satisfy. Local absence remains UNKNOWN even with an API-free configuration; review the failure policy
and initially use OBSERVE. New settings do not replace an existing operator's ENFORCE choice.

List formats are UTF-8, one literal IP or CIDR per line, with blank lines and full-line `#` comments. No hostnames,
DNS lookups, CSV/HTML/JSON guessing, inline comments, compressed archives or scoped IPv6. IPv4-mapped IPv6 is
canonicalized to IPv4. Native families remain separate; an IPv4-only list does not imply IPv6 coverage.

An optional list source can have a `download-url`: public HTTPS, no credentials/query/fragment and no redirects.
Do not put tokens in source/notice fields. The fetch is bounded to 10 seconds and 4 MiB of decompressed body.
`update-hours: 0` disables automatic downloads; 1..168 opts in. The first scheduled download occurs after that interval.
All updates use one worker with a queue of four, separately from login lookups. Sources without a download URL
and MMDB sources are not automatically fetched. Failures keep the previous source manifest. If lookup admission
prevents publication, validated files remain staged; background publication retries once after one minute, and
the log tells the operator to use `/cg local reload` if still busy. New data is only used after complete activation.

### Import and activation

All local commands require `connectionguard.command.local` on every platform; no file/network work starts without it.

1. Configure attributed sources, then `/cg reload` to validate settings. Missing sources start as UNKNOWN.
2. Run `/cg local prepare`. Copy your files into `local-data/inbox/` **inside the plugin data directory**.
3. Run `/cg local import vpn-list vpn.txt 2026-10-02T09:00:00Z`, using the actual list as-of date.
4. Inspect `/cg local status` and `/cg explain <literal-IP>`. Explain may use any API sources that remain enabled.
5. For an explicitly configured public list URL, `/cg local update vpn-list` fetches, validates, stores and activates it.

Imports accept only a plain inbox filename, not an arbitrary path. Symlinked files or parent directories are refused.
Files and manifests are private (0600; local directories 0700 on POSIX, platform ACLs on Windows). A complete
content-addressed file is stored before an atomic manifest swap; failed parsing/hash/type/size checks do not replace
the manifest. Readers hold immutable heap snapshots, so a file replacement cannot partially change an active reader.
Successful publication requires quiescent lookups and a complete configuration draft. A command explicitly reports
when valid files were staged but could not be activated; use `/cg local reload` after active lookups finish.
Changing a source's attribution/type under an existing ID requires a newly attributed import; use a new source ID
when introducing a differently licensed dataset. Changing freshness limits does not renew the dataset's timestamp.

Only the current owned content generation is retained on disk after a successful source update. Operator-provided
inbox files are left for the operator to manage. Unsupported atomic moves reject the operation rather than writing
an in-place partial manifest.

### Operator-provided MMDB

Add at most one GEO and one ASN source to `provider.local.sources`, with their actual attribution and license:

```yaml
- id: country-db
  type: GEO
  source: 'Your actual country/city data publisher'
  license: 'Actual database license'
  notice: 'Required database attribution'
  max-age-hours: 720
- id: asn-db
  type: ASN
  source: 'Your actual ASN data publisher'
  license: 'Actual database license'
  notice: 'Required database attribution'
  max-age-hours: 720
```

Choose `provider.geo.service: Local` for country checks. Enable `provider.vpn.local.enabled` to expose local GEO/ASN
as source-specific metadata to VPN-scope rules too. Import country/city and ASN files using the same import command;
the supplied timestamp is ignored for freshness in favor of `MMDB_BUILD`. Data acquisition and the publisher's
license/EULA remain operator-controlled. The MIT license on our synthetic test fixtures does not cover GeoLite/GeoIP
production databases. [MaxMind's GeoLite documentation](https://dev.maxmind.com/geoip/geolite2-free-geolocation-data/)
describes their own account and licensing requirements.

Connection Guard's focused Java-8-compatible MMDB reader supports binary format v2, IPv4/IPv6, 24/28/32-bit tree
records, maps/arrays/pointers and normal primitive values. GEO database types must end in `-Country` or `-City`, ASN
types in `-ASN` (each may have `-Lite`). GEO uses actual `country.iso_code`, optional `city.names.en`; ASN uses actual
`autonomous_system_number`/`autonomous_system_organization`. Missing country is UNKNOWN, not registered-country
fallback. Missing ASN is not zero. The local geo result can include fresh ASN information without another transport.

Limits: eight configured sources, at most one GEO + one ASN, 64 MiB per MMDB (128 MiB resident files for a complete
pair, plus transient draft/import copies), 4 MiB / 100,000 networks / 200,000 physical lines / 256 characters per list
line. MMDB metadata is limited to the format's 128 KiB; each decode operation is additionally capped at depth 32,
4,096 decoded values and 256 KiB copied payload. Container limits are checked before allocation; pointer targets,
tree bounds and separator are validated. Import checks structure/metadata; individual lookup records are decoded
with these bounds and invalid records yield UNKNOWN. It does not exhaustively expand the whole data section.
These deliberately strict limits can reject a valid database with unusual records; such data is not treated as clean.

The reader follows the [MMDB v2 specification and resource-limit guidance](https://maxmind.github.io/MaxMind-DB/).
We use a focused reader to retain the plugin's Java 8 core and apply these limits, without bundling an older general
decoder. Heap snapshots avoid mapped-file replacement locks on Windows. Verified synthetic country/ASN round trips,
hostile pointer/payload rejection and provenance hashes are in `core/src/test/resources/mmdb/` and local tests.
They prove behavior on those fixtures, **not detection accuracy or every production database's compatibility**.
