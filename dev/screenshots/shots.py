#!/usr/bin/env python3
"""Takes Lookout's screenshots from the demo cluster held in the app: no cluster, no network.

On the emulator named by ANDROID_SERIAL: installs the APK (the local debug build, or --apk, a
release build such as a pull request's CI artifact), starts it with a clean state
for each theme, explores the demo from the welcome, and walks a fixed list of screens,
saving build/shots/<screen>-<theme>.png, then looks at the Machines tab of the same demo with 194
made-up nodes more (the `demo_machines` extra). With --readme it also writes the screenshots
the README is drawn from (docs/screenshots) and draws the README images (compose.py).

The pictures are the same at every run. The demo's data was captured at one moment
(`capturedAt` of assets/demo/cluster.json): the app is started with that instant as the demo's
clock (the `demo_now` extra), and the emulator's clock is set to it, in UTC,
before each screen, so what is written as an age and what is written as a time read alike. The
status bar shows 12:00, full Wi-Fi and battery; animations are off while it runs and the
keyboard is hidden where a field takes the focus, and everything is put back after.

Needs adb and Pillow. Run from the repository root after a debug build (mise run shots does both).
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "build/shots"
README_SHOTS = ROOT / "docs/screenshots"
# Lookout Dev: the debug build, and a pull request's APK from CI.
PACKAGE = "casa.nerds.lookout.dev"
DATA = json.loads((ROOT / "app/src/main/assets/demo/cluster.json").read_text())
CAPTURED = DATA["capturedAt"]
LARGE = 194
CAPTURED_MS = int(datetime.fromisoformat(CAPTURED.replace("Z", "+00:00")).timestamp() * 1000)

serial = os.environ.get("ANDROID_SERIAL", "")
if not serial.startswith("emulator-"):
    sys.exit("set ANDROID_SERIAL to the emulator (emulator-<port>): screenshots are never taken on a phone")


def adb(*args, binary=False, check=True):
    out = subprocess.run(["adb", "-s", serial, *args], capture_output=True, check=check).stdout
    return out if binary else out.decode(errors="replace")


def pod(namespace, prefix):
    """The name of the demo's pod of [namespace] whose name starts with [prefix]."""
    return next(p["metadata"]["name"] for p in DATA["lists"]["v1/pods"] if p["metadata"]["namespace"] == namespace and p["metadata"]["name"].startswith(prefix))


