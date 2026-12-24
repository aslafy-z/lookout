#!/usr/bin/env python3
"""Starts a release APK on an emulator and goes through the demo, to see that it runs once R8 has been over it.

    dev/walk.py <apk>

The unit tests run before R8 and the instrumented ones on the debug build: this is the only check of
the build that ships. It installs the APK (Lookout Dev, as CI builds it for a pull request) with a
clean state, explores the demo from the welcome, opens the tabs, a search, an object, a log, the
page of a Talos machine, the chart of an alert and what the demo has in trouble, and fails when a page
does not come or the app ends. It asks for one emulator, and touches no other device. A picture of each
page is left in walk/, and its words are printed with those one screen says twice.
The demo makes no TLS connection: what Bouncy Castle does is not seen here (docs/development.md).
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "casa.nerds.lookout.dev"
TIMEOUT = 90
PICTURES = Path("walk")


def adb(*args, check=True):
    return subprocess.run(["adb", "-e", *args], capture_output=True, check=check, timeout=120).stdout.decode(errors="replace")


def fail(why):
    crash = adb("logcat", "-d", "-b", "crash", check=False).strip()
    print(crash or "nothing in the crash log")
    print(f"::error::{why}")
    sys.exit(1)


def texts():
    """The texts of the app on screen with the middle of each; nothing when the screen cannot be read."""
    adb("shell", "rm", "-f", "/sdcard/walk.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/walk.xml", check=False)
    xml = adb("exec-out", "cat", "/sdcard/walk.xml", check=False)
    if not xml.startswith("<?xml"):
        return []
    found = []
    layout(ET.fromstring(xml))
    for node in ET.fromstring(xml).iter("node"):
        text = (node.get("text") or node.get("content-desc") or "").replace("\u200b", "")
        if text and node.get("package") == PACKAGE:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
            found.append((text, (x1 + x2) // 2, (y1 + y2) // 2))
    return found


LAYOUT = []


def box(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds"))))


def says(node):
    return next((n.get("text") or n.get("content-desc") for n in node.iter("node") if n.get("text") or n.get("content-desc")), "?")[:60].replace("\n", " ")


def layout(root):
    """Notes what is too small to tap and which texts lie over each other."""
    LAYOUT.clear()
    dp = DENSITY / 160
    ours = [n for n in root.iter("node") if n.get("package") == PACKAGE]
    if not ours:
        return
    right, bottom = max(box(n)[2] for n in ours), max(box(n)[3] for n in ours)
    for n in ours:
        x1, y1, x2, y2 = box(n)
        if n.get("clickable") == "true" and x2 > x1 and y2 > y1 and y1 > 90 * dp and y2 < bottom - 110 * dp and ((x2 - x1) < 47 * dp or (y2 - y1) < 47 * dp):
            LAYOUT.append(f"SMALL {(x2 - x1) / dp:.0f}x{(y2 - y1) / dp:.0f} dp: {says(n)}")
    leaves = [(n.get("text").replace("\n", " ")[:50], box(n)) for n in ours if n.get("text") and not list(n)]
    leaves = [(t, b) for t, b in leaves if b[1] > 90 * dp and b[3] < bottom - 110 * dp]
    for i, (a, p) in enumerate(leaves):
        for b, q in leaves[i + 1 :]:
            if min(p[2], q[2]) - max(p[0], q[0]) > 4 * dp and min(p[3], q[3]) - max(p[1], q[1]) > 4 * dp:
                LAYOUT.append(f"OVER: {a} | {b}")


def picture(name):
    """Keeps the screen as walk/<number>-<name>.png. The walk goes on without it when the screen cannot be taken."""
    PICTURES.mkdir(exist_ok=True)
    number = len(list(PICTURES.glob("*.png"))) + 1
    png = subprocess.run(["adb", "-e", "exec-out", "screencap", "-p"], capture_output=True, check=False, timeout=120).stdout
    if png.startswith(b"\x89PNG"):
        (PICTURES / f"{number:02}-{re.sub(r'[^a-z0-9]+', '-', name.lower()).strip('-')}.png").write_bytes(png)


def twice(screen):
    """The words that more than one text of the [screen] says: each line of a text, and what " · " parts in it."""
    said = [text for text, _, _ in screen]
    parts = {part.strip(" .") for text in said for line in text.split("\n") for part in line.split(" · ")}
    return {part: n for part in parts if len(part) > 11 and " " in part and (n := sum(part in text for text in said)) > 1}


def words(name, screen):
    """Prints the texts of the [screen] in a group of the log."""
    print(f"::group::{name}")
    for text, _, _ in screen:
        print("  " + text.replace("\n", "\n    "))
    print("::endgroup::")
    for line in dict.fromkeys(LAYOUT):
        print(line, flush=True)
    for part, n in sorted(twice(screen).items()):
        print(f"said {n} times: {part}", flush=True)


def wait(*wanted):
    """Waits until every text wanted is on screen; the app must still be the process that was started."""
    end = time.time() + TIMEOUT
    screen = []
    while time.time() < end:
        if adb("shell", "pidof", PACKAGE, check=False).strip() != pid:
            fail(f"the app ended before {wanted}")
        screen = texts()
        if all(any(w in text for text, _, _ in screen) for w in wanted):
            print("seen", *wanted, sep=" · ", flush=True)
            picture(wanted[0])
            words(" · ".join(wanted), screen)
            return screen
        time.sleep(1)
    fail(f"not on screen after {TIMEOUT} s: {wanted}, but {[text for text, _, _ in screen]}")


def tap(text, *then):
    """Taps the last text that says it, exactly (the tabs come after the page), then waits for what follows."""
    said = [(x, y) for found, x, y in wait(text) if found == text]
    if not said:
        fail(f"no '{text}' to tap")
    adb("shell", "input", "tap", *map(str, said[-1]))
    wait(*then)


def link(target, *then):
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{target}", PACKAGE)
    wait(*then)


def down(name, screens=2):
    """Goes down the page [name], which came, a screen at a time, to its end or for so many [screens]."""
    before = texts()
    for _ in range(screens):
        adb("shell", "input", "swipe", "540", "1500", "540", "500", "400")
        time.sleep(1)
        screen = texts()
        if [text for text, _, _ in screen] == [text for text, _, _ in before]:
            return
        picture(f"{name} further")
        words(f"{name}, further", screen)
        before = screen


if len(sys.argv) != 2:
    sys.exit(__doc__)
adb("uninstall", PACKAGE, check=False)
adb("install", sys.argv[1])
adb("logcat", "-c")
DENSITY = int(re.findall(r"\d+", adb("shell", "wm", "density"))[-1])
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity")
pid = adb("shell", "pidof", PACKAGE, check=False).strip()
if not pid:
    fail("the app did not start")
tap("Explore a demo cluster", "need you", "Keeps crashing")
def look(name, screens):
    """Prints the page on screen, then what is below."""
    time.sleep(3)
    screen = texts()
    picture(name)
    words(name, screen)
    down(name, screens)


def press(text, screens=0, name=None):
    """Taps what says [text], or begins with it, and prints what comes; says so when nothing does."""
    screen = texts()
    said = [(x, y) for found, x, y in screen if found == text] or [(x, y) for found, x, y in screen if found.startswith(text)]
    if not said:
        print(f"NOTHING SAYS {text}")
        return False
    adb("shell", "input", "tap", *map(str, said[-1]))
    look(name or text, screens)
    return True


def back():
    adb("shell", "input", "keyevent", "4")
    time.sleep(2)


def open_link(target, screens=3):
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{target}", PACKAGE)
    look(target, screens)


def large():
    """The pages most read, with the letters at twice their size."""
    adb("shell", "settings", "put", "system", "font_scale", "2.0")
    for target in ("now", "machine/worker-1", "object/deployment/media/immich-machine-learning", "object/pod/home/frigate-7fc59d8d5b-8x7cg", "alert/a1c0de0000000001", "object/Application.argoproj.io/argocd/media"):
        open_link(target, 3)
    press("Machines", 2, "Machines, large")
    press("Browse", 2, "Browse, large")
    adb("shell", "settings", "put", "system", "font_scale", "1.0")


look("Now", 9)
press("Events", 3)
open_link("alerts", 4)
open_link("alert/a1c0de0000000001", 4)
press("Machines", 5)
for machine in ("worker-1", "cp-1", "control-plane-1"):
    open_link(f"machine/{machine}", 4)
    for tab in ("Pods", "System", "Metrics", "Events"):
        press(tab, 2, f"{machine} {tab}")
open_link("object/deployment/monitoring/grafana", 3)
for tab in ("Resources", "Metrics", "Events", "YAML"):
    press(tab, 2, f"grafana {tab}")
open_link("logs/home/home-assistant-0", 0)
back()
press("Browse", 6)
for kind in ("Argo CD", "Rook Ceph", "Crossplane", "Velero", "CloudNativePG", "VictoriaMetrics", "Alertmanager", "cert-manager", "Cilium", "Helm"):
    press("Browse")
    press("Browse")
    for _ in range(8):
        if any(text == kind for text, _, _ in texts()):
            break
        adb("shell", "input", "swipe", "540", "1500", "540", "700", "400")
        time.sleep(1)
    if press(kind, 3, f"integration {kind}"):
        back()
open_link("kind/Application.argoproj.io", 2)
open_link("now", 0)
press("Settings", 7)
back()
if press("Search", 2):
    adb("shell", "input", "text", "is:failing")
    look("search is:failing", 2)
large()
# The system's own tools write there too: uiautomator crashes at times as it ends.
if f"Process: {PACKAGE}," in adb("logcat", "-d", "-b", "crash"):
    fail("the app crashed")
print("the release build runs")
