[← All docs](README.md)

# Access rules: allow, deny, exempt

Rules are your own decisions about single addresses, ranges or players. They apply before any detection service is asked and work the same on Paper, Spigot, Folia, Velocity and BungeeCord.

| Rule | Effect |
| --- | --- |
| `allow` | Let the target in even if the VPN check or the country rule flags it. |
| `deny` | Refuse the target. A deny always wins over allow and exempt. |
| `exempt` | Skip the check for the target. |

Each rule has a scope: `vpn` (the VPN check), `geo` (the country rule) or `all`. Besides addresses and UUIDs, rules accept [selectors](RICH_RULES.md) for ASN, ISP/operator, classification, country and scores.

## Examples

```text
/cg allow add 192.0.2.0/24 vpn 2h Temporary lab access
/cg allow add 198.51.100.7 vpn 7d
/cg deny add 2001:db8::/32 all 7d Laboratory subnet restriction
/cg exempt add 069a79f4-44e9-4726-a5be-fca90e38aaf5 geo 15m Verified identity fixture
/cg allow list
/cg deny remove 2001:db8::/32
/cg exempt remove 069a79f4-44e9-4726-a5be-fca90e38aaf5
```

The examples use documentation addresses. Staff with `connectionguard.notify.vpn` can also click **Allow** on a refusal line, which puts a 7-day allow rule into the chat box.

## Details

`remove` takes the target as it was added (a single address may be written without `/32` or `/128`) and removes every rule of that kind for it; the rule ID from `access-rules.json` also works. `add` requires a literal IPv4/IPv6 address, CIDR or canonical UUID, a scope (`vpn`, `geo`, `all`), a duration (`s`, `m`, `h`, `d`, up to a year, or `permanent`) and optionally a reason. Player names are not accepted, because a name alone proves nothing. Permission nodes are `connectionguard.command.allow`, `.deny`, `.exempt`; they cover only that effect's additions/removals/list. UUID matching requires authenticated/trusted identity as described in [operations](OPERATIONS.md).

Precedence per scope: **explicit DENY > ALLOW > EXEMPT > ordinary provider/country rules**. An explicit denial in either scope denies the connection. Allow/exempt skips only the selected scope's external lookup. Global OBSERVE suppresses enforcement of denials. A narrow UUID allowance does not defeat a broad manual denial: remove/change the conflicting denial explicitly. Expired rules cannot affect decisions, including during a cloud outage. Background Cloud sync also prunes expired records; with Cloud disabled, an expired record may remain until an administrative removal. Within the same effect, the first matching stored rule explains the result; duplicate effects do not alter the access outcome.

Networks with host bits are canonicalized to their subnet. IPv4-mapped IPv6 addresses match IPv4. Mapped CIDR prefixes `/96..128` become IPv4 `/0..32`; wider mapped ranges are rejected. Native IPv4 and IPv6 families are otherwise distinct. Invalid addresses and hostnames never trigger DNS resolution.

Rules are stored in the private `access-rules.json` file in the plugin data directory. Limits: 512 rules, 1 MiB file, 200-character reason without control characters. The reason is optional; a rule added without one stores "no reason given" in the server's message language. Lists display at most 20 active entries. Each update validates the complete draft, writes and syncs a temporary file, and atomically replaces the original before activating an immutable snapshot. An invalid reload or failed write retains the previous rules. Symbolic-link rule files are rejected. Commands update the active rules immediately and persist across restarts. If you edit or delete the file by hand, run `/cg reload`: a changed file is loaded, a deleted one means no rules, and an invalid one is refused while the active rules stay. Cache clearing is unnecessary because manual access rules are evaluated before cached intelligence/provider calls.

Rules can also be added and removed in the [dashboard](CLOUD.md). Their end times are absolute, so keep the server clock synchronized; a rule that arrives already expired is acknowledged without being added. An ALLOW never overrides an explicit DENY; remove the conflicting DENY before granting access.

The kick screen never shows the rule's reason or target; staff see them in `/cg explain`.
