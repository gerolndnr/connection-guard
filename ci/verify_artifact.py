#!/usr/bin/env python3
"""Verify packaging and bytecode of the combined plugin; does not start a server."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import sys
import zipfile


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.github.gerolndnr.connectionguard"
ENTRYPOINTS = {
    "spigot": PACKAGE + ".spigot.ConnectionGuardSpigotPlugin",
    "bungee": PACKAGE + ".bungee.ConnectionGuardBungeePlugin",
    "velocity": PACKAGE + ".velocity.ConnectionGuardVelocityPlugin",
}
MAJORS = {"core": 52, "spigot": 52, "bungee": 52, "velocity": 61}


def release_number(version):
    """MAJOR.MINOR.PATCH of a release, pre-release (-beta.N, -rc.N) or development (-SNAPSHOT) version."""
    return tuple(map(int, re.match(r"[0-9]+\.[0-9]+\.[0-9]+", version).group().split(".")))

def require(condition, message):
    if not condition:
        raise ValueError(message)


def yaml_scalar(text, field):
    match = re.search(r"^" + re.escape(field) + r":\s*([^\r\n]+)$", text, re.MULTILINE)
    require(match is not None, f"Missing YAML field: {field}")
    return match.group(1).strip().strip("'\"")


def require_loadable_descriptor(text, descriptor):
    """Paper/Spigot/BungeeCord refuse the whole plugin when its descriptor is not valid YAML."""
    for number, line in enumerate(text.splitlines(), 1):
        # A plain (unquoted) value must not contain ": " (YAML: "mapping values are not allowed here").
        match = re.match(r"^\s*(?:- )?[A-Za-z0-9_.-]+:\s+(.+)$", line)
        value = match.group(1).split(" #")[0] if match else ""
        require(not value or value[0] in "'\"|>[{&*!" or ": " not in value,
                f"{descriptor} line {number}: quote the value, an unquoted ': ' makes the descriptor invalid YAML")
    try:
        import yaml
    except ImportError:
        return
    try:
        require(isinstance(yaml.safe_load(text), dict), f"{descriptor} is not a YAML mapping")
    except yaml.YAMLError as invalid:
        raise ValueError(f"{descriptor} is not valid YAML: {invalid}") from None


def verify(artifact, version):
    with zipfile.ZipFile(artifact) as jar:
        names = jar.namelist()
        require(jar.testzip() is None, "The JAR contains a corrupt ZIP entry.")
        for name in ("plugin.yml", "bungee.yml", "velocity-plugin.json", "config.yml", "translation/en.yml"):
            require(name in names and jar.read(name).strip(), f"Missing or empty resource: {name}")
            require(names.count(name) == 1, f"Duplicate plugin resource: {name}")
        if PACKAGE.replace(".", "/") + "/core/messages/MessageCatalog.class" in names:
            for locale in ("en", "de", "es"):
                for name in ("translation/" + locale + ".yml", "translation/catalog/" + locale + ".properties"):
                    require(names.count(name) == 1 and 0 < len(jar.read(name)) <= 65536,
                            f"Missing, duplicate or oversized bundled message resource: {name}")
                    jar.read(name).decode("utf-8")
        for platform, main in ENTRYPOINTS.items():
            require(main.replace(".", "/") + ".class" in names, f"Missing {platform} entrypoint: {main}")
        for descriptor, platform in (("plugin.yml", "spigot"), ("bungee.yml", "bungee")):
            text = jar.read(descriptor).decode("utf-8")
            require_loadable_descriptor(text, descriptor)
            require(yaml_scalar(text, "version") == version, f"Wrong or unexpanded version in {descriptor}")
            require(yaml_scalar(text, "main") == ENTRYPOINTS[platform], f"Wrong entrypoint in {descriptor}")
        velocity = json.loads(jar.read("velocity-plugin.json"))
        require(velocity.get("id") == "connection-guard", "Wrong Velocity plugin ID.")
        require(velocity.get("main") == ENTRYPOINTS["velocity"], "Wrong Velocity entrypoint.")
        require(velocity.get("version") == version, "Velocity version differs from the Gradle project version.")
        if release_number(version) >= (0, 5, 2):
            for shared_type in ("ProxyCheckClient", "ProxyCheckClient$Flight"):
                entry = PACKAGE.replace(".", "/") + "/core/http/" + shared_type + ".class"
                require(names.count(entry) == 1, "Missing or duplicate shared ProxyCheck response runtime type.")
            failover_type = PACKAGE.replace(".", "/") + "/core/config/VpnFailoverSettings.class"
            require(names.count(failover_type) == 1, "Missing or duplicate general failover settings runtime type.")
            for coverage_type in ("UncheckedVpnAdmissions", "UncheckedVpnAdmissions$Snapshot"):
                entry = PACKAGE.replace(".", "/") + "/core/lookup/" + coverage_type + ".class"
                require(names.count(entry) == 1, "Missing or duplicate VPN coverage runtime type.")
            for policy_type in ("policy/ConnectionPolicy", "policy/ConnectionPolicy$Evaluation", "policy/PolicyJson",
                                "policy/PolicyReplay", "policy/PolicyReplay$Snapshot", "policy/PolicyReplay$Case", "policy/PolicyReplay$Cases",
                                "policy/PolicyShadow", "policy/PolicyShadow$Session", "policy/PolicyShadow$State", "policy/PolicyShadow$View",
                                "policy/PolicyJournal", "policy/PolicyJournal$Revision", "policy/PolicyJournal$Operation",
                                "policy/DecisionLeases", "policy/DecisionLeases$Lease", "rules/AccessRuleStore$State",
                                "commands/PolicyCommands", "cloud/PluginErrorReports", "cloud/PluginErrorReports$Context", "cloud/PluginErrorReports$Pending", "cloud/PluginErrorReports$Report", "cloud/PluginErrorReports$Frame"):
                entry = PACKAGE.replace(".", "/") + "/core/" + policy_type + ".class"
                label = "error report" if policy_type.startswith("cloud/") else "policy"
                require(names.count(entry) == 1, f"Missing or duplicate {label} runtime type: {policy_type}")
            require(names.count("policy/examples.json") == 1 and len(jar.read("policy/examples.json")) <= 262144,
                    "Missing, duplicate or oversized policy examples.")
            require(jar.read("policy/examples.json") == (ROOT / "core/src/main/resources/policy/examples.json").read_bytes(),
                    "Bundled policy examples differ from the checked source.")

        if release_number(version) >= (0, 6, 1):
            for api_type in ("config/ApiLookupPolicy", "config/ApiLookupPolicy$Mode", "lookup/ApiLookupBudget", "lookup/ApiLookupBudget$View", "commands/ProfileCommands"):
                entry = PACKAGE.replace(".", "/") + "/core/" + api_type + ".class"
                require(names.count(entry) == 1, f"Missing or duplicate API profile type: {api_type}")
            for profile in ("local-only", "budgeted-api", "observe"):
                entry = "profiles/" + profile + ".yml"
                require(names.count(entry) == 1 and jar.read(entry) == (ROOT / "core/src/main/resources" / entry).read_bytes(),
                        f"Missing, duplicate or changed lookup profile: {profile}")
            for capture_type in ("PolicyObservationCapture", "PolicyObservationCapture$Session", "PolicyObservationCapture$View", "PolicyObservationCapture$State"):
                entry = PACKAGE.replace(".", "/") + "/core/policy/" + capture_type + ".class"
                require(names.count(entry) == 1, f"Missing or duplicate policy observation type: {capture_type}")

        counts = {}
        expected_modules = dict(MAJORS)
        if re.search(r"^integrations:\s*$", jar.read("config.yml").decode("utf-8"), re.MULTILINE):
            expected_modules["api"] = 52
            for api_type in ("ConnectionGuardApi", "DetectionProvider", "DetectionObservation", "DetectionMetadata", "ProviderDescriptor", "ProviderRegistration"):
                entry = PACKAGE.replace(".", "/") + "/api/v1/" + api_type + ".class"
                require(names.count(entry) == 1, f"Missing or duplicate versioned API type: {api_type}")
        for module, expected_major in expected_modules.items():
            prefix = PACKAGE.replace(".", "/") + "/" + module + "/"
            classes = [name for name in names if name.startswith(prefix) and name.endswith(".class")]
            require(classes, f"No classes found for module: {module}")
            for name in classes:
                header = jar.read(name)[:8]
                require(len(header) == 8 and header[:4] == b"\xca\xfe\xba\xbe", f"Invalid class file: {name}")
                minor, major = struct.unpack(">HH", header[4:8])
                require(major == expected_major and minor == 0,
                        f"Unexpected bytecode in {name}: {major}.{minor}, expected {expected_major}.0")
            counts[module] = {"classes": len(classes), "class_major": expected_major}
        for prefix in ("org/bukkit/", "net/md_5/bungee/", "com/velocitypowered/api/"):
            require(not any(name.startswith(prefix) and name.endswith(".class") for name in names),
                    f"Server-provided API was bundled into the plugin: {prefix}")
        library_prefix = PACKAGE.replace(".", "/") + "/libs/"
        for sdk in ("org/geysermc/floodgate/", "net/luckperms/", "space/arim/libertybans/", "space/arim/omnibus/", "net/elytrium/limboapi/",
                    "litebans/", "me/leoko/advancedban/", "me/confuser/banmanager/"):
            for prefix in (sdk, library_prefix + sdk):
                require(not any(name.startswith(prefix) and name.endswith(".class") for name in names),
                        f"Optional native SDK must be provided by its installed plugin: {prefix}")
        for addon in ("libertybans", "limbo"):
            require(not any("/addons/" + addon + "/" in name and name.endswith(".class") for name in names),
                    "The separately licensed optional addon must not enter the combined plugin.")
        if PACKAGE.replace(".", "/") + "/core/cloud/CloudSync.class" in names:
            for dependency in ("Gson", "GsonBuilder", "JsonElement", "JsonObject", "JsonArray", "JsonPrimitive", "JsonNull",
                               "JsonParser", "internal/LinkedTreeMap", "reflect/TypeToken", "stream/JsonReader", "stream/JsonWriter"):
                entry = library_prefix + "com/google/gson/" + dependency + ".class"
                require(names.count(entry) == 1, f"Missing or duplicate Cloud JSON runtime dependency: {dependency}")
            require(not any(name.startswith("com/google/gson/") and name.endswith(".class") for name in names),
                    "Cloud JSON runtime dependency was not relocated.")
        if PACKAGE.replace(".", "/") + "/core/migration/CompetitorMigration.class" in names:
            for dependency in ("Yaml", "LoaderOptions", "DumperOptions", "constructor/SafeConstructor", "nodes/MappingNode"):
                entry = library_prefix + "org/yaml/snakeyaml/" + dependency + ".class"
                require(names.count(entry) == 1, f"Missing or duplicate migration YAML dependency: {dependency}")
            require(not any(name.startswith("org/yaml/snakeyaml/") and name.endswith(".class") for name in names),
                    "Migration YAML dependency was not relocated.")
        for dependency in ("org/bstats/MetricsBase.class", "org/bstats/json/JsonObjectBuilder.class",
                           "org/bstats/velocity/Metrics.class", "org/bstats/velocity/Metrics$Factory.class"):
            require(names.count(library_prefix + dependency) == 1,
                    f"Missing or duplicate bStats runtime dependency: {dependency}")
        require(not any(name.startswith("org/bstats/") and name.endswith(".class") for name in names),
                "bStats runtime dependency was not relocated.")
        if release_number(version) >= (0,6,1):
            for dependency in ("YamlDocument", "settings/general/GeneralSettings", "libs/org/snakeyaml/engine/v2/api/Load"):
                entry=library_prefix+"dev/dejvokep/boostedyaml/"+dependency+".class"
                require(names.count(entry)==1, "Missing or duplicate bundled Velocity YAML dependency: "+dependency)
            require(not any(name.startswith("dev/dejvokep/boostedyaml/") and name.endswith(".class") for name in names), "Velocity YAML was not relocated.")
        for notice in ("Apache-2.0.txt", "THIRD-PARTY-NOTICES.txt", "bStats-MIT.txt"):
            require("META-INF/connection-guard/" + notice in names, f"Missing HTTP dependency notice: {notice}")
        for dependency in ("okhttp3/OkHttpClient.class", "okio/Buffer.class", "kotlin/jvm/internal/Intrinsics.class"):
            require(library_prefix + dependency in names, f"Missing bundled HTTP dependency: {dependency}")
        for prefix in ("okhttp3/", "okio/", "kotlin/"):
            require(not any(name.startswith(prefix) and name.endswith(".class") for name in names),
                    f"HTTP dependency was not relocated: {prefix}")
    return {"artifact": str(artifact), "version": version, "sha256": hashlib.sha256(artifact.read_bytes()).hexdigest(),
            "modules": counts, "packaging_verified": True, "server_runtime_tested": False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artifact", type=Path, nargs="?")
    arguments = parser.parse_args()
    match = re.search(r'^version\s*=\s*"([^"\n]+)"', (ROOT / "build.gradle.kts").read_text(), re.MULTILINE)
    require(match is not None, "Cannot determine Gradle project version.")
    artifact = arguments.artifact
    if artifact is None:
        artifacts = list((ROOT / "build" / "libs").glob("*-all.jar"))
        require(len(artifacts) == 1, f"Expected exactly one combined plugin JAR, found {len(artifacts)}.")
        artifact = artifacts[0]
    print(json.dumps(verify(artifact, match.group(1)), indent=2))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, zipfile.BadZipFile, KeyError, UnicodeError) as error:
        print(f"Artifact verification failed: {error}", file=sys.stderr)
        sys.exit(1)
