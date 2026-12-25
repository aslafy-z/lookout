#!/usr/bin/env python3
"""Serves an APK as a newer edge release to Lookout on the emulator named by ANDROID_SERIAL.

Writes the URL of this server to the test source of updates of the app the APK is
(/sdcard/Android/data/<application id>/files/update-source), reaches it from the emulator with
`adb reverse`, and serves `edge/lookout-edge.json` (a versionCode above any build's, the APK's
size and SHA-256) and `edge/lookout-edge.apk` until stopped, then removes both. Lookout reads the source
when it starts: restart it after this one starts and after it stops.

--rate slows the download down to see its progress; --cut ends it at that share of the APK, a
download that fails. Android installs the APK only when the installed build's key signed it.
"""
import argparse
import hashlib
import json
import os
import subprocess
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("apk", nargs="?", default=str(ROOT / "app/build/outputs/apk/release/app-release.apk"))
parser.add_argument("--port", type=int, default=8765)
parser.add_argument("--version-code", type=int, default=999_999)
parser.add_argument("--rate", type=int, help="KiB a second")
parser.add_argument("--cut", type=float, help="share of the APK after which the download breaks, 0 to 1")
args = parser.parse_args()

if not os.environ.get("ANDROID_SERIAL"):
    raise SystemExit("Set ANDROID_SERIAL to the emulator's serial")

apk = Path(args.apk).read_bytes()
# The app the APK is (Lookout, Lookout Edge or Lookout Dev): the one installed whose source is set.
aapt2 = max(Path(os.environ.get("ANDROID_HOME", "/opt/android-sdk"), "build-tools").glob("*/aapt2"))
package = subprocess.run([str(aapt2), "dump", "packagename", args.apk], check=True, capture_output=True, text=True).stdout.strip()
SOURCE = f"/sdcard/Android/data/{package}/files/update-source"
manifest = json.dumps({
    "versionCode": args.version_code,
    "versionName": f"edge-{args.version_code}-test",
    "channel": "edge",
    "apk": "lookout-edge.apk",
    "sha256": hashlib.sha256(apk).hexdigest(),
    "size": len(apk),
    "id": package,
    # The changes since the build made from the parent of this checkout's last merge, and older ones.
    "changes": [{"commit": "test", "title": "feat(update): say what an update brings"}]
    + json.loads(subprocess.run([str(ROOT / "dev/changes.sh")], check=True, capture_output=True, text=True, cwd=ROOT).stdout),
}).encode()


class Release(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/edge/lookout-edge.json":
            self.send(manifest, "application/json")
        elif self.path == "/edge/lookout-edge.apk":
            self.send(apk, "application/vnd.android.package-archive")
        else:
            self.send_error(404)

    def send(self, body, kind):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        end = int(len(body) * args.cut) if args.cut is not None and body is apk else len(body)
        chunk = 64 * 1024
        for start in range(0, end, chunk):
            self.wfile.write(body[start:min(start + chunk, end)])
            if args.rate:
                time.sleep(chunk / 1024 / args.rate)
        if end < len(body):
            self.close_connection = True


def adb(*command):
    subprocess.run(["adb", *command], check=True)


url = f"http://127.0.0.1:{args.port}"
server = ThreadingHTTPServer(("127.0.0.1", args.port), Release)
adb("reverse", f"tcp:{args.port}", f"tcp:{args.port}")
# The file belongs to the shell user, group ext_data_rw, mode 660 on a fresh emulator: the app
# reads it through the "other" bits only.
adb("shell", f"mkdir -p {os.path.dirname(SOURCE)} && echo {url} > {SOURCE} && chmod 664 {SOURCE}")
print(f"Serving {args.apk} as edge-{args.version_code}-test at {url}: restart Lookout, then check for updates. Ctrl-C stops.")
try:
    server.serve_forever()
except KeyboardInterrupt:
    pass
finally:
    server.server_close()
    adb("shell", f"rm -f {SOURCE}")
    adb("reverse", "--remove", f"tcp:{args.port}")
