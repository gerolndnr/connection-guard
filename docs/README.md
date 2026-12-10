# Connection Guard documentation

These pages describe **Connection Guard 0.7.0**, the current release. What changed in each version is in the [changelog](../CHANGELOG.md).

New here? Start with the guide for your server. It takes you from download to the first test with a VPN:

| Your server | Guide |
| --- | --- |
| Paper, Spigot or Folia server | [Install on Paper and Spigot](quickstarts/SPIGOT.md) |
| Velocity proxy network | [Install on Velocity](quickstarts/VELOCITY.md) |
| BungeeCord or Waterfall proxy network | [Install on BungeeCord](quickstarts/BUNGEECORD.md) |

On a proxy network, install Connection Guard on the proxy only, not on the servers behind it.

## Everyday use

- [Commands and permissions](COMMANDS.md): every `/cg` command, who may use it, and the notification permissions for staff.
- [A player was refused: find out why](TROUBLESHOOTING.md): the kick code, `/cg explain`, and fixes for common problems.
- [Allow, block or exempt a player or network](ACCESS_RULES.md) with `/cg allow`, `/cg deny` and `/cg exempt`.
- [Updates](UPDATES.md): how new versions are announced and installed with `/cg update`.

## Decide what happens

- [Your policy](CONFIGURATION.md): observe or enforce, what happens on a hit (refuse, notify, command, webhook), country rules and exemptions.
- [Detection services](PROVIDERS.md): which services check an address, in what order, their limits and terms, and your own custom service.
- [When a service does not answer](PROVIDER_FAILURES.md): UNKNOWN results, the failure policy and caching.
- [Rules by network, country or risk](RICH_RULES.md): `asn:`, `operator:`, `country:`, `type:` and score selectors.
- [Messages, languages and colours](LANGUAGES.md): kick screens and staff lines in English, German, Spanish or your own words.
- [Discord webhooks](WEBHOOKS.md): post refusals to a channel.

## Dashboard and shared data

- [Dashboard](CLOUD.md): the free web dashboard at app.connectionguard.net, how to link a server and how to turn it off.
- [Player Intelligence](PLAYER_INTELLIGENCE.md): warnings about players banned on other networks, for linked servers.
- [Connection Guard Intel and your own lists](LOCAL_DATA.md): the built-in signed VPN, Tor, relay and hosting lists, and lists or MMDB files you add.

## Data and privacy

- [What is sent, and to whom](PRIVACY.md): every data flow, its purpose and its off switch.
- [bStats](BSTATS.md): anonymous usage statistics and how to opt out.

## Switch from another plugin

- [Migrate from FoxGate, ProxyShield, VPNGuard, KauriVPN or AdvancedAntiVPN](MIGRATIONS.md): preview, review and apply their settings and rules.

## Larger networks and fine-tuning

- [Lookup limits and diagnosis](OPERATIONS.md): timeouts, workers, join waves, provider budgets and identity checks.
- [Lookup profiles and a daily API cap](LOOKUP_PROFILES.md): local-only checks or a shared daily limit.
- [Login flood limits](OVERLOAD.md): per address, per network and global limits.
- [Redis for several servers](NETWORK_CACHE.md): share lookup answers across a network.
- [IPQualityScore](IPQUALITYSCORE.md): the optional paid-key service.
- [Proxy forwarding, Floodgate and identity](NATIVE_IDENTITY.md): when a UUID can be trusted.
- [Test a policy before it applies](POLICY_REPLAY.md), then [activate and roll it back](POLICY_VERSIONING.md).

## For developers

- [Admission hooks and punishment feeds](ADMISSION_API.md)
- [Provider API v1](PROVIDER_API_V1.md): add a detection source from another plugin.
- [Decision observers v1](DECISION_OBSERVERS_V1.md): receive each decision in your addon.
- [LibertyBans addon](../adapters/libertybans/README.md)
- [Build from source, thin distribution](../CONTRIBUTING.md)

## Background: how it is built and tested

For the curious and for audits; you don't need these pages to run Connection Guard.

- [Provider failover in detail](PROVIDER_RESILIENCE.md) · [Cache tiers](PERFORMANCE.md) · [One budget per login](LOGIN_CHECK_BUDGET.md) · [Lookup runtime lifecycle](LOOKUP_LIFECYCLE.md) · [Platform schedulers](PLATFORM_TASKS.md)
- [Permission and identity evidence](PERMISSION_VALIDATION.md) · [Native challenge addon (experimental)](NATIVE_CHALLENGE.md)
- [How releases are made](RELEASING.md) · [Release qualification](RELEASE_QUALIFICATION.md) · release records [0.6.1](RELEASE_0_6_1.md), [0.6.0](RELEASE_0_6_0.md), [0.5.1](RELEASE_0_5_1.md), [0.5.0](RELEASE_0_5_0.md)
- [Benchmark suite](../benchmarks/README.md) and the public [benchmark results](https://connectionguard.net/benchmark)

## Help

Ask on [Discord](https://discord.gg/8q4HFCh2RK) or [open an issue](https://github.com/gerolndnr/connection-guard/issues). Include the output of `/cg doctor full`, your plugin, platform and Java versions, and what you expected. Remove API keys, webhook URLs and player addresses first.

Guides on the website: [Block VPNs](https://connectionguard.net/guides/block-vpn-minecraft-server) · [Block countries](https://connectionguard.net/guides/block-countries-minecraft-server) · [IP forwarding](https://connectionguard.net/guides/minecraft-ip-forwarding).
