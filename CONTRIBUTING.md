# Building Connection Guard

Install JDK 8 and JDK 17. Run Gradle with JDK 17; the core, Spigot and BungeeCord modules compile with JDK 8, while Velocity compiles with JDK 17. The included wrapper selects Gradle 8.7 and verifies its distribution checksum.

```sh
./gradlew --no-daemon --console=plain -Dorg.gradle.java.installations.auto-download=false clean check shadowJar
python3 ci/verify_artifact.py
```

The combined plugin is written to `build/libs/connection-guard-<version>-all.jar`. The verifier checks the three platform descriptors and entrypoints, their versions, the modules' class-file versions, the bundled and relocated HTTP dependencies, and the absence of bundled server APIs. These checks do not establish server compatibility or provider accuracy. `check` includes core tests for provider response parsing, local loopback HTTP requests, VPN vote thresholds, geo/VPN cache reuse, provider outage/recovery and cache initialization readiness. Tests do not contact external provider APIs or start a Minecraft server. Run only these tests with `./gradlew :core:test`.

Dependencies use Maven Central, the existing Spigot and Paper repositories, Mojang's official library repository for Brigadier, and AlessioDP's repository for Libby. BungeeCord uses the published Java-8-compatible `1.20-R0.2` API instead of the unavailable `1.19-R0.1-SNAPSHOT`. The Spigot module retains its `1.8.8` API and selects the same published BungeeCord chat API to replace Spigot's unavailable transitive `1.8-SNAPSHOT`; its ChatColor usage is limited to legacy methods.

The `Build` GitHub Actions workflow runs on pull requests, pushes to `master`, and manual dispatch. It uses a standard Ubuntu runner, read-only repository permissions and pinned actions. It verifies the wrapper before running it, rebuilds the archive to compare SHA-256 checksums, and uploads the checked JAR and its checksum for seven days. Archive entries use a stable order and fixed timestamps. CI artifacts are development builds, identified by their source commit; they are not published stable releases, even when their embedded version matches an existing release.

Before publishing a release, align the Gradle project version and Velocity's `@Plugin` version, run the build and artifact verifier, complete the appropriate server/proxy runtime checks, review changes and document compatibility and upgrade notes. Publishing to GitHub or a plugin directory is a separate step.

## Thin distribution

`./gradlew thinJar` (also run by `assemble`) builds the standalone `*-all.jar`, the `*-thin.jar`, and the matching `*-libraries.jar` in `build/libs/`. The thin plugin loads the separate archive before enabling protection. Install only one plugin JAR. To preinstall the archive, place the unmodified `*-libraries.jar` in `plugins/ConnectionGuard/runtime/` on Paper, Spigot or BungeeCord, or `plugins/connection-guard/runtime/` on Velocity. The archive is checked against the SHA-256 embedded in the plugin, including on subsequent starts. Snapshot builds use this preinstalled archive.

For a stable thin release, attach both files from the same build to the GitHub release whose tag is exactly the plugin version (no `v` prefix). Publish the `*-libraries.jar` before offering the thin plugin: a first start without it downloads it from that release over HTTPS. Without a valid local archive and a successful download, Connection Guard cannot enable: the console then names the cause (for example "github.com could not be reached"), the file and folder to put it in, its download link and the standalone JAR as the alternative, in the server's `message-language` and without a stack trace. Only the running version's archive is kept: archives of other versions and abandoned partial downloads are deleted at start, and the standalone JAR removes the thin build's archives. The standalone JAR includes the same libraries and does not use this download. Optional database drivers still load independently when selected.

`/cg update install` prepares the standalone JAR from the signed release list, also on a thin installation ([Updates](docs/UPDATES.md)).

See [VPN provider failures and caching](docs/PROVIDER_FAILURES.md) for incomplete verdicts, provider recovery and clearing entries created by older versions.

## Releases

Every stable release is a benchmarked release candidate with its final version number: [Releasing](docs/RELEASING.md) lists the steps in order, and `ci/release_gate.py` refuses a release that skips one it can check.
