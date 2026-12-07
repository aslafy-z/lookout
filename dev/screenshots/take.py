#!/usr/bin/env python3
"""Retakes the screenshots of docs/screenshots and the demo loop of docs/assets, in both themes.

Before: `mise run dev:talos`, `mise run dev:demo`, `mise run dev:talos:adb`, Lookout installed
on the emulator with the kubeconfig and the talosconfig of lookout-demo imported, that cluster
in use and the theme on Auto. ANDROID_SERIAL names the emulator; nothing else is touched.

Needs adb, kubectl, ffmpeg and Pillow. Run from the repository root; compose.py comes next.
"""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
SHOTS = ROOT / "docs/screenshots"
ASSETS = ROOT / "docs/assets"
CLUSTER = "admin@lookout-demo"
KUBECONFIG = Path(os.environ.get("LOOKOUT_DEMO_DIR", Path.home() / ".talos/lookout-demo")) / "kubeconfig"
PACKAGE = "casa.nerds.lookout"

serial = os.environ.get("ANDROID_SERIAL", "")
if not serial.startswith("emulator-"):
    sys.exit("set ANDROID_SERIAL to the emulator (emulator-<port>): screenshots are never taken on a phone")


def adb(*args, binary=False):
    out = subprocess.run(["adb", *args], capture_output=True, check=True).stdout
    return out if binary else out.decode(errors="replace")


