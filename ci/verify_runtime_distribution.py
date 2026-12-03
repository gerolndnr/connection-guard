#!/usr/bin/env python3
"""Verify the two thin-distribution archives against the standalone build."""
import argparse
import base64
import hashlib
import json
import re
from pathlib import Path
import zipfile

from verify_artifact import PACKAGE, require

MANIFEST = "META-INF/connection-guard/runtime-libraries.properties"
PLUGIN = PACKAGE.replace(".", "/") + "/"
LIBS = PLUGIN + "libs/"
IGNORED = {"META-INF/MANIFEST.MF", MANIFEST}


def entries(jar):
    names = [entry.filename for entry in jar.infolist() if not entry.is_dir()]
    require(len(set(names)) == len(names), "Duplicate file in runtime distribution.")
    return set(names) - IGNORED


def verify(full_path, thin_path, pack_path):
    with zipfile.ZipFile(full_path) as full, zipfile.ZipFile(thin_path) as thin, zipfile.ZipFile(pack_path) as pack:
        version = json.loads(full.read("velocity-plugin.json"))["version"]
        require(MANIFEST not in full.namelist() and MANIFEST not in pack.namelist(),
                "Only the thin plugin may carry a library download manifest.")
        manifest = dict(line.split("=", 1) for line in thin.read(MANIFEST).decode().splitlines())
        payload = pack_path.read_bytes()
        url = "" if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version) else (
            f"https://github.com/gerolndnr/connection-guard/releases/download/{version}/{pack_path.name}"
        )
        require(manifest == {"file": f"connection-guard-{version}-libraries.jar", "size": str(len(payload)),
                             "sha256": base64.b64encode(hashlib.sha256(payload).digest()).decode(), "url": url}
                and manifest["file"] == pack_path.name, "Library manifest does not match the corresponding archive.")
        full_files, thin_files, pack_files = map(entries, (full, thin, pack))
        require(thin_files | pack_files == full_files, "Split archives do not reconstruct the standalone build.")
        require(all(name.startswith("META-INF/connection-guard/") for name in thin_files & pack_files),
                "The plugin and library pack must not duplicate runtime files.")
        for jar, files in ((thin, thin_files), (pack, pack_files)):
            for name in files:
                require(jar.read(name) == full.read(name), f"Split archive changed {name}.")
        require(not any(name.startswith(LIBS) for name in thin_files), "Thin plugin still bundles relocated libraries.")
        require(all(not name.endswith(".class") or name.startswith((PLUGIN, "net/byteflux/libby/"))
                    for name in thin_files), "Thin plugin bundles a dependency other than its Libby loader.")
        require(all(not name.endswith(".class") or name.startswith((
            LIBS, "com/google/errorprone/annotations/", "org/intellij/lang/annotations/", "META-INF/versions/"
        )) for name in pack_files), "The libraries archive contains a plugin or bootstrap class.")
        for name in ("okhttp3/OkHttpClient.class", "okio/Buffer.class", "kotlin/jvm/internal/Intrinsics.class",
                     "com/google/gson/Gson.class", "org/yaml/snakeyaml/Yaml.class",
                     "dev/dejvokep/boostedyaml/YamlDocument.class", "org/bstats/MetricsBase.class",
                     "org/bstats/velocity/Metrics$Factory.class", "org/bstats/bungeecord/Metrics.class"):
            require(LIBS + name in pack_files, f"Missing runtime library: {name}.")
        for name in ("plugin.yml", "bungee.yml", "velocity-plugin.json", "net/byteflux/libby/LibraryManager.class",
                     PLUGIN + "core/bootstrap/RuntimeLibraries.class"):
            require(name in thin_files, f"Missing thin plugin bootstrap file: {name}.")
    return {"version": version, "standalone_bytes": full_path.stat().st_size,
            "thin_bytes": thin_path.stat().st_size, "libraries_bytes": len(payload),
            "libraries_sha256": hashlib.sha256(payload).hexdigest(), "verified": True}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("standalone", type=Path)
    parser.add_argument("thin", type=Path)
    parser.add_argument("libraries", type=Path)
    args = parser.parse_args()
    print(json.dumps(verify(args.standalone, args.thin, args.libraries), indent=2))
