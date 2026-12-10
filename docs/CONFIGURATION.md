[← All docs](README.md)

# Your policy

What Connection Guard does when a login matches: watch or refuse, who is told, and which countries are allowed. All settings are in `config.yml` in the plugin folder (`plugins/ConnectionGuard/`, on Velocity `plugins/connection-guard/`). Most of them can also be changed in the [dashboard](CLOUD.md).

After editing `config.yml`, run `/cg reload`. Invalid settings are refused with a reason, and the previous ones stay active. Only a change to the cache connection (`provider.cache`) needs a restart.

<a id="observe-before-enforcing"></a>

## Observe or enforce

```yaml
operation:
  mode: ENFORCE   # or OBSERVE
```

- **ENFORCE** (new installations): logins that match a rule are refused. The player sees a kick screen with what happened, one next step and a four-character code for your staff.
- **OBSERVE**: every login is checked, nobody is refused. The console logs `Would refuse …` and staff see "would be refused" lines. Use it to try a new setup on a live server.

`/cg doctor` and the startup line show the active mode. Existing installations keep the mode they had; an update never changes it.

## What counts as a VPN

Out of the box, a login is flagged when a source reports a VPN, proxy or Tor exit, or when [Connection Guard Intel](LOCAL_DATA.md) lists the address as a privacy relay (such as Cloudflare WARP or iCloud Private Relay), a hosting network or a peer-to-peer VPN exit. Gaming boosters such as Mudfish are let in. You can change each of these:

```yaml
provider:
  local:
    connectionguard-intel:
      relay: VPN      # ALLOW lets privacy relays in
      hosting: BLOCK  # REVIEW: hosting alone only adds information
      booster: ALLOW  # VPN: count boosters as VPN
      p2p: VPN        # ALLOW: the peer-to-peer label alone decides nothing
```

Which services are asked, in which order, and their limits: [Detection services](PROVIDERS.md). Rules for single networks, operators or risk scores: [Rules by network, country or risk](RICH_RULES.md).

<a id="choose-your-policy"></a>

## What happens on a hit

The VPN check (`behavior.vpn`) and the country rule (`behavior.geo`) have the same four actions:

```yaml
behavior:
  vpn:
    kick-player: true          # refuse the login (only in ENFORCE)
    notify-staff: true         # one chat line to staff with connectionguard.notify.vpn
    execute-command:
      enabled: false
      command: 'ban-ip %IP%'   # run by the console; %NAME% and %IP% are filled in
    send-webhook:
      enabled: false           # see Discord webhooks
```

- **kick-player: false** lets flagged players in but still tells staff, for example while you get to know the results.
- **notify-staff** sends one line per refusal: `⛨ Steve refused: VPN · Mullvad  [Allow]`. A click shows why; **Allow** puts a 7-day allow rule into the chat box. Repeats of the same player within two minutes are folded into one line. The console always gets a line with the kick code.
- **execute-command** runs on every hit, so a ban command bans everyone who once used a VPN. Use it only if that is what you want.
- **send-webhook** posts to Discord: [Discord webhooks](WEBHOOKS.md).

## Country rules

Country rules need a country lookup, which is off in new installations. Choose one, then the countries:

```yaml
provider:
  geo:
    service: 'ProxyCheck'   # or IP-API, Local, Disabled
behavior:
  geo:
    type: 'BLACKLIST'       # BLACKLIST refuses the listed countries; WHITELIST refuses all others
    list: ['XX', 'YY']      # two-letter ISO codes
```

| Service | Notes |
| --- | --- |
| `ProxyCheck` | 100 lookups a day without a key, 1,000 with a free key in `provider.vpn.proxycheck.api-key`. With ProxyCheck also on as a VPN source, one request answers both. |
| `IP-API` | No key; 45 lookups a minute, plain HTTP, and free use is for non-commercial servers only. |
| `Local` | An MMDB country database you import yourself; no request leaves the server. [Local data](LOCAL_DATA.md#operator-provided-mmdb). |
| `Disabled` | No country lookup; country rules never match. |

An empty `WHITELIST` refuses every country, so fill in the list before you switch to it. Changing the list needs no cache clear: the cache keeps the country, not the verdict. To let one player or address in despite the country rule, add a rule: `/cg allow add <IP> geo 30d` ([Access rules](ACCESS_RULES.md)).

The country service only sees the address. A player on a VPN appears in the VPN's country, which is one more reason to keep the VPN check on.

## When a check cannot answer

When every source fails, times out or has used up its quota, the result is UNKNOWN, never "clean". `failure-policy` decides what UNKNOWN means:

```yaml
failure-policy:
  vpn: OPEN   # OPEN or OBSERVE: let the player in; CLOSED: refuse for now ("please try again")
  geo: OPEN
```

`CLOSED` keeps everyone out while your sources are down, so choose it only if that is safer for your server than letting a few unchecked players in. It never runs commands or bans. The console warns every five minutes when players were let in unchecked, naming each source and its reason. [When a service does not answer](PROVIDER_FAILURES.md).

## Exemptions

To skip a check for certain players or addresses, choose one of these:

- **A rule** (easiest): `/cg exempt add 203.0.113.7 vpn 30d Streamer setup`. Rules can expire and are listed with `/cg exempt list`. [Access rules](ACCESS_RULES.md).
- **A list in `config.yml`:** `behavior.vpn.exemptions` and `behavior.geo.exemptions` take IP addresses and UUIDs. Names don't work: anyone can pick a name.
- **A permission:** `connectionguard.exemption.vpn` or `connectionguard.exemption.geo`, together with `behavior.vpn.use-permission-exemption: true` (or `geo`) and LuckPerms on the server or proxy where Connection Guard runs.

A VPN exemption does not exempt the country rule, and the other way round. Exempting by UUID works only for accounts Connection Guard can verify: online-mode logins, or forwarded UUIDs from a proxy you declared trusted with `identity.trust-forwarded-uuid` ([identity](NATIVE_IDENTITY.md)).

## Settings from the dashboard

Settings you change in the [dashboard](CLOUD.md#change-settings-in-the-dashboard) override `config.yml` without rewriting it. `/cg cloud settings` lists which values come from the dashboard, and `/cg cloud reset-settings` hands control back to `config.yml`.

## Every option

`plugins/ConnectionGuard/config.reference.yml` is written at every start: every option of the running version with its default and a comment. Connection Guard never reads it; compare it with your `config.yml` after an update. Advanced options are explained in [Lookup limits](OPERATIONS.md), [Lookup profiles](LOOKUP_PROFILES.md) and [Login flood limits](OVERLOAD.md).