def texts():
    """The texts on screen with the middle of each, or nothing when the screen cannot be read."""
    adb("shell", "rm", "-f", "/sdcard/lookout-ui.xml")
    subprocess.run(["adb", "shell", "uiautomator", "dump", "/sdcard/lookout-ui.xml"], capture_output=True)
    xml = subprocess.run(["adb", "exec-out", "cat", "/sdcard/lookout-ui.xml"], capture_output=True).stdout.decode(errors="replace")
    if not xml.startswith("<?xml"):
        return []
    found = []
    for node in ET.fromstring(xml).iter("node"):
        if node.get("package") != PACKAGE:
            continue
        text = node.get("text") or node.get("content-desc") or ""
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        if text:
            found.append((text.replace("​", ""), (x1 + x2) // 2, (y1 + y2) // 2))
    return found


def wait(*wanted, timeout=90):
    """Waits until every text wanted is on screen, in Lookout, and gives the screen back."""
    end = time.time() + timeout
    while time.time() < end:
        screen = texts()
        if all(any(w in text for text, _, _ in screen) for w in wanted):
            return screen
        time.sleep(1)
    sys.exit(f"not on screen after {timeout} s: {wanted}")


def find(text):
    """Where the text is, which must be on screen."""
    for found, x, y in wait(text):
        if found == text:
            return x, y
    sys.exit(f"no '{text}' to tap")


def tap(text, *then):
    """Taps the text, then waits for what follows."""
    x, y = find(text)
    adb("shell", "input", "tap", str(x), str(y))
    return wait(*then) if then else None


def link(target, *then):
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{target}", PACKAGE)
    return wait(*then)


def shot(name, theme):
    time.sleep(2)  # Charts and bars finish drawing.
    path = SHOTS / f"{name}-{theme}.png"
    path.write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    image = Image.open(path).convert("RGB")
    image.resize((image.width // 2, image.height // 2), Image.LANCZOS).save(path, optimize=True)
    print(path.relative_to(ROOT))


def status_bar(on):
    """The demo status bar: 12:00, full Wi-Fi and battery, no notification."""
    demo = lambda *extras: adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", *extras)
    if not on:
        demo("-e", "command", "exit")
        return
    adb("shell", "settings", "put", "global", "sysui_demo_allowed", "1")
    demo("-e", "command", "enter")
    demo("-e", "command", "clock", "-e", "hhmm", "1200")
    demo("-e", "command", "network", "-e", "wifi", "show", "-e", "level", "4", "-e", "mobile", "hide")
    demo("-e", "command", "battery", "-e", "level", "100", "-e", "plugged", "false")
    demo("-e", "command", "notifications", "-e", "visible", "false")


def loop(theme):
    """Now, the log of the crashing pod's last run, then its history: recorded, then a GIF."""
    # A first walk finds where to tap: reading the screen takes seconds the film cannot wait.
    link("now", CLUSTER, "CrashLoopBackOff", "Logs")
    logs = find("Logs")
    tap("Logs", "Previous run")
    history = find("History")
    link("now", CLUSTER, "CrashLoopBackOff", "Logs")
    recorder = subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", "11", "--bit-rate", "8000000", "/sdcard/lookout-loop.mp4"])
    for pause, (x, y) in ((3, logs), (3.5, history)):
        time.sleep(pause)
        adb("shell", "input", "tap", str(x), str(y))
    recorder.wait()
    time.sleep(1)
    movie = ROOT / "build/lookout-loop.mp4"
    movie.parent.mkdir(exist_ok=True)
    adb("pull", "/sdcard/lookout-loop.mp4", str(movie))
    gif = ASSETS / f"loop-{theme}.gif"
    # Ten frames a second, 450 pixels wide, on a palette of its own. The recorder writes a
    # frame only when the screen changes, so the film ends on the last change: its last frame
    # is held for the time a reader needs.
    subprocess.run(
        ["ffmpeg", "-y", "-loglevel", "error", "-i", str(movie), "-filter_complex",
         "fps=10,trim=start=1.5,setpts=PTS-STARTPTS,tpad=stop_mode=clone:stop_duration=3,scale=450:-2:flags=lanczos,split[a][b];[a]palettegen=max_colors=64:stats_mode=diff[p];[b][p]paletteuse=dither=none:diff_mode=rectangle", str(gif)],
        check=True,
    )
    print(gif.relative_to(ROOT))


def kubectl(*args):
    return subprocess.run(["kubectl", "--kubeconfig", str(KUBECONFIG), "-n", "media", "get", "pod", "-l", "app.kubernetes.io/name=immich-machine-learning", *args], capture_output=True, text=True, check=True).stdout


def settled_crash():
    """Waits until the crashing pod restarts minutes apart: its page and the log of its last run then hold still."""
    while int(kubectl("-o", "jsonpath={.items[0].status.containerStatuses[0].restartCount}") or 0) < 6:
        print("the crashing pod still restarts every few seconds: waiting")
        time.sleep(20)
    return kubectl("-o", "jsonpath={.items[0].metadata.name}")


def calm_host():
    """A machine in Docker reports the load of the host, and Lookout flags one over twice its CPUs."""
    limit = 2 * os.cpu_count()
    for _ in range(90):
        load = max(os.getloadavg()[:2])
        if load < limit:
            return
        print(f"the host is busy (load {load:.0f}, wanted under {limit}): waiting")
        time.sleep(10)
    print("still busy: the machines will carry a load warning")


# The soft keyboard would cover Search with its toolbar.
keyboard = adb("shell", "settings", "get", "secure", "default_input_method").strip()
crashing = settled_crash()
calm_host()
adb("shell", "ime", "disable", keyboard)
status_bar(True)
try:
    for theme in ("light", "dark"):
        adb("shell", "cmd", "uimode", "night", "yes" if theme == "dark" else "no")
        link("now", CLUSTER, "need you", "CrashLoopBackOff", "Logs")
        shot("now", theme)
        tap("Machines", "ready", "worker-1", "Talos v")
        shot("machines", theme)
        link("now", CLUSTER, "need you")
        tap("Settings", "Clusters")
        tap(CLUSTER, "Integrations")
        shot("cluster", theme)
        link(f"object/pod/media/{crashing}", "containers ready", "CrashLoopBackOff")
        shot("object", theme)
        link("object/Application.argoproj.io/argocd/home", "Argo CD application")
        shot("argo", theme)
        link("now", CLUSTER, "need you")
        tap("Search", "Browse")
        shot("search", theme)
        loop(theme)
finally:
    status_bar(False)
    adb("shell", "ime", "enable", keyboard)
    adb("shell", "ime", "set", keyboard)
    adb("shell", "cmd", "uimode", "night", "no")
