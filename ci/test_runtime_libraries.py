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
import zipfile

from verify_runtime_distribution import MANIFEST


class Origin(BaseHTTPRequestHandler):
    def do_GET(self):
        self.server.requests[self.path] += 1
        payload = self.server.payload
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
    passed = []

    def start(jar, directory):
        return subprocess.run([java, "-Djavax.net.ssl.trustStore=" + str(work / "trust.jks"),
                               "-Djavax.net.ssl.trustStorePassword=fixture", "-Djavax.net.ssl.trustStoreType=JKS",
                               "-cp", os.pathsep.join(map(str, (jar, work))), "RuntimeLibraryFixture", directory],
                              capture_output=True, text=True, timeout=30)

    def success(jar, directory, expected):
        result = start(jar, directory)
        assert result.returncode == 0 and result.stdout.strip() == str(expected), result.stderr

    def failed(jar, name, message):
        directory = work / name
        result = start(jar, directory)
        assert result.returncode != 0 and message in result.stderr, (result.stdout, result.stderr)
        assert not list(directory.rglob("*.part")) and not list(directory.rglob("*.jar"))
        passed.append(name)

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

    for route, message in (("corrupt", "SHA-256"), ("truncated", "runtime libraries"),
                           ("oversize", "SHA-256"), ("unavailable", "HTTP 503"),
                           ("downgrade", "require HTTPS"), ("loop", "Too many")):
        with_origin(thin, candidate, origin_url + "/" + route)
        failed(candidate, route, message)
    assert origin.requests["/loop"] == 4
    with_origin(thin, candidate, "")
    failed(candidate, "missing_offline_pack", "Install the matching")
    success(candidate, directory, cache)
    passed.append("offline_install")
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
                cases = run_tests(args.java, args.standalone, args.thin, args.libraries, work, origin)
            finally:
                origin.shutdown()
                worker.join()
        print(f"{len(cases)} passed: {', '.join(cases)}")


if __name__ == "__main__":
    main()