def texts():
    """The texts of Lookout on screen with the middle of each; nothing when the screen cannot be read."""
    adb("shell", "rm", "-f", "/sdcard/lookout-ui.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/lookout-ui.xml", check=False)
    xml = adb("exec-out", "cat", "/sdcard/lookout-ui.xml", check=False)
    if not xml.startswith("<?xml"):
        return []
    found = []
    for node in ET.fromstring(xml).iter("node"):
        if node.get("package") != PACKAGE:
            continue
        text = (node.get("text") or node.get("content-desc") or "").replace("​", "")
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        if text:
            found.append((text, (x1 + x2) // 2, (y1 + y2) // 2))
    return found


# What a screen no longer says: told all at once at the end, as the other screens are still taken.
missed = []


def wait(*wanted, timeout=40):
    """Waits until every text wanted is on screen, in Lookout, and gives the screen back; what never comes is kept for the end."""
    end = time.time() + timeout
    while time.time() < end:
        screen = texts()
        if all(any(w in text for text, _, _ in screen) for w in wanted):
            return screen
        time.sleep(1)
    gone = [w for w in wanted if not any(w in text for text, _, _ in screen)]
    print(f"not on screen after {timeout} s: {gone}, among {[text for text, _, _ in screen]}", file=sys.stderr)
    missed.extend(gone)
    return screen


def tap(text, *then, exact=True, last=False):
    """Taps the text, then waits for what follows: the first on screen that says it, or the last (a row's name after the control that is named like it)."""
    said = [(x, y) for found, x, y in wait(text) if found == text or (not exact and text in found)]
    if not said:
        sys.exit(f"no '{text}' to tap")
    x, y = said[-1 if last else 0]
    adb("shell", "input", "tap", str(x), str(y))
    return wait(*then) if then else None


def scroll_to(text):
    """Scrolls a list up until the text, exactly, is on screen."""
    for _ in range(6):
        if any(found == text for found, _, _ in texts()):
            return
        adb("shell", "input", "swipe", "540", "1700", "540", "900", "400")
        time.sleep(1)
    sys.exit(f"no '{text}' after scrolling")


def counted():
    """Waits until Browse has counted every object: its total stays the same."""
    before = None
    for _ in range(30):
        total = next((text for text, _, _ in texts() if "objects in" in text), None)
        if total and total == before:
            return
        before = total
        time.sleep(3)
    sys.exit("Browse is still counting")


def no_keyboard():
    """Hides what an input method shows over a focused field: its toolbar, and what the clipboard holds, which an emulator shares with its host."""
    for _ in range(5):
        if "mInputShown=true" not in adb("shell", "dumpsys", "input_method"):
            return
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)
    sys.exit("the input method stays on screen")


def at_capture():
    """The emulator's clock back on the instant the demo was captured."""
    adb("shell", "cmd", "alarm", "set-time", str(CAPTURED_MS))


def link(target, *then):
    at_capture()
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{target}", PACKAGE)
    return wait(*then)


def shot(name, theme, readme=None):
    time.sleep(2)  # Charts and bars finish drawing.
    png = adb("exec-out", "screencap", "-p", binary=True)
    path = OUT / f"{name}-{theme}.png"
    path.write_bytes(png)
    print(path.relative_to(ROOT))
    if readme and args.readme:
        image = Image.open(path).convert("RGB")
        image.resize((image.width // 2, image.height // 2), Image.LANCZOS).save(README_SHOTS / f"{readme}-{theme}.png", optimize=True)


def status_bar(on):
    """The demo status bar: 12:00, full Wi-Fi and battery, no notification."""
    demo = lambda *extras: adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", *extras)
    if not on:
        demo("-e", "command", "exit")
        return
    adb("shell", "settings", "put", "global", "sysui_demo_allowed", "1")
    demo("-e", "command", "enter")
    demo("-e", "command", "clock", "-e", "hhmm", "1200")
    demo("-e", "command", "network", "-e", "wifi", "show", "-e", "level", "4", "-e", "fully", "true", "-e", "mobile", "hide")
    demo("-e", "command", "battery", "-e", "level", "100", "-e", "plugged", "false")
    demo("-e", "command", "notifications", "-e", "visible", "false")


def endpoint_slice(namespace, service):
    """The name of the demo's EndpointSlice of the Service [service] of [namespace]."""
    slices = DATA["lists"]["discovery.k8s.io/v1/endpointslices"]
    return next(s["metadata"]["name"] for s in slices if s["metadata"]["namespace"] == namespace and s["metadata"].get("labels", {}).get("kubernetes.io/service-name") == service)


def gateway_pages(theme):
    """The Gateway with its routes, a route refused by the gateway, a ReferenceGrant, a Service and one of its EndpointSlices."""
    gw = "gateway.networking.k8s.io"
    link(f"object/Gateway.{gw}/gateway/main", "Programmed", "Listeners")
    scroll_to("Routes")
    adb("shell", "input", "swipe", "540", "1700", "540", "900", "400")
    time.sleep(1)
    shot("gateway", theme)
    link(f"object/GRPCRoute.{gw}/home/frigate-detector", "Backends not resolved", "Refused")
    shot("route-refused", theme)
    link(f"object/TCPRoute.{gw}/gateway/postgres", "Accepted", "pg-main-rw")
    shot("route-tcp", theme)
    link(f"object/ReferenceGrant.{gw}/databases/gateway-routes", "Used by")
    shot("reference-grant", theme)
    link("object/service/media/immich-machine-learning", "Endpoint slices")
    shot("service", theme)
    link(f"object/EndpointSlice.discovery.k8s.io/media/{endpoint_slice('media', 'immich-machine-learning')}", "endpoints ready", "Address type")
    shot("endpoint-slice", theme)


def walk(theme):
    adb("shell", "pm", "clear", PACKAGE)
    adb("shell", "cmd", "uimode", "night", "yes" if theme == "dark" else "no")
    at_capture()
    adb("shell", "am", "start", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity", "--es", "demo_now", CAPTURED)
    wait("Explore a demo cluster")
    shot("intro", theme)
    at_capture()
    tap("Explore a demo cluster", "need you", "Keeps crashing")
    shot("now", theme, readme="now")
    at_capture()
    tap("Logs", "Previous run", "Errors only")
    shot("crash-logs", theme)
    link("object/deployment/media/immich-machine-learning", "Deployment", "Rollout")
    shot("workload", theme)
    tap("Restart", "Check again", "no endpoints available")
    shot("restart-refused", theme)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    link("object/deployment/monitoring/grafana", "Deployment", "Revision")
    tap("Restart", "Confirm with screen lock", "accepts this change (dry run)")
    shot("restart", theme)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    link("object/horizontalpodautoscaler/media/immich-server", "At max 2 of 2")
    shot("autoscaler", theme)
    link("object/poddisruptionbudget/home/home-assistant", "No disruption allowed")
    shot("budget", theme)
    link("object/namespace/media", "Quotas")
    shot("namespace", theme)
    scroll_to("Failing pods (2)")
    adb("shell", "input", "swipe", "540", "1700", "540", "700", "400")
    wait("What it holds")
    shot("namespace-holds", theme)
    link("object/deployment/media/immich-server", "Autoscalers and budgets")
    shot("autoscaled", theme)
    link("object/VerticalPodAutoscaler.autoscaling.k8s.io/media/immich-server", "InPlaceOrRecreate", "they fight")
    shot("vpa", theme)
    link("object/VerticalPodAutoscaler.autoscaling.k8s.io/home/home-assistant", "Recommends only", "CPU requests 500m")
    shot("vpa-off", theme)
    link("object/deployment/media/immich-server", "Autoscalers and budgets")
    tap("More actions", "Scale")
    tap("Scale", "sets the replicas", exact=False)
    shot("scale-autoscaled", theme)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    jellyfin = pod("media", "jellyfin-")
    link(f"object/pod/media/{jellyfin}", "containers ready")
    shot("pod", theme)
    link("object/NetworkPolicy.networking.k8s.io/databases/pg-main", "Incoming restricted", "pods selected")
    shot("netpol", theme)
    link("object/CiliumNetworkPolicy.cilium.io/home/home-assistant", "Incoming restricted", "pods selected")
    shot("netpol-cilium", theme)
    scroll_to("Outgoing")
    shot("netpol-cilium-rules", theme)
    link("object/pod/home/home-assistant-0", "containers ready")
    scroll_to("Network policies")
    shot("pod-policies", theme)
    link(f"object/pod/media/{pod('media', 'immich-machine-learning-')}", "containers ready", "CrashLoopBackOff")
    shot("object", theme, readme="object")
    link(f"logs/media/{jellyfin}", "media · jellyfin", "[INF]")
    shot("pod-logs", theme)
    gateway_pages(theme)
    link("object/Application.argoproj.io/argocd/home", "Application · argocd")
    shot("argo", theme, readme="argo")
    link("object/Application.argoproj.io/argocd/media", "Application · argocd", "deny sync window")
    shot("argo-window", theme)
    link("object/AppProject.argoproj.io/argocd/homelab", "Sync windows")
    shot("argo-project", theme)
    # A Release link without a namespace opens the list of releases.
    link("object/Release.helm.sh/releases", "Helm releases", "to look at")
    no_keyboard()
    shot("helm", theme)
    link("object/Release.helm.sh/monitoring/uptime-kuma", "Helm release", "field is immutable")
    shot("helm-failed", theme)
    link("object/Release.helm.sh/home/homepage", "Helm release", "Rollback to 2", "History")
    shot("helm-release", theme)
    # Masked: once shown, the values keep the page out of screenshots.
    scroll_to("Values")
    shot("helm-values", theme)
    link("now", "need you")
    tap("Events", "events")
    shot("events", theme)
    at_capture()
    tap("Browse", "Workloads")
    counted()
    no_keyboard()
    shot("search", theme, readme="search")
    at_capture()
    tap("Machines", "ready", "Talos v")
    shot("machines", theme, readme="machines")
    link("machine/worker-1", "worker-1", "System")
    shot("machine", theme)
    tap("More actions", "Files")
    tap("Files", "etc/")
    shot("files", theme)
    tap("etc/", "hostname")
    scroll_to("hosts")
    tap("hosts", "localhost", exact=False)
    shot("file", theme)
    link("now", "need you")
    tap("Settings", "Clusters")
    shot("settings", theme)
    tap("lookout-demo", "Integrations", last=True)
    shot("cluster", theme, readme="cluster")
    # The same cluster on a day when nothing needs a person: a new process, which reads it again.
    adb("shell", "am", "force-stop", PACKAGE)
    at_capture()
    adb("shell", "am", "start", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity", "--es", "demo_now", CAPTURED, "--ez", "demo_quiet", "true")
    wait("Nothing needs you", "Coming up", "recyclarr", "pg-main-1", "Changed lately")
    shot("now-quiet", theme)
    large(theme)


def large(theme):
    """The demo as a large cluster: its six machines and LARGE made-up nodes, which the app lists when asked."""
    adb("shell", "am", "force-stop", PACKAGE)
    at_capture()
    adb("shell", "am", "start", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity", "--es", "demo_now", CAPTURED, "--ei", "demo_machines", str(LARGE))
    wait("need you")
    at_capture()
    tap("Machines", f"/{LARGE + 6} ready", "others as expected")
    shot("machines-large", theme)
    tap("Group and layout", "Group by", "Grid")
    shot("machines-large-menu", theme)
    tap("Grid", "general")
    shot("machines-large-grid", theme)
    tap("Group and layout", "Rows")
    tap("Rows", "others as expected")
    tap("Search", "Name, kind or namespace")
    adb("shell", "input", "text", "pool:batch")
    wait("batch-")
    no_keyboard()
    shot("search-pool", theme)
    link("now", "need you")
    tap("Settings", "Clusters")
    tap("lookout-demo", "Integrations", last=True)
    scroll_to("Group nodes by label")
    tap("Change", "Labels the nodes carry")
    shot("pool-label", theme)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")


parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("--apk", default=str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
parser.add_argument("--readme", action="store_true", help="also write docs/screenshots and draw the README images")
args = parser.parse_args()

shutil.rmtree(OUT, ignore_errors=True)
OUT.mkdir(parents=True)
adb("install", "-r", args.apk)
settings = {key: adb("shell", "settings", "get", "global", key).strip() for key in ("auto_time", "auto_time_zone", "window_animation_scale", "transition_animation_scale", "animator_duration_scale")}
zone = adb("shell", "getprop", "persist.sys.timezone").strip()
try:
    for key in settings:
        adb("shell", "settings", "put", "global", key, "0")
    adb("shell", "cmd", "alarm", "set-timezone", "UTC")
    status_bar(True)
    for theme in ("light", "dark"):
        walk(theme)
finally:
    status_bar(False)
    adb("shell", "cmd", "uimode", "night", "no")
    for key, value in settings.items():
        if value and value != "null":
            adb("shell", "settings", "put", "global", key, value)
    if zone:
        adb("shell", "cmd", "alarm", "set-timezone", zone)
if missed:
    sys.exit(f"not on screen when their picture was taken: {missed}")
if args.readme:
    subprocess.run([sys.executable, str(ROOT / "dev/screenshots/compose.py")], check=True)
