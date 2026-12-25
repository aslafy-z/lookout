#!/usr/bin/env python3
"""Reads the layout of the demo's pages at several sizes of screen and of letters: dev/sizes.py <apk>. A measure, not a check."""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

PACKAGE = "casa.nerds.lookout.edge"
SIZES = {
    "narrow 320x640 dp": ("960x1920", "480", "1.0"),
    "narrow 320x640 dp, letters x1.5": ("960x1920", "480", "1.5"),
    "phone 411 dp, letters x2": ("1080x2400", "420", "2.0"),
    "phone on its side 890x411 dp": ("2340x1080", "420", "1.0"),
    "tablet 800x1280 dp": ("1600x2560", "320", "1.0"),
    "tablet 1280x800 dp": ("2560x1600", "320", "1.0"),
}
PAGES = [
    "now", "alerts", "alert/a1c0de0000000001", "machine/worker-1", "object/deployment/monitoring/grafana",
    "object/deployment/media/immich-machine-learning", "object/pod/home/frigate-7fc59d8d5b-8x7cg", "object/cronjob/media/library-backup",
    "object/Application.argoproj.io/argocd/media", "object/CertificateRequest.cert-manager.io/home/mqtt-3", "kind/Application.argoproj.io",
    "logs/home/home-assistant-0", "explain/deployment",
]


def adb(*args, check=True):
    return subprocess.run(["adb", "-e", *args], capture_output=True, text=True, check=check, timeout=120).stdout


def tree():
    for _ in range(3):
        adb("shell", "rm", "-f", "/sdcard/w.xml")
        adb("shell", "uiautomator", "dump", "/sdcard/w.xml", check=False)
        xml = adb("exec-out", "cat", "/sdcard/w.xml", check=False)
        if xml.startswith("<?xml"):
            return ET.fromstring(xml)
        time.sleep(1)
    return None


def box(n):
    return tuple(map(int, re.findall(r"-?\d+", n.get("bounds"))))


def says(n):
    return next((m.get("text") or m.get("content-desc") for m in n.iter("node") if m.get("text") or m.get("content-desc")), "?")[:70].replace("\n", " ")


def read(name, root, dp, scale, seen):
    ours = [n for n in root.iter("node") if n.get("package") == PACKAGE]
    if not ours:
        print(f"NOT OURS: {name}")
        return []
    right, bottom = max(box(n)[2] for n in ours), max(box(n)[3] for n in ours)
    # Inside a list, what its edge cuts tells nothing.
    edges = []
    def walk(n, clip):
        if n.get("scrollable") == "true":
            clip = box(n)
        edges.append((n, clip))
        for c in n:
            walk(c, clip)
    walk(root, (0, 0, right, bottom))
    clip = {id(n): c for n, c in edges}
    def cut(n):
        a, c = box(n), clip.get(id(n), (0, 0, right, bottom))
        return a[1] <= c[1] + 2 or a[3] >= c[3] - 2 or a[0] < c[0] or a[2] > c[2]
    out = []
    for n in ours:
        x1, y1, x2, y2 = box(n)
        w, h = (x2 - x1) / dp, (y2 - y1) / dp
        if w <= 0 or h <= 0:
            continue
        if n.get("clickable") == "true" and not cut(n) and (w < 47 or h < 47):
            out.append(f"SMALL {w:.0f}x{h:.0f}: {says(n)}")
        if n.get("clickable") == "true" and says(n) == "?":
            out.append(f"NAMELESS {w:.0f}x{h:.0f} at {x1 / dp:.0f},{y1 / dp:.0f}")
        text = (n.get("text") or "").replace("\u200b", "")
        # A column of letters: much text in a width that holds fewer than six of them.
        if len(text) > 8 and w < 40 * scale and h > 70 * scale:
            out.append(f"SQUEEZED {w:.0f}x{h:.0f}: {text[:70]!r}")
    leaves = [(n.get("text").replace("\n", " ")[:50], box(n)) for n in ours if n.get("text") and not list(n) and not cut(n)]
    for i, (a, p) in enumerate(leaves):
        for b, q in leaves[i + 1 :]:
            if min(p[2], q[2]) - max(p[0], q[0]) > 4 * dp and min(p[3], q[3]) - max(p[1], q[1]) > 4 * dp:
                out.append(f"OVER: {a} | {b}")
    taps = [(says(n), box(n), n) for n in ours if n.get("clickable") == "true" and not cut(n)]
    for i, (a, p, n) in enumerate(taps):
        for b, q, m in taps[i + 1 :]:
            if m in n.iter() or n in m.iter():
                continue
            if min(p[2], q[2]) - max(p[0], q[0]) > 6 * dp and min(p[3], q[3]) - max(p[1], q[1]) > 6 * dp:
                out.append(f"TAPS OVER: {a} | {b}")
    for line in dict.fromkeys(out):
        if line not in seen:
            seen.add(line)
            print(f"{name}: {line}", flush=True)
    widest = max((box(n)[2] - box(n)[0] for n in ours if n.get("text") and not list(n)), default=0) / dp
    return [(n.get("text") or n.get("content-desc") or "").replace("\u200b", "").replace("\n", " / ") for n in ours if n.get("text") or n.get("content-desc")], widest


def alive(name):
    if not adb("shell", "pidof", PACKAGE, check=False).strip() or f"Process: {PACKAGE}," in adb("logcat", "-d", "-b", "crash"):
        print(f"CRASHED at {name}")
        print(adb("logcat", "-d", "-b", "crash")[-3000:])
        adb("logcat", "-c")
        adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity")


def look(name, width, height, dp, scale, seen, screens=3):
    time.sleep(2.5)
    before = None
    for i in range(screens + 1):
        root = tree()
        if root is None:
            print(f"UNREAD: {name}")
            return
        got = read(name if i == 0 else f"{name} (+{i})", root, dp, scale, seen)
        if not got:
            return
        said, widest = got
        if said == before:
            return
        if i < 2:
            print(f"::group::{name} (+{i}), widest text {widest:.0f} dp\n  " + "\n  ".join(said) + "\n::endgroup::", flush=True)
        before = said
        # Over the page itself, which is on the right where there are two panes.
        adb("shell", "input", "swipe", str(int(width * 0.7)), str(int(height * 0.72)), str(int(width * 0.7)), str(int(height * 0.3)), "400")
        time.sleep(1)
    alive(name)


adb("uninstall", PACKAGE, check=False)
adb("install", sys.argv[1])
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity")
time.sleep(5)
for n in tree().iter("node"):
    if n.get("text") == "Explore a demo cluster":
        x1, y1, x2, y2 = box(n)
        adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
time.sleep(5)
for size, (pixels, density, scale) in SIZES.items():
    adb("shell", "wm", "size", pixels)
    adb("shell", "wm", "density", density)
    adb("shell", "settings", "put", "system", "font_scale", scale)
    time.sleep(3)
    width, height = map(int, pixels.split("x"))
    dp = int(density) / 160
    seen = set()
    print(f"######## {size}", flush=True)
    for page in PAGES:
        adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{page}", PACKAGE)
        look(page, width, height, dp, float(scale), seen, 3 if page in ("now", "object/deployment/media/immich-machine-learning", "machine/worker-1") else 1)
    for tab in ("Events", "Machines", "Browse"):
        root = tree()
        said = [box(n) for n in root.iter("node") if (n.get("text") or n.get("content-desc")) == tab] if root is not None else []
        if not said:
            print(f"NOTHING SAYS {tab}")
            continue
        x1, y1, x2, y2 = said[-1]
        adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        look(tab, width, height, dp, float(scale), seen, 1)
print("READ TO THE END")
