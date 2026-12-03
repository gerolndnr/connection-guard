#!/usr/bin/env python3
"""Regression checks: missing runtime classes and stale/failed runtime proof must fail."""
import copy
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
import warnings
import zipfile

from release_gate import (QualificationError, class_with_version, validate_benchmark, validate_distribution,
                          validate_release_texts, validate_runtime_evidence)
from startup_smoke import RUNTIMES
from verify_artifact import verify, PACKAGE

ROOT = Path(__file__).resolve().parents[1]


class RuntimeEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.manifest = {"version": "0.4.11", "sha256": "a" * 64, "source_commit": "b" * 40, "startup_evidence": {}}
        for platform in RUNTIMES:
            directory = self.root / platform
            directory.mkdir()
            log = b"Done (1s)!\nOnly commands you may use are shown.\nReloaded config.yml and the messages.\n"
            (directory / "console.log").write_bytes(log)
            result = {"schema": 1, "kind": "connection-guard-startup", "platform": platform,
                      "version": self.manifest["version"], "artifact_sha256": self.manifest["sha256"],
                      "source_commit": self.manifest["source_commit"], "runtime": RUNTIMES[platform]["name"],
                      "runtime_sha256": RUNTIMES[platform]["sha256"], "console_sha256": hashlib.sha256(log).hexdigest(),
                      "other_plugins": [], "telemetry_enabled": False, "plugin_enabled": True,
                      "help_passed": True, "reload_passed": True, "shutdown_passed": True}
            (directory / "result.json").write_text(json.dumps(result))
            self.manifest["startup_evidence"][platform] = platform + "/result.json"

    def tearDown(self):
        self.temp.cleanup()

    def test_matching_proof_passes(self):
        self.assertEqual(["paper", "velocity"], validate_runtime_evidence(self.root, self.manifest))

    def test_missing_platform_fails(self):
        del self.manifest["startup_evidence"]["paper"]
        with self.assertRaises(QualificationError):
            validate_runtime_evidence(self.root, self.manifest)

    def test_changed_artifact_or_source_fails(self):
        for key in ("sha256", "source_commit", "version"):
            manifest = copy.deepcopy(self.manifest)
            manifest[key] = "changed"
            with self.assertRaises(QualificationError):
                validate_runtime_evidence(self.root, manifest)

    def test_failed_runtime_and_wrong_runtime_fail(self):
        original = (self.root / "paper/result.json").read_text()
        for key, value in (("plugin_enabled", False), ("reload_passed", False), ("shutdown_passed", False),
                           ("runtime_sha256", "c" * 64), ("other_plugins", ["helper"]), ("schema", 2)):
            result = json.loads(original)
            result[key] = value
            (self.root / "paper/result.json").write_text(json.dumps(result))
            with self.assertRaises(QualificationError):
                validate_runtime_evidence(self.root, self.manifest)

    def test_tampered_log_fails(self):
        (self.root / "paper/console.log").write_text("different log")
        with self.assertRaises(QualificationError):
            validate_runtime_evidence(self.root, self.manifest)

    def test_error_in_hash_matching_log_fails(self):
        log = (self.root / "paper/console.log").read_bytes() + b"NoClassDefFoundError: org/bstats/MetricsBase\n"
        (self.root / "paper/console.log").write_bytes(log)
        result = json.loads((self.root / "paper/result.json").read_text())
        result["console_sha256"] = hashlib.sha256(log).hexdigest()
        (self.root / "paper/result.json").write_text(json.dumps(result))
        with self.assertRaises(QualificationError):
            validate_runtime_evidence(self.root, self.manifest)

    def test_path_escape_and_symlink_fail(self):
        for relative in ("../outside.json", "/tmp/outside.json"):
            self.manifest["startup_evidence"]["paper"] = relative
            with self.assertRaises(QualificationError):
                validate_runtime_evidence(self.root, self.manifest)
        (self.root / "alias.json").symlink_to(self.root / "paper/result.json")
        self.manifest["startup_evidence"]["paper"] = "alias.json"
        with self.assertRaises(QualificationError):
            validate_runtime_evidence(self.root, self.manifest)


