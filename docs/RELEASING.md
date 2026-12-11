[← All docs](README.md)

# Releasing Connection Guard

Every stable release follows these steps in this order. The gate (`ci/release_gate.py`, run by the publication helper before
any upload) checks the parts a machine can check and stops the release when one is missing. The owner's decisions are
marked **Owner**; nothing is published without the owner's go for that version.

A release is always a **benchmarked release candidate with its final version number**. From 0.7.0 the gate refuses a
release whose JAR differs from the benchmarked candidate in anything but the version, or whose source changed code after
the candidate.

## 1. Scope

- **Owner:** go for the release and its version number.
- Settle what has to be in it and what stays out (open drafts). Everything that goes in is merged into `master` with a green
  Build.
- **Owner:** approve new or changed legal and listing texts (privacy sections, listing sentences, website privacy page).

## 2. Release candidate

- PR "Release candidate X.Y.Z-rc.N": the version in `build.gradle.kts` becomes `X.Y.Z-rc.N`, nothing else. Merge after the
  owner's OK and a green Build.
- Before opening that PR, build the candidate version locally and run every step of the Build workflow against it, from a
  clean tree. The first candidate of a release is often the first build with a pre-release version since the last release,
  so a check that only knows `X.Y.Z` or `-SNAPSHOT` fails here; fix it on `master` first (`ci/` only).
- **From here until the release, `master` takes no code.** Documentation, `ci/` and `release-index/` may change; any other
  change needs a new candidate (`rc.N+1`) and a new benchmark. The gate checks this.
- Take the standalone JAR of the Build run of the merge commit, or build it from that commit: the build is reproducible, both
  must have the same SHA-256. Keep it in the operations workspace as
  `delivery/benchmarks/rc-X.Y.Z-rc.N/connection-guard-X.Y.Z-rc.N-all.jar`.
- A candidate never downloads its libraries: the thin JAR of a candidate is used with a preinstalled
  `connection-guard-X.Y.Z-rc.N-libraries.jar`. Only `X.Y.Z` carries a download link.

## 3. Benchmark the candidate (mandatory)

In [mc-antivpn-bench](https://github.com/gerolndnr/mc-antivpn-bench), on a branch `candidate/X.Y.Z-rc.N` (never merged
into the README overview):

1. Add `candidates/connection-guard-X.Y.Z-rc.N.jar` and its pin in `products/candidate-pins.json` (SHA-256, source commit and
   Build run). Point `products/connection-guard-candidate.json` at it, with the last release as `previous_pins`. Add the
   line to *Corrections and changes* in `METHODOLOGY.md`. The harness checks the pinned SHA-256 before it installs the JAR.
2. Start every family on that branch, the candidate next to the last release's product (for example
   `connection-guard-062`):

   | Family | Inputs |
   | --- | --- |
   | functional | `products=connection-guard-candidate` |
   | detection | `products=connection-guard-candidate,connection-guard-<last>`, `detection_profiles=enforce`, one `dataset` day for both, full dataset |
   | failure | `products=connection-guard-candidate` |
   | redis | `products=connection-guard-candidate` |
   | performance | `products=connection-guard-candidate`, `perf_rounds=3`, Paper and Velocity |

   ```sh
   gh workflow run bench.yml -R gerolndnr/mc-antivpn-bench --ref candidate/X.Y.Z-rc.N -f family=detection \
     -f products=connection-guard-candidate,connection-guard-062 -f detection_profiles=enforce -f dataset=YYYY-MM-DD
   ```

   Standard runs get no keys. Datasets are never pulled forward or relabelled for a candidate.
3. Analyse the results against the last release and write them to the operations workspace:
   - `delivery/benchmarks/rc-X.Y.Z-rc.N/report.md`: per family what was measured, the candidate against the last release,
     every regression with its cause as far as the data shows it, and the limits (shared sources between the benchmark and
     Intel, platforms not measured, retries). The report names the candidate's SHA-256.
   - `delivery/benchmarks/rc-X.Y.Z-rc.N/audit.json` (format below).
4. **Owner:** every regression needs the owner's explicit acceptance, quoted in the audit. A rejected candidate gets fixed
   and becomes `rc.N+1`; its benchmark starts again from step 1.

Release notes and listings make no claim the benchmark does not support.

