[← All docs](README.md)

# Updates

Connection Guard tells you when a new release is out and can install it for you: `/cg update install` downloads the release, checks it against a signed release list and prepares it for your next restart. Nothing is replaced while the server runs, and nothing happens without a restart you choose.

Available from 0.7.0. Servers on 0.6.x learn about 0.7.0 only from the dashboard and the release pages; install it once by hand, and later releases are announced in the plugin.

## What you see

- **Console.** The status line at startup ends with `0.7.1 available: /cg update`. A security or critical release is marked for attention. After an update the line says `updated from 0.7.0`, followed by `What is new: /cg update notes`. If a release is found while the server runs, one console line says so.
- **Staff in game.** Players with `connectionguard.notify.update` (default: operators) get one chat notice per release, three seconds after they join, with buttons for the notes and the install. It comes back daily while the release fixes a security problem, a critical problem, or replaces a withdrawn version. On a proxy the notice says *Proxy*, on a backend *This server*.
- **Dashboard.** Linked servers show their version with the release they could move to (`v0.6.2 → 0.7.0`). Outdated servers share one note, which suggests `/cg update install` where the plugin has it.

Messages about updates only inform. They never advertise other products.

## Commands

Permission `connectionguard.command.update` (default: operators).

| Command | What it does |
|---|---|
| `/cg update` | Installed and newest version, what is prepared, the last problem. |
| `/cg update install` | Downloads, verifies and prepares the newest release (or the replacement for a withdrawn one). |
| `/cg update cancel` | Removes a prepared release. |
| `/cg update rollback` | Prepares the previous version again (see [Going back](#going-back)). |
| `/cg update check` | Asks for the release list now. Without Intel or Cloud it asks `intel.connectionguard.net` once. |
| `/cg update notes [version]` | Release notes, in the server's language when the list has it. |
| `/cg update auto off\|security\|all` | Prepares releases by itself: none, only security and critical ones, or all. It still waits for your restart. |

## How a release is installed

| Platform | Mechanism |
|---|---|
| Paper, Folia, Spigot | The verified JAR goes to the server's update folder (`plugins/update/`) under the running JAR's file name. The server swaps it in at the next start, as it does for any plugin. |
| Velocity, BungeeCord | The verified JAR waits next to the running one as a hidden file. When the proxy stops, the last thing Connection Guard does is replace its own JAR in one atomic step; the next start loads the new version. Windows does not allow replacing an open file: there the console says at stop which file to replace by hand, with the download link. |

The JAR you ran before is kept in `plugins/ConnectionGuard/updates/previous/` (only the last one).

The release list carries the standalone JAR only. On the optional [thin build](../CONTRIBUTING.md#thin-distribution), `/cg update install` therefore prepares the standalone JAR, which contains the same libraries; to stay on the thin build, replace the thin JAR and its `*-libraries.jar` by hand.

## How it is verified

- **The release list** (`releases.json`) carries an ECDSA P-256 signature. The plugin pins two public keys, the current one and the next one, so the key can be changed without an update. A list older than one the server has already seen is refused.
- **The JAR** must match the size and SHA-256 in the list exactly before it is prepared. Downloads come only from the GitHub release assets of this repository and from Modrinth's file host; a redirect to any other host is refused.
- **Before a release enters the list**, it is rebuilt from its Git tag and must match the published JAR bit for bit. That build is attested, so you can check a JAR yourself:
  ```bash
  gh attestation verify connection-guard-0.7.0-all.jar --repo gerolndnr/connection-guard
  ```
- **A withdrawn release** is never offered. A server that runs one gets a critical notice with the reason and the release to install instead, even if that one is older.

## Settings

```yaml
updates:
  # Console line and staff notices about new releases. false: only /cg update tells you.
  notify: true
  # stable, or beta to also get -beta.N and -rc.N releases.
  channel: stable
  # Prepare releases by themselves: off, security or all. Absent: /cg update auto decides (default off).
  # auto: security
```

When `auto` is in `config.yml`, it wins over `/cg update auto`, and the command says so. `/cg reload` applies changes.

## Network traffic and files

Update checks use a host the server already talks to:

1. With [Connection Guard Intel](LOCAL_DATA.md) on: `https://intel.connectionguard.net/releases.json`.
2. Otherwise, when linked to Cloud: `/v1/releases.json` at the configured `cloud.endpoint`.
3. Otherwise there is no automatic check; `/cg update check` asks `intel.connectionguard.net` once.

The first check runs 30 seconds after start, then every 12 hours. A check sends no player data and no server identifier; the request carries only the User-Agent `ConnectionGuard/<version> (update check)`. A download happens only when you run `/cg update install`, or when `auto` prepares a release, from GitHub (Modrinth if GitHub fails).

Files in `plugins/ConnectionGuard/updates/`:

| File | Content |
|---|---|
| `state.json` | When the last list was issued, the prepared release, the `auto` mode, and per staff member a SHA-256 hash of the UUID with the last release they were told about. No names. |
| `releases.json`, `releases.json.sig` | The last verified list, so the console line works before the first check. |
| `previous/` | The JAR you ran before the last update. |

`plugins/ConnectionGuard/config.reference.yml` is written at every start: every option of the running version with its default, for comparing with your `config.yml`. Connection Guard never reads it.

## Startup checks

At every start the console also says when:

- an update was prepared but did not load (another JAR still wins, or the server was not restarted);
- more than one Connection Guard JAR is in `plugins/`, and which ones;
- your version added options that your `config.yml` does not have yet, with their defaults.

## Going back

`/cg update rollback` prepares the JAR from `updates/previous/`. It works only when the release list says the running version can safely go back that far (for example, when no data format changed). Otherwise the command explains why not; replace the JAR yourself only if you know the older version can read your data.

## For maintainers

How the release list is built, signed and published, and how a release is withdrawn: [Releasing](RELEASING.md#the-signed-release-list).