class ArtifactRegressionTest(unittest.TestCase):
    def test_missing_or_duplicate_migration_yaml_fails_before_runtime(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        entry = PACKAGE.replace(".", "/") + "/libs/org/yaml/snakeyaml/constructor/SafeConstructor.class"
        self.assertIn(entry, resources)
        with tempfile.TemporaryDirectory() as directory:
            for mutation in ("missing", "duplicate"):
                broken = Path(directory) / "broken-migration.jar"
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    with zipfile.ZipFile(broken, "w") as output:
                        for name, data in resources.items():
                            if mutation != "missing" or name != entry: output.writestr(name, data)
                        if mutation == "duplicate": output.writestr(entry, resources[entry])
                with self.assertRaisesRegex(ValueError, "migration YAML"):
                    verify(broken, version)

    def test_missing_or_duplicate_general_failover_settings_fail_before_runtime(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        entry = PACKAGE.replace(".", "/") + "/core/config/VpnFailoverSettings.class"
        self.assertIn(entry, resources)
        with tempfile.TemporaryDirectory() as directory:
            for mutation in ("missing", "duplicate"):
                broken = Path(directory) / "broken-failover.jar"
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    with zipfile.ZipFile(broken, "w") as output:
                        for name, data in resources.items():
                            if mutation != "missing" or name != entry: output.writestr(name, data)
                        if mutation == "duplicate": output.writestr(entry, resources[entry])
                with self.assertRaisesRegex(ValueError, "failover"):
                    verify(broken, version)

    def test_missing_or_duplicate_vpn_coverage_types_fail_before_runtime(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        with tempfile.TemporaryDirectory() as directory:
            for coverage_type in ("UncheckedVpnAdmissions", "UncheckedVpnAdmissions$Snapshot"):
                entry = PACKAGE.replace(".", "/") + "/core/lookup/" + coverage_type + ".class"
                self.assertIn(entry, resources)
                for mutation in ("missing", "duplicate"):
                    broken = Path(directory) / "broken-coverage.jar"
                    with warnings.catch_warnings():
                        warnings.simplefilter("ignore", UserWarning)
                        with zipfile.ZipFile(broken, "w") as output:
                            for name, data in resources.items():
                                if mutation != "missing" or name != entry: output.writestr(name, data)
                            if mutation == "duplicate": output.writestr(entry, resources[entry])
                    with self.assertRaisesRegex(ValueError, "coverage"):
                        verify(broken, version)

    def test_missing_or_duplicate_policy_types_and_examples_fail_before_runtime(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        prefix = PACKAGE.replace(".", "/") + "/core/"
        selected = [prefix + name + ".class" for name in (
            "policy/ConnectionPolicy", "policy/ConnectionPolicy$Evaluation", "policy/PolicyJson",
            "policy/PolicyReplay", "policy/PolicyReplay$Snapshot", "policy/PolicyReplay$Case", "policy/PolicyReplay$Cases",
            "policy/PolicyShadow", "policy/PolicyShadow$Session", "policy/PolicyShadow$State", "policy/PolicyShadow$View",
            "policy/PolicyJournal", "policy/PolicyJournal$Revision", "policy/PolicyJournal$Operation",
            "policy/DecisionLeases", "policy/DecisionLeases$Lease", "rules/AccessRuleStore$State", "commands/PolicyCommands", "cloud/PluginErrorReports", "cloud/PluginErrorReports$Context", "cloud/PluginErrorReports$Pending", "cloud/PluginErrorReports$Report", "cloud/PluginErrorReports$Frame")]
        if tuple(map(int, version.removesuffix("-SNAPSHOT").split("."))) >= (0, 6, 1):
            selected.extend(prefix + "policy/" + name + ".class" for name in
                            ("PolicyObservationCapture", "PolicyObservationCapture$Session", "PolicyObservationCapture$View", "PolicyObservationCapture$State"))
        selected.append("policy/examples.json")
        with tempfile.TemporaryDirectory() as directory:
            for name in selected:
                self.assertIn(name, resources)
                for mutation in ("missing", "duplicate"):
                    broken = Path(directory) / "broken-policy.jar"
                    with warnings.catch_warnings():
                        warnings.simplefilter("ignore", UserWarning)
                        with zipfile.ZipFile(broken, "w") as output:
                            for entry, data in resources.items():
                                if mutation != "missing" or entry != name: output.writestr(entry, data)
                            if mutation == "duplicate": output.writestr(name, resources[name])
                    with self.assertRaisesRegex(ValueError, "policy|error report"):
                        verify(broken, version)

    def test_missing_duplicate_or_changed_api_profile_runtime_and_overlays_fail(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        if tuple(map(int, version.removesuffix("-SNAPSHOT").split("."))) < (0, 6, 1):
            return
        prefix = PACKAGE.replace(".", "/") + "/core/"
        entries = [prefix + name + ".class" for name in ("config/ApiLookupPolicy", "config/ApiLookupPolicy$Mode",
            "lookup/ApiLookupBudget", "lookup/ApiLookupBudget$View", "commands/ProfileCommands")]
        entries += ["profiles/" + name + ".yml" for name in ("local-only", "budgeted-api", "observe")]
        with tempfile.TemporaryDirectory() as directory:
            for entry in entries:
                self.assertIn(entry, resources)
                for mutation in ("missing", "duplicate"):
                    broken = Path(directory) / "broken-api-profile.jar"
                    with warnings.catch_warnings():
                        warnings.simplefilter("ignore", UserWarning)
                        with zipfile.ZipFile(broken, "w") as output:
                            for name, data in resources.items():
                                if mutation != "missing" or name != entry: output.writestr(name, data)
                            if mutation == "duplicate": output.writestr(entry, resources[entry])
                    with self.assertRaisesRegex(ValueError, "API profile|lookup profile"):
                        verify(broken, version)
                if entry.endswith(".yml"):
                    with zipfile.ZipFile(broken, "w") as output:
                        for name, data in resources.items(): output.writestr(name, b"changed: true\n" if name == entry else data)
                    with self.assertRaisesRegex(ValueError, "lookup profile"):
                        verify(broken, version)

    def test_changed_policy_examples_fail_source_binding(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        with tempfile.TemporaryDirectory() as directory:
            broken = Path(directory) / "changed-examples.jar"
            with zipfile.ZipFile(broken, "w") as output:
                for name, data in resources.items(): output.writestr(name, b'{"schema":1,"kind":"synthetic","cases":[]}' if name == "policy/examples.json" else data)
            with self.assertRaisesRegex(ValueError, "policy examples differ"):
                verify(broken, version)

    def test_missing_bundled_locale_fails_before_runtime(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        catalog = PACKAGE.replace(".", "/") + "/core/messages/MessageCatalog.class"
        self.assertIn(catalog, resources)
        with tempfile.TemporaryDirectory() as directory:
            for omitted in ("translation/de.yml", "translation/es.yml", "translation/catalog/en.properties",
                            "translation/catalog/de.properties", "translation/catalog/es.properties"):
                broken = Path(directory) / "missing-locale.jar"
                with zipfile.ZipFile(broken, "w") as output:
                    for name, data in resources.items():
                        if name != omitted:
                            output.writestr(name, data)
                with self.assertRaisesRegex(ValueError, "bundled message resource"):
                    verify(broken, version)

    def test_descriptor_that_is_not_valid_yaml_is_rejected(self):
        # Paper refuses the whole plugin ("Invalid plugin.yml") for an unquoted ": " in a command description.
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            resources = {name: jar.read(name) for name in jar.namelist()}
        with tempfile.TemporaryDirectory() as directory:
            for descriptor in ("plugin.yml", "bungee.yml"):
                broken = Path(directory) / "invalid-descriptor.jar"
                with zipfile.ZipFile(broken, "w") as output:
                    for name, data in resources.items():
                        if name == descriptor:
                            data += b"commands:\n  connectionguard:\n    description: Connection Guard. All commands: /cg help\n"
                        output.writestr(name, data)
                with self.assertRaisesRegex(ValueError, descriptor + " line"):
                    verify(broken, version)

    def test_optional_native_sdk_copies_are_rejected(self):
        artifacts = list((ROOT / "build/libs").glob("*-all.jar"))
        self.assertEqual(1, len(artifacts))
        artifact = artifacts[0]
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            harmless_class = jar.read(PACKAGE.replace(".", "/") + "/api/v1/ConnectionGuardApi.class")
        with tempfile.TemporaryDirectory() as directory:
            for name in ("org/geysermc/floodgate/api/FloodgateApi.class", "net/luckperms/api/LuckPerms.class",
                         "space/arim/libertybans/api/LibertyBans.class", "space/arim/omnibus/Omnibus.class",
                         "net/elytrium/limboapi/api/LimboFactory.class"):
                for prefix in ("", PACKAGE.replace(".", "/") + "/libs/"):
                    broken = Path(directory) / "duplicate-native-api.jar"
                    with zipfile.ZipFile(artifact) as source, zipfile.ZipFile(broken, "w") as target:
                        for entry in source.infolist(): target.writestr(entry, source.read(entry))
                        # Synthetic class bytes: no upstream SDK redistributed by the negative fixture.
                        target.writestr(prefix + name, harmless_class)
                    with self.assertRaisesRegex(ValueError, "Optional native SDK"):
                        verify(broken, version)

    def test_separate_agpl_addon_is_rejected(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with tempfile.TemporaryDirectory() as directory:
            broken = Path(directory) / "bundled-addon.jar"
            with zipfile.ZipFile(artifact) as source, zipfile.ZipFile(broken, "w") as target:
                version = json.loads(source.read("velocity-plugin.json"))["version"]
                for entry in source.infolist(): target.writestr(entry, source.read(entry))
                # Harmless locally authored bytes, no upstream SDK in this fixture.
                target.writestr(PACKAGE.replace(".", "/") + "/addons/libertybans/LibertyBansReader.class",
                                source.read(PACKAGE.replace(".", "/") + "/api/v1/ConnectionGuardApi.class"))
            with self.assertRaisesRegex(ValueError, "separately licensed"):
                verify(broken, version)

    def test_separate_challenge_addon_is_rejected(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with tempfile.TemporaryDirectory() as directory:
            broken = Path(directory) / "bundled-challenge-addon.jar"
            with zipfile.ZipFile(artifact) as source, zipfile.ZipFile(broken, "w") as target:
                version = json.loads(source.read("velocity-plugin.json"))["version"]
                for entry in source.infolist(): target.writestr(entry, source.read(entry))
                target.writestr(PACKAGE.replace(".", "/") + "/addons/limbo/VelocityChallengeAddon.class",
                                source.read(PACKAGE.replace(".", "/") + "/api/v1/ConnectionGuardApi.class"))
            with self.assertRaisesRegex(ValueError, "separately licensed"):
                verify(broken, version)

    def test_removed_or_duplicate_cloud_json_class_is_rejected(self):
        artifact = next((ROOT / "build/libs").glob("*-all.jar"))
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
            self.assertIn(PACKAGE.replace(".", "/") + "/core/cloud/CloudSync.class", jar.namelist())
        verify(artifact, version)
        with tempfile.TemporaryDirectory() as directory:
            for dependency in ("Gson", "JsonElement", "stream/JsonReader"):
                name = PACKAGE.replace(".", "/") + "/libs/com/google/gson/" + dependency + ".class"
                for duplicate in (False, True):
                    broken = Path(directory) / "broken-cloud-json.jar"
                    with zipfile.ZipFile(artifact) as source, zipfile.ZipFile(broken, "w") as target:
                        for entry in source.infolist():
                            if duplicate or entry.filename != name:
                                target.writestr(entry, source.read(entry))
                        if duplicate:
                            with warnings.catch_warnings():
                                warnings.simplefilter("ignore", UserWarning)
                                target.writestr(name, source.read(name))
                    with self.assertRaisesRegex(ValueError, "Cloud JSON runtime dependency"):
                        verify(broken, version)

    def test_removed_or_duplicate_bstats_class_is_rejected(self):
        artifacts = list((ROOT / "build/libs").glob("*-all.jar"))
        self.assertEqual(1, len(artifacts), "Build the combined JAR before running artifact regression tests.")
        artifact = artifacts[0]
        with zipfile.ZipFile(artifact) as jar:
            version = json.loads(jar.read("velocity-plugin.json"))["version"]
        verify(artifact, version)
        with tempfile.TemporaryDirectory() as directory:
            for dependency in ("MetricsBase", "json/JsonObjectBuilder", "velocity/Metrics", "velocity/Metrics$Factory"):
                name = PACKAGE.replace(".", "/") + "/libs/org/bstats/" + dependency + ".class"
                for duplicate in (False, True):
                    broken = Path(directory) / "broken.jar"
                    with zipfile.ZipFile(artifact) as source, zipfile.ZipFile(broken, "w") as target:
                        for entry in source.infolist():
                            if duplicate or entry.filename != name:
                                target.writestr(entry, source.read(entry))
                        if duplicate:
                            with warnings.catch_warnings():
                                warnings.simplefilter("ignore", UserWarning)
                                target.writestr(name, source.read(name))
                    with self.assertRaisesRegex(ValueError, "bStats runtime dependency"):
                        verify(broken, version)


def class_file(version):
    """A class file whose constant pool holds the version, after a long (two slots) so the walk must count right."""
    text = version.encode()
    pool = [b"\x01" + (7).to_bytes(2, "big") + b"Example", b"\x05" + (7).to_bytes(8, "big"),
            b"\x01" + len(text).to_bytes(2, "big") + text, b"\x08" + (4).to_bytes(2, "big")]
    return b"\xca\xfe\xba\xbe\x00\x00\x00\x34" + (6).to_bytes(2, "big") + b"".join(pool) + b"\x00\x21rest"


def plugin_jar(path, version, extra=b"same"):
    with zipfile.ZipFile(path, "w") as jar:
        jar.writestr("velocity-plugin.json", json.dumps({"id": "connectionguard", "version": version}))
        jar.writestr("plugin.yml", "name: ConnectionGuard\nversion: " + version + "\n")
        jar.writestr("com/example/BuildVersion.class", class_file(version))
        jar.writestr("com/example/Other.class", extra)
    return path


class ReleaseCandidateBenchmarkTest(unittest.TestCase):
    """From 0.7.0 a release is the benchmarked release candidate with its final version number, nothing else."""

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name) / "operations"
        self.checkout = Path(self.temp.name) / "source"
        self.root.mkdir()
        self.checkout.mkdir()
        self.git("init", "-q", "-b", "master")
        self.write_source("0.7.0-rc.1", "## 0.7.0 — unreleased\n")
        self.candidate_commit = self.commit("Release candidate 0.7.0-rc.1")
        self.write_source("0.7.0", "## 0.7.0 — 2026-12-10\n")
        self.release_commit = self.commit("Release 0.7.0")
        candidate = plugin_jar(self.root / "connection-guard-0.7.0-rc.1-all.jar", "0.7.0-rc.1")
        self.release = plugin_jar(Path(self.temp.name) / "connection-guard-0.7.0-all.jar", "0.7.0")
        self.audit = {
            "schema": 1, "kind": "connection-guard-rc-benchmark", "release": "0.7.0", "baseline": "0.6.2",
            "candidate": {"version": "0.7.0-rc.1", "commit": self.candidate_commit,
                          "sha256": hashlib.sha256(candidate.read_bytes()).hexdigest(),
                          "artifact": "connection-guard-0.7.0-rc.1-all.jar"},
            "bench_commits": ["c" * 40],
            "families": {
                "functional": {"runs": ["47000000001"], "result": "pass"},
                "detection": {"runs": ["47000000002"], "result": "pass", "dataset": "2026-12-08",
                              "candidate": {"positives": 382, "blocked": 376, "negatives": 310, "refused": 2},
                              "baseline": {"positives": 382, "blocked": 375, "negatives": 310, "refused": 2}},
                "failure": {"runs": ["47000000003"], "result": "pass"},
                "redis": {"runs": ["47000000004"], "result": "pass"},
                "performance": {"runs": ["47000000005", "47000000006"], "result": "pass", "rounds": 3,
                                "platforms": ["paper", "velocity"]},
            },
            "regressions": [], "report": "report.md", "verdict": "accept",
        }
        (self.root / "report.md").write_text("Candidate " + self.audit["candidate"]["sha256"] + " against 0.6.2: "
                                              + ", ".join(self.audit["families"]) + ". Limits: none here.\n")
        self.manifest = {"version": "0.7.0", "source_commit": self.release_commit, "benchmark": "audit.json"}

    def tearDown(self):
        self.temp.cleanup()

    def git(self, *args):
        return subprocess.run(["git", "-c", "user.name=test", "-c", "user.email=test@example.invalid", *args],
                              cwd=self.checkout, check=True, capture_output=True, text=True).stdout.strip()

    def write_source(self, version, changelog):
        (self.checkout / "build.gradle.kts").write_text('plugins { java }\n\nversion = "' + version + '"\n')
        (self.checkout / "CHANGELOG.md").write_text("# Changelog\n\n" + changelog)
        (self.checkout / "README.md").write_text(
            "**Release: [0.7.0](https://github.com/gerolndnr/connection-guard/releases/tag/0.7.0).**\n")
        (self.checkout / "core").mkdir(exist_ok=True)
        (self.checkout / "core/Guard.java").write_text("class Guard {}\n")

    def commit(self, message):
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)
        return self.git("rev-parse", "HEAD")

    def check(self):
        (self.root / "audit.json").write_text(json.dumps(self.audit))
        return validate_benchmark(self.root, self.checkout, self.release, self.manifest)

    def rejected(self, message=None):
        with self.assertRaises(QualificationError) as raised:
            self.check()
        if message:
            self.assertIn(message, str(raised.exception))

    def test_analysed_candidate_qualifies_its_release(self):
        result = self.check()
        self.assertEqual(("0.7.0-rc.1", "0.6.2", []), (result["candidate"], result["baseline"], result["regressions_accepted"]))
        validate_release_texts(self.checkout, "0.7.0")

    def test_every_family_must_have_run_and_been_analysed(self):
        for family in ("functional", "detection", "failure", "redis", "performance"):
            original = copy.deepcopy(self.audit)
            del self.audit["families"][family]
            self.rejected("every family")
            self.audit = copy.deepcopy(original)
            self.audit["families"][family]["runs"] = []
            self.rejected("runs are missing")
            self.audit = copy.deepcopy(original)
            self.audit["families"][family]["result"] = "unknown"
            self.rejected("not analysed")
            self.audit = original

    def test_a_regression_needs_the_owners_acceptance(self):
        self.audit["families"]["detection"]["candidate"]["refused"] = 3
        self.rejected("must be analysed")
        self.audit["families"]["detection"]["result"] = "regression"
        self.rejected("owner's acceptance")
        self.audit["regressions"] = [{"family": "detection", "finding": "One more refused residential address",
                                      "owner_accepted": "Gero, 2026-12-09: accepted for 0.7.0"}]
        self.assertEqual(["detection"], self.check()["regressions_accepted"])

    def test_detection_on_another_dataset_or_few_rounds_is_not_comparable(self):
        self.audit["families"]["detection"]["candidate"]["positives"] = 381
        self.rejected("same dataset")
        self.audit["families"]["detection"]["candidate"]["positives"] = 382
        self.audit["families"]["performance"]["rounds"] = 1
        self.rejected("three rounds")

    def test_not_accepted_or_not_a_release_candidate_fails(self):
        self.audit["verdict"] = "reject"
        self.rejected("did not accept")
        self.audit["verdict"] = "accept"
        self.audit["candidate"]["version"] = "0.7.0-SNAPSHOT"
        self.rejected("release candidate")
        self.audit["candidate"]["version"] = "0.7.0-rc.1"
        self.audit["baseline"] = "0.7.0"
        self.rejected("last release")

    def test_report_must_be_the_analysis_of_this_candidate(self):
        (self.root / "report.md").write_text("A report about something else.\n")
        self.rejected("analysis report")

    def test_other_candidate_jar_or_release_jar_fails(self):
        plugin_jar(self.root / "connection-guard-0.7.0-rc.1-all.jar", "0.7.0-rc.1", extra=b"rebuilt")
        self.rejected("differs from the one that was benchmarked")
        # Even analysed in full, a candidate that is not the release's build does not qualify it.
        self.audit["candidate"]["sha256"] = hashlib.sha256(
            (self.root / "connection-guard-0.7.0-rc.1-all.jar").read_bytes()).hexdigest()
        (self.root / "report.md").write_text(self.audit["candidate"]["sha256"] + " 0.6.2 " + " ".join(self.audit["families"]))
        self.rejected("Other.class differs")

    def test_code_changed_after_the_candidate_fails(self):
        (self.checkout / "core/Guard.java").write_text("class Guard { int changed; }\n")
        self.manifest["source_commit"] = self.commit("A fix after the benchmark")
        self.rejected("core/Guard.java")

    def test_documentation_after_the_candidate_is_fine_but_the_build_file_only_for_the_version(self):
        (self.checkout / "docs").mkdir()
        (self.checkout / "docs/RELEASING.md").write_text("Notes\n")
        self.manifest["source_commit"] = self.commit("Docs")
        self.check()
        (self.checkout / "build.gradle.kts").write_text('plugins { java }\n\nversion = "0.7.0"\nextra = 1\n')
        self.manifest["source_commit"] = self.commit("Build change")
        self.rejected("only the version")

    def test_constant_pool_rewrite_and_release_texts(self):
        self.assertEqual(class_file("0.7.0"), class_with_version(class_file("0.7.0-rc.1"), b"0.7.0-rc.1", b"0.7.0"))
        self.assertIsNone(class_with_version(b"not a class", b"a", b"b"))
        with self.assertRaises(QualificationError):
            validate_release_texts(self.checkout, "0.7.1")
        with self.assertRaises(QualificationError):
            validate_distribution(self.release, {"version": "0.7.0"})


if __name__ == "__main__":
    unittest.main()