```json
{
  "schema": 1,
  "kind": "connection-guard-rc-benchmark",
  "release": "0.7.0",
  "baseline": "0.6.2",
  "candidate": {"version": "0.7.0-rc.1", "commit": "<40 hex>", "sha256": "<64 hex>",
                "artifact": "delivery/benchmarks/rc-0.7.0-rc.1/connection-guard-0.7.0-rc.1-all.jar"},
  "bench_commits": ["<head of candidate/0.7.0-rc.1 the runs used>"],
  "families": {
    "functional":  {"runs": ["<run id>"], "result": "pass"},
    "detection":   {"runs": ["<run id>"], "result": "pass", "dataset": "2026-12-08",
                    "candidate": {"positives": 382, "blocked": 376, "negatives": 310, "refused": 2},
                    "baseline":  {"positives": 382, "blocked": 375, "negatives": 310, "refused": 2}},
    "failure":     {"runs": ["<run id>"], "result": "pass"},
    "redis":       {"runs": ["<run id>"], "result": "pass"},
    "performance": {"runs": ["<run id>"], "result": "pass", "rounds": 3, "platforms": ["paper", "velocity"]}
  },
  "regressions": [{"family": "detection", "finding": "...", "owner_accepted": "<quote, date>"}],
  "report": "delivery/benchmarks/rc-0.7.0-rc.1/report.md",
  "verdict": "accept"
}
```

The gate requires every family with runs and an analysed `result` (`pass` or `regression`), detection counts of candidate
and baseline on the same dataset (fewer blocked or more refused must be marked a regression), three performance rounds on
Paper and Velocity, the owner's acceptance for every regression, a report that names the candidate's SHA-256, the baseline
and every family, and `"verdict": "accept"`. Before publishing, the helper also checks on GitHub that every run succeeded on
one of `bench_commits` and that the candidate pin there has the candidate's SHA-256.

## 4. Release commit

- PR "Release X.Y.Z": `version = "X.Y.Z"` in `build.gradle.kts`, the dated section `## X.Y.Z — YYYY-MM-DD` in
  `CHANGELOG.md`, the current release in `README.md`, `docs/README.md` and the three quickstarts (JAR name, tested versions). Nothing else. Merge after the owner's OK and a green Build on the merge
  commit.

## 5. Qualify the release JAR

From a clean worktree of the release commit (`repos/wip/release-vXYZ` in the operations workspace):

- `./gradlew check thinJar :adapters:libertybans:jar :adapters:limbo:jar`, twice: the same SHA-256 for the standalone, thin,
  libraries and addon files.
- `ci/verify_artifact.py`, `ci/verify_runtime_distribution.py`, `ci/test_release_gate.py`, `ci/messages.py check`,
  `ci/release_index.py check`, the Java 8 drivers of the Build workflow, `ci/test_runtime_libraries.py`.
- Startup evidence with exactly this JAR: `ci/startup_smoke.py --platform paper --accept-eula …` and
  `--platform velocity …`. Further checks on the newest Paper and Velocity, BungeeCord and Folia, the thin JAR, and an upgrade
  from the last release's data.
- The release manifest `delivery/release-X.Y.Z.json` in the operations workspace: version, `previous_version`,
  `source_commit`, `sha256`, `distribution` (`thin`, `libraries`), `optional_assets`, `startup_evidence`, `benchmark` (path to
  `audit.json`), Minecraft and Velocity versions for Modrinth and Hangar.
- `tools/release_operations.py gate status --version X.Y.Z` must pass.

## 6. Cloud before plugin

Website texts first, then API and dashboard, then the plugin. The dashboard must work with the new and the last release.

## 7. Publish

**Owner:** go for publication of this exact JAR.

1. `release_operations.py github publish`: tag `X.Y.Z` (no `v`, never moved), standalone, thin and libraries JARs, addons,
   `SHA256SUMS`. All appear together.
2. `release_operations.py modrinth publish` and `hangar publish` (standalone JAR).
3. **Owner:** SpigotMC update in the browser, external download to the GitHub JAR.
4. Release list: first move `master` to `X.Y.(Z+1)-SNAPSHOT` (section 9): while `master` carries the released version,
   `ci/verify_version.py` fails every new commit, this PR included. Then `ci/release_index.py add X.Y.Z --severity …`,
   notes in English and German that only inform, PR and merge.
   Start the workflow *Release list*; **Owner** approves the environment `release`. Then
   `https://intel.connectionguard.net/releases.json` and the cloud's `/v1/releases.json` list X.Y.Z with a valid signature.
