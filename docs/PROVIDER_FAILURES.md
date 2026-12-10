[← All docs](README.md)

# When a service does not answer

Online services fail sometimes: they time out, return an error or reach their limit. Connection Guard never treats a missing answer as "clean". It moves on to the next source, and if none can answer, the result is **UNKNOWN**.

## What happens to the login

1. **The next source is asked.** In the default one-after-another mode, an error, a timeout or a used-up limit moves on to the next service in the [order](PROVIDERS.md#turn-services-on-off-or-reorder-them). A service that has not answered after 300 ms is joined by the next one, so a hanging service costs about a third of a second, not a full timeout.
2. **The login waits at most `lookup.deadline-ms`** (default 5,000 ms) for all of its checks together. Each request has its own limit, `lookup.http-timeout-ms` (default 1,500 ms).
3. **If no source could answer, the result is UNKNOWN** and `failure-policy` decides:

| `failure-policy.vpn` / `.geo` | UNKNOWN means |
| --- | --- |
| `OPEN` (default) | Let the player in. Counted as "let in without a clear VPN answer". |
| `OBSERVE` | Let the player in, the same as OPEN, and keep the reason visible in `/cg explain` and `/cg providers`. |
| `CLOSED` | Refuse for now: the player sees "Please try again in a moment". No command, ban or text webhook runs. |

Your own `deny` rules and fresh answers from local sources still apply when every online service is down. The console warns every five minutes about players who were let in unchecked, naming each source and its reason, and `/cg doctor` shows the count.

## Paused sources

- **Errors and timeouts:** after `lookup.circuit.failures` failures in a row (default 3), the source is paused for `lookup.circuit.pause-ms` (default 30 seconds), then tried once before it is used again.
- **Rate limits** (HTTP 429) and used-up quotas pause the source at once, for as long as the service asks, at most an hour.
- The console reports a source once when it stops answering and once when it is back. `/cg providers` shows the state of every source.

While a source is paused, it is skipped without sending the player's address, and the next one is asked.

## What is cached

| Result | Cached? |
| --- | --- |
| A source says VPN | Yes, for `provider.cache.expiration.vpn` minutes |
| A source gives a clear "no VPN" | Yes |
| UNKNOWN | No: the next login of that address is checked again |

In parallel voting mode (`provider.vpn-failover.enabled: false`), a "no VPN" verdict is cached only when every enabled service answered, and a VPN verdict once `required-positive-flags` services said VPN.

After you fix a source, `/cg clear <IP>` forgets the cached answer for one address; `/cg clear all` forgets every answer and makes the next logins cost requests again.

## When the cache itself fails

If Redis is unreachable at start, Connection Guard uses an in-memory cache and connects to Redis in the background. If the cache cannot be used at all, `/cg doctor` says "The cache is not available; every login is looked up again": logins are still checked, but each one costs requests. Check `provider.cache` (file permissions, Redis address) and restart.

Warnings name the failed source without its error message, so no request URL, address or API key ends up in the log.

More detail: [Provider failover in detail](PROVIDER_RESILIENCE.md) and [Lookup limits](OPERATIONS.md).
