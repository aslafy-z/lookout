#!/usr/bin/env python3
"""Serves the mock forge of the demo (this directory) over HTTPS on 127.0.0.1, for the film of
the on-call journey: every address answers with the forge's one page, which draws what the
address names. The certificate is made at each start, for `forge.example`, in the directory
given; its public key's hash is printed, for the browser that is told to trust it.

The server keeps two things for the page, in memory: whether the pull request was reverted
(`/state`: none, open or merged; `/reset` forgets it), and where the page last drew what can be
tapped (`/where`), which the film reads to tap it.

    dev/demo/forge/serve.py <port> <directory for the key and the certificate>

Needs openssl. Nothing is fetched from anywhere: the page, its style and its script are here.
"""
import base64
import hashlib
import http.server
import ssl
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
HOST = "forge.example"
FILES = {"/forge.css": "text/css", "/forge.js": "text/javascript"}


class Forge(http.server.BaseHTTPRequestHandler):
    state = "none"
    where = "{}"

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/reset":
            Forge.state, Forge.where = "none", "{}"
        if path in ("/state", "/reset"):
            return self.answer(Forge.state.encode(), "text/plain")
        if path == "/where":
            return self.answer(Forge.where.encode(), "application/json")
        name, kind = (path, FILES[path]) if path in FILES else ("/index.html", "text/html")
        self.answer((HERE / name[1:]).read_bytes(), kind)

    def do_POST(self):
        sent = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode()
        if self.path == "/state" and sent in ("none", "open", "merged"):
            Forge.state = sent
        elif self.path == "/where":
            Forge.where = sent
        self.answer(b"", "text/plain")

    def answer(self, body, kind):
        self.send_response(200)
        self.send_header("Content-Type", f"{kind}; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


def certificate(directory):
    """A key and a certificate for the forge's name, made now, and the hash of the public key as a browser names it."""
    key, cert = directory / "forge-key.pem", directory / "forge-cert.pem"
    subprocess.run(
        ["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes", "-days", "2", "-subj", f"/CN={HOST}", "-addext", f"subjectAltName=DNS:{HOST}", "-keyout", str(key), "-out", str(cert)],
        check=True,
        capture_output=True,
    )
    public = subprocess.run(["openssl", "x509", "-in", str(cert), "-pubkey", "-noout"], check=True, capture_output=True).stdout
    der = subprocess.run(["openssl", "pkey", "-pubin", "-outform", "der"], input=public, check=True, capture_output=True).stdout
    return key, cert, base64.b64encode(hashlib.sha256(der).digest()).decode()


if __name__ == "__main__":
    port, directory = int(sys.argv[1]), Path(sys.argv[2])
    directory.mkdir(parents=True, exist_ok=True)
    key, cert, spki = certificate(directory)
    server = http.server.ThreadingHTTPServer(("127.0.0.1", port), Forge)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert, key)
    server.socket = context.wrap_socket(server.socket, server_side=True)
    print(spki, flush=True)
    server.serve_forever()
