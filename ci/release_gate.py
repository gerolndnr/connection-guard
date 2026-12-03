#!/usr/bin/env python3
"""Fail closed before publication unless this exact artifact has clean runtime evidence."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import zipfile

from startup_smoke import RUNTIMES, FAILURES
from verify_artifact import verify
from verify_runtime_distribution import MANIFEST as LIBRARY_MANIFEST, verify as verify_distribution


class QualificationError(ValueError):
    pass


def require(condition, message):
    if not condition:
        raise QualificationError(message)


def evidence_file(root, relative, maximum):
    require(isinstance(relative, str), "Evidence path must be a relative path.")
    path = root / relative
    require(not Path(relative).is_absolute() and ".." not in Path(relative).parts,
            "Evidence must stay inside the operations workspace.")
    require(not path.is_symlink() and path.resolve().is_relative_to(root.resolve())
            and path.is_file() and path.stat().st_size <= maximum,
            "Evidence must be a bounded regular file inside the operations workspace.")
    return path


def validate_runtime_evidence(root, manifest):
    proofs = manifest.get("startup_evidence")
    require(isinstance(proofs, dict) and set(proofs) == {"paper", "velocity"},
            "Exact-JAR Paper and Velocity startup evidence is required before publication.")
    for platform, relative in proofs.items():
        path = evidence_file(root, relative, 16000)
        data = json.loads(path.read_text())
        require(data.get("schema") == 1 and data.get("kind") == "connection-guard-startup",
                "Unknown runtime qualification schema.")
        for key, expected in (("platform", platform), ("version", manifest["version"]),
                              ("artifact_sha256", manifest["sha256"]), ("source_commit", manifest["source_commit"]),
                              ("runtime", RUNTIMES[platform]["name"]), ("runtime_sha256", RUNTIMES[platform]["sha256"]),
                              ("other_plugins", []), ("telemetry_enabled", False)):
            require(data.get(key) == expected, "Runtime qualification mismatch: " + key)
        for key in ("plugin_enabled", "help_passed", "reload_passed", "shutdown_passed"):
            require(data.get(key) is True, "Runtime qualification did not pass: " + key)
        log = evidence_file(root, str(path.parent.relative_to(root) / "console.log"), 8000000)
        content = log.read_bytes()
        require(hashlib.sha256(content).hexdigest() == data.get("console_sha256"),
                "Runtime log differs from its recorded qualification hash.")
        text = content.decode("utf-8")
        require(all(marker in text for marker in ("Done (", "Only commands you may use are shown.", "Reloaded config.yml and the messages.")),
                "Runtime log does not show plugin startup, command execution and reload.")
        require(not any(marker in text for marker in FAILURES), "Runtime log contains a plugin/runtime error.")
    return sorted(proofs)


def qualify(root, checkout, artifact, manifest):
    require(re.fullmatch(r"[a-f0-9]{40}", manifest.get("source_commit", "")), "Invalid qualified source commit.")
    require(re.fullmatch(r"[a-f0-9]{64}", manifest.get("sha256", "")), "Invalid qualified artifact hash.")
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=checkout, text=True).strip()
    require(head == manifest["source_commit"], "Checkout differs from the qualified source commit.")
    require(not subprocess.check_output(["git", "status", "--porcelain"], cwd=checkout, text=True).strip(),
            "Release source checkout contains uncommitted changes.")
    require(hashlib.sha256(artifact.read_bytes()).hexdigest() == manifest["sha256"],
            "Artifact differs from the qualified release JAR.")
    packaging = verify(artifact, manifest["version"])
    platforms = validate_runtime_evidence(root, manifest)
    result = {"qualified": True, "version": manifest["version"], "sha256": packaging["sha256"],
              "source_commit": head, "startup_platforms": platforms,
              "all_platform_versions_tested": False}
    if release_number(manifest["version"]) >= BENCHMARK_FROM:
        validate_release_texts(checkout, manifest["version"])
        result["distribution"] = validate_distribution(artifact, manifest)
        result["benchmark"] = validate_benchmark(root, checkout, artifact, manifest)
    return result


# ---- From 0.7.0: release texts, thin distribution and the benchmarked release candidate (docs/RELEASING.md) ----

BENCHMARK_FROM = (0, 7, 0)
FAMILIES = ("functional", "detection", "failure", "redis", "performance")
# Between the benchmarked candidate and the release only files that never reach the JAR may change, plus the version
# line. Anything else is code the benchmark has not measured.
UNMEASURED = re.compile(r"[^/]+\.md|docs/.+|ci/.+|release-index/.+|build\.gradle\.kts")
DOWNLOAD = "https://github.com/gerolndnr/connection-guard/releases/download/{0}/connection-guard-{0}-libraries.jar"


def release_number(version):
    match = re.fullmatch(r"([0-9]+)\.([0-9]+)\.([0-9]+)", str(version))
    require(match is not None, "A release version is X.Y.Z.")
    return tuple(map(int, match.groups()))


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def jar_version(path):
    with zipfile.ZipFile(path) as jar:
        return json.loads(jar.read("velocity-plugin.json"))["version"]


def validate_release_texts(checkout, version):
    changelog = (checkout / "CHANGELOG.md").read_text()
    require(re.search(r"^## " + re.escape(version) + r" — [0-9]{4}-[0-9]{2}-[0-9]{2}$", changelog, re.MULTILINE),
            "CHANGELOG.md needs the dated section '## " + version + " — YYYY-MM-DD'.")
    require("releases/tag/" + version + ")" in (checkout / "README.md").read_text(),
            "README.md must name " + version + " as the current release.")


def validate_distribution(artifact, manifest):
    """The thin JAR and the libraries archive from the same build as the standalone JAR."""
    version, files = manifest["version"], manifest.get("distribution")
    require(isinstance(files, dict) and set(files) == {"thin", "libraries"},
            "The thin JAR and the libraries archive belong to the release: distribution.thin and .libraries.")
    paths = {}
    for kind in ("thin", "libraries"):
        path = artifact.parent / f"connection-guard-{version}-{kind}.jar"
        require(path.is_file() and not path.is_symlink() and sha256(path) == files[kind],
                f"The {kind} file differs from the qualified one.")
        paths[kind] = path
    verify_distribution(artifact, paths["thin"], paths["libraries"])
    return sorted(files)


def class_with_version(data, old, new):
    """The class file with `old` replaced by `new` in every constant-pool string, lengths rewritten; None if unreadable."""
    if data[:4] != b"\xca\xfe\xba\xbe":
        return None
    sizes = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
    count, position, index = int.from_bytes(data[8:10], "big"), 10, 1
    out = bytearray(data[:10])
    try:
        while index < count:
            tag = data[position]
            if tag == 1:
                length = int.from_bytes(data[position + 1:position + 3], "big")
                text = data[position + 3:position + 3 + length].replace(old, new)
                out += b"\x01" + len(text).to_bytes(2, "big") + text
                position += 3 + length
            elif tag in sizes:
                out += data[position:position + 1 + sizes[tag]]
                position += 1 + sizes[tag]
                index += 1 if tag in (5, 6) else 0
            else:
                return None
            index += 1
    except IndexError:
        return None
    return bytes(out + data[position:])


def same_build(candidate, release, candidate_version, version):
    """Every entry of the release JAR equals the candidate's except for the version (and, in a thin JAR, the
    download link that only a stable release has)."""
    old, new = candidate_version.encode(), version.encode()
    with zipfile.ZipFile(candidate) as before_jar, zipfile.ZipFile(release) as after_jar:
        require(before_jar.namelist() == after_jar.namelist(),
                "The release JAR does not have the same files as the benchmarked candidate.")
        for name in before_jar.namelist():
            before, after = before_jar.read(name), after_jar.read(name)
            if before == after:
                continue
            if name.endswith(".class"):
                expected = class_with_version(before, old, new)
            elif name == LIBRARY_MANIFEST:
                expected = before.replace(old, new).replace(b"url=\n", ("url=" + DOWNLOAD.format(version) + "\n").encode())
            else:
                expected = before.replace(old, new)
            require(expected == after, f"{name} differs from the benchmarked candidate beyond its version.")


def validate_candidate_source(checkout, candidate_commit, source_commit, candidate_version, version):
    def git(*args):
        return subprocess.run(["git", *args], cwd=checkout, capture_output=True, text=True, timeout=30)
    require(git("merge-base", "--is-ancestor", candidate_commit, source_commit).returncode == 0,
            "The release commit must follow the benchmarked release candidate's commit.")
    changed = git("diff", "--name-only", candidate_commit, source_commit)
    require(changed.returncode == 0, "Cannot compare the release with its candidate; fetch the full history.")
    names = [name for name in changed.stdout.splitlines() if name]
    unmeasured = sorted(name for name in names if not UNMEASURED.fullmatch(name))
    require(not unmeasured, "Changed after the benchmarked release candidate: " + ", ".join(unmeasured[:5])
            + ". Build and benchmark a new release candidate.")
    if "build.gradle.kts" in names:
        diff = git("diff", "-U0", candidate_commit, source_commit, "--", "build.gradle.kts").stdout
        lines = sorted(line for line in diff.splitlines() if line[:1] in "+-" and not line.startswith(("+++", "---")))
        require(lines == sorted(['+version = "' + version + '"', '-version = "' + candidate_version + '"']),
                "build.gradle.kts may change only the version after the benchmarked release candidate.")


def validate_benchmark(root, checkout, artifact, manifest):
    """The release candidate ran every benchmark family, the results were analysed against the last release, and
    the release JAR is that candidate with its final version number."""
    version = manifest["version"]
    audit = json.loads(evidence_file(root, manifest.get("benchmark"), 64000).read_text())
    require(audit.get("schema") == 1 and audit.get("kind") == "connection-guard-rc-benchmark",
            "Unknown benchmark audit schema.")
    require(audit.get("release") == version, "The benchmark audit belongs to another release.")
    candidate = audit.get("candidate") or {}
    require(re.fullmatch(re.escape(version) + r"-rc\.[0-9]+", str(candidate.get("version", ""))),
            "The benchmark must measure a release candidate of this version (" + version + "-rc.N).")
    require(re.fullmatch(r"[a-f0-9]{40}", str(candidate.get("commit", "")))
            and re.fullmatch(r"[a-f0-9]{64}", str(candidate.get("sha256", ""))), "Invalid candidate commit or hash.")
    baseline = str(audit.get("baseline", ""))
    require(re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", baseline) and release_number(baseline) < release_number(version),
            "The benchmark compares the candidate with the last release.")
    jar = evidence_file(root, candidate.get("artifact"), 64000000)
    require(sha256(jar) == candidate["sha256"] and jar_version(jar) == candidate["version"],
            "The candidate JAR differs from the one that was benchmarked.")
    commits = audit.get("bench_commits")
    require(isinstance(commits, list) and commits and all(re.fullmatch(r"[a-f0-9]{40}", str(c)) for c in commits),
            "The audit must name the benchmark commits that pinned the candidate.")

    families = audit.get("families")
    require(isinstance(families, dict) and set(FAMILIES) <= set(families),
            "The benchmark needs every family: " + ", ".join(FAMILIES) + ".")
    regressions = set()
    for name in FAMILIES:
        family = families[name]
        runs = family.get("runs") if isinstance(family, dict) else None
        require(isinstance(runs, list) and runs and all(re.fullmatch(r"[0-9]{6,}", str(run)) for run in runs),
                name + ": the benchmark runs are missing.")
        require(family.get("result") in ("pass", "regression"), name + ": the result was not analysed.")
        if family["result"] == "regression":
            regressions.add(name)
    detection = families["detection"]
    measured, before = detection.get("candidate") or {}, detection.get("baseline") or {}
    counts = ("positives", "blocked", "negatives", "refused")
    require(all(isinstance(measured.get(k), int) and isinstance(before.get(k), int) for k in counts),
            "detection: blocked and refused counts of the candidate and the baseline are missing.")
    require(detection.get("dataset") and measured["positives"] == before["positives"]
            and measured["negatives"] == before["negatives"],
            "detection: the candidate and the baseline must be measured on the same dataset.")
    if measured["blocked"] < before["blocked"] or measured["refused"] > before["refused"]:
        require("detection" in regressions,
                "detection: fewer blocked or more refused than the baseline is a regression that must be analysed.")
    performance = families["performance"]
    require(isinstance(performance.get("rounds"), int) and performance["rounds"] >= 3
            and {"paper", "velocity"} <= set(performance.get("platforms", [])),
            "performance: three rounds on Paper and Velocity are required.")
    accepted = {entry.get("family"): entry for entry in audit.get("regressions", []) if isinstance(entry, dict)}
    for name in sorted(regressions):
        entry = accepted.get(name, {})
        require(str(entry.get("finding", "")).strip() and str(entry.get("owner_accepted", "")).strip(),
                name + ": a regression needs its finding and the owner's acceptance.")

    report = evidence_file(root, audit.get("report"), 1000000).read_text()
    require(candidate["sha256"] in report and baseline in report and all(name in report for name in FAMILIES),
            "The analysis report must name the candidate's SHA-256, the baseline and every family.")
    require(audit.get("verdict") == "accept", "The benchmark analysis did not accept the release candidate.")
    same_build(jar, artifact, candidate["version"], version)
    validate_candidate_source(checkout, candidate["commit"], manifest["source_commit"], candidate["version"], version)
    return {"candidate": candidate["version"], "candidate_sha256": candidate["sha256"], "baseline": baseline,
            "bench_commits": commits, "regressions_accepted": sorted(regressions)}
