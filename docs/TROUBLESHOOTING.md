[← All docs](README.md)

# Troubleshooting

Start with `/cg doctor`. It names each problem it can see and the next step for it. The sections below cover what it cannot see.

## A player was refused and should not have been

1. **Ask for the code.** Every kick screen ends with four characters, for example `K7QM`. Run `/cg explain K7QM`. Codes are kept 24 hours, also across restarts. Without a code, `/cg explain <player name>` finds a recent refusal, and `/cg explain <IP>` checks an address.
2. **Read the verdict.** The first line says what happened; below it you see what each source found, the country and the rule that decided. `/cg explain <code> full` shows every raw value.
3. **Let the player in.** The quickest way is a rule for their address: `/cg allow add 203.0.113.7 vpn 30d` (use `geo` for a country refusal). Staff with the notification permission can also click **Allow** on the refusal line. [Access rules](ACCESS_RULES.md).

If the same kind of player is refused again and again, change the policy instead:

| `/cg explain` says | What it means | What you can do |
| --- | --- | --- |
| Private Relay | Cloudflare WARP or iCloud Private Relay, which many phones use by default | Set `provider.local.connectionguard-intel.relay: ALLOW` |
| hosting network | The address belongs to a data centre or cloud provider | Set `provider.local.connectionguard-intel.hosting: REVIEW` |
| A VPN from one service only | One source flagged it, the others did not answer or were not asked | Compare with `/cg explain <IP> full`; report a wrong result to that service |
| A country | Your country rule matched | Check `behavior.geo.type` and `list`; a VPN can make a player appear in another country |
| blocked by a rule | One of your own `deny` rules | `/cg deny list`, then `/cg deny remove <target>` |

After a change, `/cg clear <IP>` forgets the cached answer for that address, so the next login is checked again. A detection result is not proof that a player did anything wrong. [Your policy](CONFIGURATION.md) · [Detection services](PROVIDERS.md).

## Almost every player is refused, or every login shows the same address

Connection Guard runs on a backend behind a proxy that does not pass on the players' addresses. Every login then seems to come from the proxy's address, often a private one such as `127.0.0.1` or `10.0.0.5`. Connection Guard skips checks for private addresses and `/cg doctor` says "logins came from a local network address".

Fix it by installing Connection Guard on the proxy instead ([Velocity](quickstarts/VELOCITY.md), [BungeeCord](quickstarts/BUNGEECORD.md)), or by turning on [IP forwarding](https://connectionguard.net/guides/minecraft-ip-forwarding) between proxy and backend. On a LAN server, private addresses are expected.

## Players are let in without a check

The console warns every five minutes, and `/cg doctor` says "logins were let in without a clear VPN answer". It happens when no source could answer: services were down, slow or out of quota. `failure-policy.vpn: OPEN` (the default) then lets the player in.

- `/cg providers` shows each source, its state and today's use.
- Keep Connection Guard Intel on (the default): it answers locally, without a request.
- Add a second service, for example ProxyCheck with a free key: [Detection services](PROVIDERS.md).
- If letting players in unchecked is worse for your server than refusing them for a moment, set `failure-policy.vpn: CLOSED`: [When a service does not answer](PROVIDER_FAILURES.md).

## A service stopped answering, or its budget is used up

The console says so once when it happens and once when the service is back. In between, the other sources and the cache keep checking. A used-up daily budget (`lookup.api-daily-budget` or a service's `daily-budget`) is reported once a day and resets at midnight UTC. `/cg providers` shows the state; a wrong API key appears there as well.

<a id="permission-exemptions"></a>

## An exemption permission does not work

Check these in order:

1. The switch is on: `behavior.vpn.use-permission-exemption: true` (and `geo` for the country rule). The permission alone does nothing.
2. LuckPerms runs on the **same** server or proxy as Connection Guard, and the permission is set there.
3. The permission is not limited to a world: the check runs before the player is in one.
4. The right scope: `connectionguard.exemption.vpn` does not exempt the country rule, and `.geo` does not exempt the VPN check.
5. The account is verified: online mode, or a forwarded UUID from a proxy you declared trusted. An offline-mode name can be picked by anyone, so it never exempts.

A rule is often simpler: `/cg exempt add <IP or UUID> vpn 30d`. More background: [identity](NATIVE_IDENTITY.md) and [permission evidence](PERMISSION_VALIDATION.md).

## Staff don't see refusal lines

- They need `connectionguard.notify.vpn` or `connectionguard.notify.geo`. On Velocity and BungeeCord, grant them on the proxy.
- `behavior.vpn.notify-staff` (or `geo`) must be `true`.
- Repeats of the same player within two minutes are folded into one line with `×3`.

## `/cg reload` is refused

The reply names the reason below the message, for example `failure-policy.vpn must be OPEN, CLOSED or OBSERVE.` Your previous settings stay active until you fix the file and reload again. A change to the cache connection needs a restart instead of a reload.

## Messages show old texts or raw colour codes

Texts you never changed follow the new defaults after an update; texts you wrote stay. If an old message file was rewritten, your previous file is kept as `translation/<lang>.yml.bak`. Colours and hex codes: [Messages and languages](LANGUAGES.md).

## The dashboard does not show the server

- `/cg cloud status` says whether the connection is on, linked and syncing, and names the last error.
- `/cg cloud link` gives a fresh personal link (valid 24 hours).
- The server must reach `https://api.connectionguard.net`. Some hosts block outgoing connections; ask your host to allow it.
- The connection is off if `cloud.enabled: false`, `/cg cloud disable`, `CONNECTIONGUARD_CLOUD=false` or `-Dconnectionguard.cloud=false` is set. [Dashboard](CLOUD.md).

## An update did not load

The console says at start when a prepared update was not loaded. Usually the server was not restarted, another Connection Guard JAR in `plugins/` won, or your host or Docker image puts back its own copy of the plugins at start; then update there. If the console lists more than one Connection Guard file, delete all but one. [Updates](UPDATES.md).

## The thin JAR does not start

The optional `-thin.jar` downloads its libraries from GitHub at the first start. If the server cannot reach GitHub, the console says why and what to do. The simplest fix is the standalone `connection-guard-<version>-all.jar`, which needs no download. [Thin distribution](../CONTRIBUTING.md#thin-distribution).

<a id="report-a-reproducible-issue"></a>

## Ask for help

Ask on [Discord](https://discord.gg/8q4HFCh2RK) or [open an issue](https://github.com/gerolndnr/connection-guard/issues). Include:

- the output of `/cg doctor full`,
- your Connection Guard, server or proxy and Java versions, and whether a proxy is in front,
- what you expected and what happened, and `/cg explain <code> full` for a wrong decision.

Remove API keys, webhook URLs, player addresses and UUIDs before you post.