5. Download every published file again and compare it with the qualified SHA-256 (the helper does this for GitHub, Modrinth
   and Hangar).

## 8. Announce

Download page and listing descriptions; one Discord post in `updates` (dry run first, event key `release:X.Y.Z`).

## 9. After the release

- `master` to `X.Y.(Z+1)-SNAPSHOT` (already done before the release list, step 7.4); `ci/messages.py history` so the
  released default texts stay recognisable.
- Evidence in `delivery/releases/X.Y.Z/`, an entry in `docs/OPERATIONS.md` of the operations workspace.
- The benchmark's stable product moves to the new release (`connection-guard-XYZ`), measured nightly from then on.
- Watch error reports, adoption and support. A fix is always a new version; tags and published files are never replaced.

## The signed release list

`release-index/releases.json` is the reviewed source; [`ci/release_index.py`](../ci/release_index.py) checks it in every build. The workflow **Release list** (`.github/workflows/release-index.yml`) signs it. It runs only when started on `master`, and the environment `release` asks the owner to approve each run. It:

1. rebuilds every release that is new to the list from its tag and stops unless the JAR matches the published one bit for bit;
2. downloads every listed URL and checks size, SHA-256, the version in `plugin.yml` and GitHub's own digest;
3. refuses to change a published release's JAR, date or channel, or to drop it;
4. adds `issued`, signs with `RELEASE_SIGNING_KEY`, checks the signature against the pinned keys, attests the rebuilt JARs and publishes `releases.json` and `releases.json.sig` to the branch `release-index`.

`intel.connectionguard.net` serves that branch within a minute, and only as a pair whose signature verifies. Servers see a new list at their next check, at most 12 hours later, or at once with `/cg update check`.

**Adding a release** after it is published on GitHub (and Modrinth):

```bash
python3 ci/release_index.py add 0.7.0 --severity normal
```

This fills in size, SHA-256 and URLs from the published files and leaves placeholder notes, which `check` refuses until they are written: up to six lines of at most 200 characters, in `en`, `de` and `es`. Optional: `config` (new options with their default and a note, shown at startup to servers that lack them) and `rollback_safe_to` (the oldest version `/cg update rollback` may return to). Then `python3 ci/release_index.py check`, pull request, merge, run **Release list**.

| `severity` | Use for | Effect |
|---|---|---|
| `normal` | Features and ordinary fixes | One notice per release |
| `recommended` | Fixes most servers should have soon | One notice, marked recommended |
| `security` | A way around protection, or data exposed | Daily staff notice; `auto: security` prepares it |
| `critical` | Broken logins or lost data | Daily staff notice; `auto: security` prepares it |

The notice for a server covers every release it is missing, so a security release stays urgent after a normal one follows.

**Withdrawing a release:** add `"withdrawn": {"reason": {"en": "…", "de": "…", "es": "…"}, "use": "0.6.2"}` to it and run **Release list**. Its entry and JAR stay, so servers can name what they run.

**Betas:** version `X.Y.Z-beta.N` or `X.Y.Z-rc.N`, published on GitHub as a pre-release, `"channel": "beta"`. Only servers with `updates.channel: beta` are offered it.

**Testing against a local list:** two JVM properties point a development server at a release host on this machine: `-Dconnectionguard.updates.endpoint=http://127.0.0.1:PORT/` and, only together with it, `-Dconnectionguard.updates.trust-key=/path/to/test-key.pem`. Any other host is refused, and the console warns at every start while they are set. They cannot point a server at another machine: whoever can set JVM flags can replace the plugin file anyway.

**Changing the key:** the environment `release` holds the current private key, `release-key-next` the next one, whose public key is already pinned in `core/src/main/resources/connectionguard-release-keys.pem` and in the Intel Worker (`worker/index.js` in `connection-guard-intel`). GitHub never reveals a secret again, so the key does not move: point the workflow at `release-key-next`, then pin a new next key in both places with the following release.
