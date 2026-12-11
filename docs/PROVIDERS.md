[← All docs](README.md)

# Detection services

Connection Guard asks detection sources whether an address belongs to a VPN, proxy, Tor or hosting network. **Local sources** answer on your server without a request. **Online services** receive the player's IP address; each has its own operator, terms, accuracy and limits.

No Connection Guard account is needed. Services that need a key use your own key.

Website guide: [Block VPNs on a Minecraft server](https://connectionguard.net/guides/block-vpn-minecraft-server).

## What a new installation uses

| Order | Source | Kind | Sends the player's IP to |
| --- | --- | --- | --- |
| 1 | Tor exit list | local | nobody (the list is fetched from the Tor Project every four hours) |
| 1 | [Connection Guard Intel](LOCAL_DATA.md) | local, signed lists of VPN, proxy, Tor, relay and hosting networks | nobody (the lists are downloaded daily from `intel.connectionguard.net`) |
| 2 | zowi | online, keyless | `api.zowi.gay` |
| 3 | Blackbox | online, keyless | `blackbox.ipinfo.app` |
| 4 | IPQuery | online, keyless | `api.ipquery.io` |

**The first clear answer decides.** Local sources are always checked first. If they don't list the address, zowi is asked; only if zowi gives no answer (an error, a timeout or a used-up limit) is Blackbox asked, and so on. So most logins cost one request, and the next services are only fallbacks. A service that has not answered after 300 ms (`provider.vpn-failover.hedge-ms`) is joined by the next one, so a hanging service does not hold the login for a full timeout; the earlier service's answer still wins if it arrives.

A **Blackbox** listing counts only when Connection Guard Intel also lists the address as hosting, because Blackbox lists hosting and cloud addresses together with VPNs. Otherwise the next service decides. `provider.vpn.blackbox.require-confirmation: false` makes every Blackbox listing count.

Updates never change your services, their order or your keys. An installation from an older version keeps what it had; compare with this page to adopt the current defaults.

<a id="new-keyless-recipients-in-060"></a><a id="how-requests-accumulate"></a>

## All services

| Service | Config ID | Key | Limits | Operator and terms |
| --- | --- | --- | --- | --- |
| zowi | `zowi` | none | `minute-budget: auto`: 80 % of what zowi announces (250 a minute on 22 Nov 2026, so 200) | Zowi, developer of the competing FoxGate plugin. [Service documentation](https://github.com/IDCTeam-Group/FoxGate-Issues/wiki/Services) |
| Blackbox | `blackbox` | none | local cap 60 a minute; the service describes free unlimited use | Cameron Munroe / ipinfo.app. [Documentation](https://blackbox.ipinfo.app/), [privacy](https://ipinfo.app/privacy/); no written terms published |
| IPQuery | `ipquery` | none | no local cap | [ipquery.io](https://ipquery.io/): terms allow commercial use |
| ProxyCheck | `proxycheck` | optional | 100 a day without a key, 1,000 with a free key | [Pricing](https://proxycheck.io/pricing/), [API](https://proxycheck.io/api/) |
| IPHub | `iphub` | required | 1,000 a day free | [API](https://iphub.info/api) |
| VPNAPI | `vpnapi` | required | 1,000 a day free | [vpnapi.io](https://vpnapi.io/) |
| IPQualityScore | `ipqualityscore` | required | 1,000 credits a **month** free | [Setup and details](IPQUALITYSCORE.md) |
| ip-check.net | `ipcheck` | none | local cap 60 a minute | Publishes no operator, terms or privacy policy (checked 6 Oct 2026). Off unless you enable it |
| IP-API | `ip-api` | none | 45 a minute per server address | Plain HTTP; free use is for non-commercial servers only. [Terms](https://ip-api.com/docs/legal). Always asked last |
| Your own service | any name | your choice | your choice | See [custom services](#custom-services) |

Limits and terms were last reviewed between October and November 2026 and can change; check the linked pages before you rely on them. Each service you enable receives player addresses: name it in your server's privacy information.

## Turn services on, off or reorder them

```yaml
provider:
  vpn-failover:
    enabled: true
    order: [zowi, blackbox, ipquery, proxycheck, ipcheck, ip-api]
  vpn:
    proxycheck:
      enabled: true
      api-key: 'your-key'
```

- `enabled: true` turns a service on; listing it in `order` alone does not.
- `order` sets the order of the online services. Enabled services you did not list follow after the listed ones. Local sources always come first and IP-API always last.
- `/cg reload` applies the change. The dashboard can change services, keys and order too.
- **Parallel voting** instead of one-after-another: set `provider.vpn-failover.enabled: false`. Then every enabled service is asked for each new address and `required-positive-flags` decides how many must say VPN. This costs more requests.

## Quotas and the cache

Each answer is cached (`provider.cache.expiration.vpn`, default 1,440 minutes = one day), so a player who joins again does not cost another request. For planning: 100 new addresses a day with one service cost about 100 requests; country lookups count separately.

- `daily-budget` and `minute-budget` on any service stop Connection Guard from asking it more often than you set (0 = no local limit). A service at its limit is skipped and the next one is asked.
- `minute-budget: auto` follows 80 % of the per-minute limit a service announces in its `X-RateLimit-Limit` header.
- `lookup.api-daily-budget` caps all online lookups together per UTC day: [Lookup profiles](LOOKUP_PROFILES.md).
- These counters are local estimates: they reset at a restart, and other servers using the same key spend the same account quota.
- `/cg providers` shows today's use per service. `/cg clear all` empties the cache and makes the next logins cost requests again.

When a service fails or is out of quota, its answer is UNKNOWN, never "clean": [When a service does not answer](PROVIDER_FAILURES.md).

## Custom services

Any detection service with a JSON HTTP API can be added without code. Every section under `provider.vpn` whose name is not a built-in service (`proxycheck`, `ip-api`, `iphub`, `vpnapi`, `ipqualityscore`, `ipquery`, `blackbox`, `ipcheck`, `zowi`) or `local` is read as a custom service. The shipped file contains a disabled example called `custom`. Use one section per service, with any name you like.

```yaml
provider:
  vpn:
    myprovider:                      # any name that is not a built-in service
      enabled: true
      request-type: 'GET'            # GET or POST
      # %IP% is replaced by the player's address. http and https URLs are accepted; use https.
      request-url: 'https://api.example.com/v1/check/%IP%'
      # Prefer a header for keys: the URL can end up in proxy or provider logs.
      request-header:
        - "Authorization: Bearer YOUR_API_KEY"
      # Only used when request-type is POST. %IP% works here too.
      request-body-type: 'application/json'
      request-body: '{ "ip": "%IP%" }'
      response-type: 'application/json'   # the only supported type
      response-format:
        is-vpn-field:
          # Nested fields are joined with '#': { "security": { "vpn": true } } -> security#vpn
          field-name: "security#vpn"
          field-type: 'BOOLEAN'            # BOOLEAN or STRING
          string-options:
            is-vpn-string: "yes"           # STRING only: this value (case-insensitive) means VPN
        vpn-provider-field:
          field-name: ""                   # optional, for example "security#operator"
        # Optional: more facts shown in /cg explain and the dashboard, and usable in rules.
        details:
          proxy: "security#proxy"
          tor: "security#tor"
          hosting: "security#hosting"
          asn: "network#asn"
          isp: "network#org"
          country: "location#country_code"
          risk: "risk"
      # Optional: locally counted limits, 0 = unlimited. Set them to your plan's limits.
      daily-budget: 0
      minute-budget: 0
```

How the answer is read:

- `is-vpn-field` is required. With `BOOLEAN` the field must be a JSON `true`/`false`. With `STRING` it is compared with `is-vpn-string`, ignoring case.
- A missing field or a field of the wrong type does not count as "no VPN". The lookup counts as failed, and your `failure-policy.vpn` decides what happens to that login. A missing optional `details` field simply stays unknown.
- `%IP%` also works in header values and field paths, for APIs that key their answer by address (for example `"%IP%#proxy"`).
- A custom service takes part in the order like a built-in one, with its section name as its ID in `provider.vpn-failover.order`, and votes like one in parallel mode.

The plugin checks the section when it loads the configuration. An invalid method, URL, header (it must contain `:`) or response type, or an empty `is-vpn-field`, is reported as a configuration error; on `/cg reload` the previous settings stay active. Check the service's terms, limits and data protection information before sending player addresses to it. Other plugins can add sources through the [provider API](PROVIDER_API_V1.md).

With failover on, a custom service that is not named in `provider.vpn-failover.order` is asked after the services named there and before IP-API; add its name to the list to choose its place. Before you enable one, look at one answer of your plan with `curl` (each example below shows the command): providers change fields between plans, and if your plan's answer lacks the `is-vpn-field`, every lookup fails.

### Example: IP2Location.io

[IP2Location.io](https://www.ip2location.io) answers with location and network data on every plan. What it detects depends on the plan:

| Plan | Lookups | Detection fields |
| --- | --- | --- |
| No key | 1,000 a day | `is_proxy`: open proxies only |
| Free key | 50,000 a month | `is_proxy`: open proxies only |
| Starter | 150,000 a month | `is_proxy`: open proxies only |
| Plus, Security | 300,000 or 600,000 a month | a `proxy` object with `is_vpn`, `is_tor`, `is_public_proxy`, `is_data_center` and more |

On the free and Starter plans it does not flag VPNs or Tor exits. In the public benchmark's service comparison (maintained by Connection Guard's author), IP2Location.io without a key flagged 82 of 520 VPN, Tor and proxy addresses ([results](https://github.com/gerolndnr/mc-antivpn-bench/blob/main/docs/overview/RESULTS.md#detection-services-on-their-own)). IP2Location requires a visible credit when you use the free plan or no key, for example on your server's website: "*Your server* uses IP2Location.io [IP geolocation](https://www.ip2location.io) web service." Paid plans need no credit.

**Free key, Starter, or no key:** a refusal here means an open proxy.

```yaml
provider:
  vpn:
    ip2location-io:
      enabled: true
      request-type: 'GET'
      request-url: 'https://api.ip2location.io/?ip=%IP%'
      # Remove the header to use it without a key (1,000 lookups a day).
      request-header:
        - "Authorization: Bearer YOUR_API_KEY"
      response-type: 'application/json'
      response-format:
        is-vpn-field:
          field-name: "is_proxy"
          field-type: 'BOOLEAN'
        vpn-provider-field:
          field-name: ""
        details:
          proxy: "is_proxy"
          country: "country_code"
          asn: "asn"
          isp: "as"
      daily-budget: 1600   # a free key's 50,000 a month; 1000 without a key
      minute-budget: 0
```

**Plus or Security:** VPN detection. Check first that your answer has a `proxy` object:

```yaml
provider:
  vpn:
    ip2location-io:
      enabled: true
      request-type: 'GET'
      request-url: 'https://api.ip2location.io/?ip=%IP%'
      request-header:
        - "Authorization: Bearer YOUR_API_KEY"
      response-type: 'application/json'
      response-format:
        is-vpn-field:
          field-name: "proxy#is_vpn"
          field-type: 'BOOLEAN'
        vpn-provider-field:
          field-name: ""
        details:
          vpn: "proxy#is_vpn"
          tor: "proxy#is_tor"
          proxy: "proxy#is_public_proxy"
          hosting: "proxy#is_data_center"
          country: "country_code"
          asn: "asn"
          isp: "as"
      daily-budget: 0   # set it to your plan's limit
      minute-budget: 0
```

Check an answer: `curl -H "Authorization: Bearer YOUR_API_KEY" "https://api.ip2location.io/?ip=8.8.8.8"`. The example refuses on `is_vpn` only; Tor exits are flagged in `is_tor`, and Connection Guard Intel's Tor list, on by default, refuses them.

### Example: VPNDetection

[VPNDetection](https://vpndetection.io) answers `is_vpn`, `is_tor` and `is_relay` on its free plan: 50,000 lookups a month with a free key, no card needed. `is_relay` marks iCloud Private Relay and similar relays. They are not `is_vpn`, so VPNDetection alone does not refuse them; with Intel on, `provider.local.connectionguard-intel.relay` decides (`VPN`, refused, in new installations). The paid plans add `is_hosting` and the VPN operator's name; the example reads them when they are there, and they stay unknown on the free plan. The API also answers without a key, but its limits without one are not documented, so use a key. VPNDetection is not yet part of the public benchmark.

```yaml
provider:
  vpn:
    vpndetection-io:
      enabled: true
      request-type: 'GET'
      request-url: 'https://api.vpndetection.io/%IP%'
      request-header:
        - "Authorization: Bearer YOUR_API_KEY"
      response-type: 'application/json'
      response-format:
        is-vpn-field:
          field-name: "is_vpn"
          field-type: 'BOOLEAN'
        vpn-provider-field:
          field-name: ""
        details:
          vpn: "is_vpn"
          tor: "is_tor"
          relay: "is_relay"
          hosting: "is_hosting"          # paid plans
          operator: "vpn#provider_name"  # paid plans
          country: "location#country"
          asn: "asn#asn"
          isp: "asn#name"
      daily-budget: 1600   # 50,000 a month
      minute-budget: 0
```

Check an answer: `curl -H "Authorization: Bearer YOUR_API_KEY" https://api.vpndetection.io/8.8.8.8`. When the month's lookups are used up, the API answers HTTP 429 and Connection Guard counts the lookup as rate-limited, never as clean. Tor exits are `is_tor`, not `is_vpn`; Connection Guard Intel's Tor list refuses them. VPNDetection states that it keeps every request, with the address looked up, for 13 months; name it in your players' privacy information.

## More detail

[Provider failover in detail](PROVIDER_RESILIENCE.md) covers each service's exact response handling, the history of the defaults and the test evidence. [Rules by network, country or risk](RICH_RULES.md) shows which facts each service reports.
