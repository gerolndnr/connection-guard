#!/usr/bin/env python3
"""Exercise the actual thin JAR's Java 8 library loader against a local HTTPS origin."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import os
import ssl
import subprocess
import tempfile
import threading
import time
import zipfile

from verify_runtime_distribution import MANIFEST


class Origin(BaseHTTPRequestHandler):
    def do_GET(self):
        self.server.requests[self.path] += 1
        payload = self.server.payload
        if self.path == "/stall":
            time.sleep(7)  # longer than the loader's 5 second read timeout
            return
        if self.path in ("/asset", "/loop", "/downgrade"):
            self.send_response(302)
            self.send_header("Location", {"/asset": "/pack", "/loop": "/loop",
                                          "/downgrade": "http://127.0.0.1:1/pack"}[self.path])
            self.end_headers()
            return
        if self.path in ("/pack", "/corrupt", "/truncated", "/oversize"):
            self.send_response(200)
            if self.path != "/oversize":
                self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            if self.path == "/corrupt":
                payload = bytes([payload[0] ^ 1]) + payload[1:]
            elif self.path == "/truncated":
                payload = payload[:16384]
            elif self.path == "/oversize":
                payload += b"\x00"
            self.wfile.write(payload)
            return
        self.send_error(503)

    def log_message(self, *args):
        pass


def with_origin(thin, output, url):
    with zipfile.ZipFile(thin) as original, zipfile.ZipFile(output, "w") as fixture:
        for entry in original.infolist():
            data = original.read(entry)
            if entry.filename == MANIFEST:
                lines = data.decode().splitlines()
                data = ("\n".join("url=" + url if line.startswith("url=") else line for line in lines) + "\n").encode()
            fixture.writestr(entry, data)


def run_tests(java, standalone, thin, pack, work, origin):
    fixture_source = Path(__file__).with_name("fixtures") / "runtime-libraries/RuntimeLibraryFixture.java"
    subprocess.run([java.with_name("javac"), "-cp", thin, "-d", work, fixture_source], check=True, timeout=25)
    origin_url = f"https://127.0.0.1:{origin.server_port}"
    payload = pack.read_bytes()
    version = pack.name[len("connection-guard-"):-len("-libraries.jar")]
    passed = []

    def start(jar, directory, trusted=True):
        trust = ["-Djavax.net.ssl.trustStore=" + str(work / "trust.jks"), "-Djavax.net.ssl.trustStorePassword=fixture",
                 "-Djavax.net.ssl.trustStoreType=JKS"] if trusted else []
        return subprocess.run([java, *trust, "-cp", os.pathsep.join(map(str, (jar, work))), "RuntimeLibraryFixture", directory],
                              capture_output=True, text=True, timeout=30, cwd=work)

    def success(jar, directory, expected):
        result = start(jar, directory)
        assert result.returncode == 0 and result.stdout.strip() == str(expected), result.stderr

    def failed(jar, name, cause, trusted=True, language=None):
        """The operator gets the aligned block and nothing else: no Java exception, no stack trace."""
        directory = work / name
        if language:
            directory.mkdir(parents=True)
            (directory / "config.yml").write_text(f"message-language: '{language}' # en, de, es\n")
        result = start(jar, directory, trusted)
        lines = result.stderr.splitlines()
        assert result.returncode == 2 and not result.stdout, (result.stdout, result.stderr)
        assert "Exception" not in result.stderr and "\tat " not in result.stderr, result.stderr
        assert lines[0].startswith("Connection Guard " + version + " ") and lines[2].startswith("  "), result.stderr
        assert cause in lines[2], (cause, result.stderr)
        assert not list(directory.rglob("*.part")) and not list(directory.rglob("*.jar"))
        passed.append(name)
        return lines

    success(standalone, work / "standalone", "bundled")
    assert not (work / "standalone").exists() and not origin.requests
    passed.append("standalone_no_download")

    candidate = work / "fixture-thin.jar"
    with_origin(thin, candidate, origin_url + "/asset")
    directory = work / "download"
    cache = directory / "runtime" / pack.name
    success(candidate, directory, cache)
    assert cache.read_bytes() == payload and dict(origin.requests) == {"/asset": 1, "/pack": 1}
    passed.append("cold_https_with_redirect")
    success(candidate, directory, cache)
    assert dict(origin.requests) == {"/asset": 1, "/pack": 1}
    passed.append("verified_cache_no_request")
    cache.write_bytes(payload[:-1] + bytes([payload[-1] ^ 1]))
    success(candidate, directory, cache)
    assert cache.read_bytes() == payload and dict(origin.requests) == {"/asset": 2, "/pack": 2}
    assert not list(directory.rglob("*.part"))
    passed.append("corrupt_cache_replaced")

    shared = work / "simultaneous"
    shared_archive = shared / "runtime" / pack.name
    with ThreadPoolExecutor(max_workers=2) as workers:
        checks = [workers.submit(success, candidate, shared, shared_archive) for _ in range(2)]
        for check in checks:
            check.result()
    assert shared_archive.read_bytes() == payload and not list(shared.rglob("*.part"))
    passed.append("concurrent_start_keeps_verified_archive")

    mismatch = "The download did not match the size and SHA-256 in this JAR, so it was not used"
    for route, cause in (("corrupt", mismatch), ("truncated", mismatch), ("oversize", mismatch),
                         ("unavailable", "127.0.0.1 answered with HTTP 503"),
                         ("downgrade", "A redirect left HTTPS"), ("loop", "127.0.0.1 redirected too many times"),
                         ("stall", "127.0.0.1 did not answer within 5 seconds")):
        with_origin(thin, candidate, origin_url + "/" + route)
        lines = failed(candidate, route, "  Cause   " + cause)
    assert origin.requests["/loop"] == 4

    # The whole block, as the console shows it: the folder relative to the server directory, the link on its own row.
    with_origin(thin, candidate, origin_url + "/unavailable")
    lines = failed(candidate, "layout", "HTTP 503")
    assert lines == [
        f"Connection Guard {version} did not start: it could not load its library file.",
        "Logins are not checked until this is fixed.",
        "  Cause   127.0.0.1 answered with HTTP 503",
        f"  Fix     Download {pack.name} into layout/runtime/ and restart:",
        f"          {origin_url}/unavailable",
        f"  Or      Use connection-guard-{version}-all.jar instead: it contains the libraries and needs no download.",
    ], lines
    lines = failed(candidate, "german", "  Ursache   127.0.0.1 hat mit HTTP 503 geantwortet", language="de")
    assert lines[0] == f"Connection Guard {version} wurde nicht gestartet: Die Bibliotheksdatei konnte nicht geladen werden.", lines
    assert lines[3].startswith("  Lösung    Lade ") and lines[5].startswith("  Oder      Nutze stattdessen "), lines

    with_origin(thin, candidate, "https://127.0.0.1:1/pack")
    failed(candidate, "unreachable", "  Cause   127.0.0.1 could not be reached")
    with_origin(thin, candidate, origin_url + "/pack")
    failed(candidate, "untrusted_certificate", "  Cause   The secure connection to 127.0.0.1 failed", trusted=False)

    with_origin(thin, candidate, "")
    lines = failed(candidate, "missing_offline_pack", "  Cause   Development builds do not download the library file")
    assert lines[3] == f"  Fix     Put {pack.name} from the same build into missing_offline_pack/runtime/, then restart.", lines
    success(candidate, directory, cache)
    passed.append("offline_install")

    # Only the running version's archive stays: older archives and abandoned partial downloads go, the operator's
    # own files and a download another start is still writing stay.
    runtime = cache.parent
    old, stale, fresh, own = (runtime / "connection-guard-0.6.9-libraries.jar", runtime / "libraries-1.part",
                              runtime / "libraries-2.part", runtime / "notes.txt")
    for leftover in (old, stale, fresh, own):
        leftover.write_bytes(b"x")
    hour_ago = time.time() - 3600
    os.utime(stale, (hour_ago, hour_ago))
    success(candidate, directory, cache)
    assert sorted(path.name for path in runtime.iterdir()) == sorted([cache.name, fresh.name, own.name])
    passed.append("old_archives_removed")

    # Back on the standalone JAR, the thin build's archives are no longer used and the empty folder goes as well.
    fresh.unlink(); own.unlink()
    success(standalone, directory, "bundled")
    assert not runtime.exists() and directory.exists()
    passed.append("standalone_removes_thin_archives")
    return passed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", type=Path, required=True)
    parser.add_argument("--standalone", type=Path, required=True)
    parser.add_argument("--thin", type=Path, required=True)
    parser.add_argument("--libraries", type=Path, required=True)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="cg-runtime-libraries-") as directory:
        work = Path(directory)
        cert, key = work / "local.crt", work / "local.key"
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-sha256", "-days", "1",
                        "-subj", "/CN=127.0.0.1", "-addext", "subjectAltName=IP:127.0.0.1",
                        "-out", cert, "-keyout", key], check=True, timeout=20, capture_output=True)
        subprocess.run([args.java.with_name("keytool"), "-importcert", "-noprompt", "-alias", "local",
                        "-keystore", work / "trust.jks", "-storetype", "JKS", "-storepass", "fixture", "-file", cert],
                       check=True, timeout=20, capture_output=True)
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(cert, key)
        with ThreadingHTTPServer(("127.0.0.1", 0), Origin) as origin:
            origin.socket = tls.wrap_socket(origin.socket, server_side=True)
            origin.requests, origin.payload = Counter(), args.libraries.read_bytes()
            worker = threading.Thread(target=origin.serve_forever, daemon=True)
            worker.start()
            try:
                # The loader runs in the work folder, as a server does in its own; the paths must not depend on it.
                cases = run_tests(args.java.resolve(), args.standalone.resolve(), args.thin.resolve(),
                                  args.libraries.resolve(), work, origin)
            finally:
                origin.shutdown()
                worker.join()
        print(f"{len(cases)} passed: {', '.join(cases)}")


if __name__ == "__main__":
    main()
