#!/usr/bin/env python3
"""Draws the demo loop of docs/assets (loop-<theme>.gif), in both themes, from the demo cluster held in the app.

Three beats: Now with the pod that crashes, the log of its previous run with its last error
magnified, then the history of the last 24 hours with its errors only, the same one at every
run. Each beat is a screenshot of the emulator named by ANDROID_SERIAL; what moves between two
(the mark of a tap, the magnified line, the caption under the screen) is drawn here. The clock
is held as in shots.py, so the loop is the same at every run.

The app's data is left as it is: Lookout must be new (the demo is then explored from the
introduction), or have the demo cluster in use or still on offer in Settings, with the theme on
Auto. Installs the local debug build, or --apk (a release build such as a pull request's CI
artifact).

Needs adb and Pillow. Run from the repository root after a debug build (mise run screenshots:loop does both).
"""
import argparse
import io
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont, features

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "docs/assets"
OUT = ROOT / "build/loop"
INTER = ROOT / "app/src/main/res/font/inter.ttf"
PACKAGE = "casa.nerds.lookout"
CAPTURED = json.loads((ROOT / "app/src/main/assets/demo/cluster.json").read_text())["capturedAt"]
CAPTURED_MS = int(datetime.fromisoformat(CAPTURED.replace("Z", "+00:00")).timestamp() * 1000)

# The README shows the loop 300 pixels wide: twice that, for the screens that draw two pixels for one.
WIDTH = 600
CAPTION = 76
COLORS = 96
# Overlays are drawn at three times the size and scaled down, which smooths every edge.
S = 3
THEMES = {
    "light": dict(strip="#F6F7F9", line="#CDD2D8", text="#16191C", accent="#2B5CD6", on_accent="#FFFFFF"),
    "dark": dict(strip="#191C20", line="#2F353B", text="#ECEEF0", accent="#8AB4FF", on_accent="#10131A"),
}
CAPTIONS = ("Now: a pod keeps crashing", "Logs: the run that just failed", "History: every run, 24 h back")
# How long each beat holds, in milliseconds: time to read it, the last one longest.
NOW_MS, LOG_MS, LENS_MS, HISTORY_MS, CHIPS_MS, ERRORS_MS = 1500, 800, 2200, 1100, 400, 3200
TAP_MS = 70

serial = os.environ.get("ANDROID_SERIAL", "")
if not serial.startswith("emulator-"):
    sys.exit("set ANDROID_SERIAL to the emulator (emulator-<port>): screenshots are never taken on a phone")


def adb(*args, binary=False, check=True):
    out = subprocess.run(["adb", "-s", serial, *args], capture_output=True, check=check).stdout
    return out if binary else out.decode(errors="replace")


def texts():
    """The texts of Lookout on screen with the bounds of each; nothing when the screen cannot be read or another app is in front."""
    if PACKAGE not in "".join(re.findall(r"topResumedActivity=.*", adb("shell", "dumpsys", "activity", "activities"))):
        return []
    adb("shell", "rm", "-f", "/sdcard/lookout-ui.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/lookout-ui.xml", check=False)
    xml = adb("exec-out", "cat", "/sdcard/lookout-ui.xml", check=False)
    if not xml.startswith("<?xml"):
        return []
    found = []
    for node in ET.fromstring(xml).iter("node"):
        if node.get("package") != PACKAGE:
            continue
        text = (node.get("text") or node.get("content-desc") or "").replace("\u200b", "")
        if text:
            found.append((text, tuple(map(int, re.findall(r"\d+", node.get("bounds"))))))
    return found


def wait(*wanted, until=None, timeout=60):
    """Waits until every text wanted is on screen, in Lookout in front, and [until] holds of the screen, and gives the screen back."""
    end = time.time() + timeout
    while time.time() < end:
        screen = texts()
        if all(any(w in text for text, _ in screen) for w in wanted) and (until is None or until(screen)):
            return screen
        time.sleep(1)
    sys.exit(f"not on screen after {timeout} s: {wanted}")


def box(screen, text):
    """The bounds of the first text of the screen that starts with [text]."""
    return next(bounds for found, bounds in screen if found.startswith(text))


def middle(bounds):
    return (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2


def tap(text, *then, until=None):
    """Taps the first text that starts with [text], read on screen just before, then waits for what follows; gives where it tapped and the screen after."""
    at = middle(box(wait(text), text))
    adb("shell", "input", "tap", str(at[0]), str(at[1]))
    return at, wait(*then, until=until)


def at_capture():
    """The emulator's clock back on the instant the demo was captured."""
    adb("shell", "cmd", "alarm", "set-time", str(CAPTURED_MS))


def shot():
    time.sleep(2)  # The screen finishes drawing.
    return Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", binary=True))).convert("RGB")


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


DEMO = "Held in the app, offline"


def open_demo():
    """Lookout on Now with the demo cluster in use, its clock on the capture, whatever the app held."""
    at_capture()
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "demo_now", CAPTURED)
    screen = wait(until=lambda s: any(t in ("Explore", "Settings") for t, _ in s))
    if not any(t == "Settings" for t, _ in screen):
        tap("Explore", "lookout-demo", "Next")
        tap("Next", "Open Lookout")
        tap("Open Lookout", DEMO, "CrashLoopBackOff")
        return
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "lookout://now", PACKAGE)
    if any(t == DEMO for t, _ in wait("Settings", "Now")):
        return
    tap("Settings", "Clusters")
    if not any(t == "Explore" for t, _ in texts()):
        sys.exit("another cluster is in use: put lookout-demo in use, then run this again")
    tap("Explore", DEMO)


def record(theme):
    """The screenshots of the three beats, with what is drawn on them: where the taps land and the line to magnify."""
    adb("shell", "cmd", "uimode", "night", "yes" if theme == "dark" else "no")
    at_capture()
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "lookout://now", PACKAGE)
    screen = wait(DEMO, "need you", "CrashLoopBackOff", "Logs")
    now = shot()
    if (sum(now.getpixel((8, now.height // 2))) < 384) != (theme == "dark"):
        sys.exit(f"Lookout does not follow the {theme} theme of the system: set its theme to Auto in Settings")
    at_capture()
    logs, screen = tap("Logs", "Previous run", "CUDA error", "History")
    log = shot()
    # The last line of the run: the error Now quoted.
    error = [bounds for text, bounds in screen if text.startswith("CUDA error")][-1]
    at_capture()
    history, _ = tap("History", "from VictoriaLogs", "24 h", "CUDA error")
    day = shot()
    # The chip of the errors is past the edge: the row of chips is drawn to its end, slowly, so it stops there.
    y = history[1]
    adb("shell", "input", "swipe", "900", str(y), "200", str(y), "800")
    wait("Errors only", until=lambda s: box(s, "Errors only")[2] < now.width)
    chips = shot()
    errors, _ = tap("Errors only", until=lambda s: sum(text.startswith("CUDA error") for text, _ in s) > 2)
    runs = shot()
    return dict(now=now, log=log, day=day, chips=chips, runs=runs, logs=logs, history=history, errors=errors, error=error)


def font(size, weight):
    f = ImageFont.truetype(str(INTER), size * S)
    # The axes of Inter: optical size (the display cut), then weight.
    f.set_variation_by_axes([32, weight])
    return f


def frame(screen, theme, beat):
    """The screenshot at the loop's width over the caption of its beat (0 to 2)."""
    t = THEMES[theme]
    scale = WIDTH / screen.width
    height = round(screen.height * scale)
    out = Image.new("RGB", (WIDTH, height + CAPTION), t["strip"])
    out.paste(screen.resize((WIDTH, height), Image.LANCZOS), (0, 0))
    strip = Image.new("RGB", (WIDTH * S, CAPTION * S), t["strip"])
    d = ImageDraw.Draw(strip)
    d.line((0, S // 2, WIDTH * S, S // 2), fill=t["line"], width=S)
    r, cx, cy = 17 * S, 38 * S, CAPTION * S // 2
    d.ellipse((cx - r, cy - r, cx + r, cy + r), fill=t["accent"])
    d.text((cx, cy), str(beat + 1), font=font(20, 700), fill=t["on_accent"], anchor="mm")
    d.text((68 * S, cy), CAPTIONS[beat], font=font(25, 600), fill=t["text"], anchor="lm")
    out.paste(strip.resize((WIDTH, CAPTION), Image.LANCZOS), (0, height))
    return out


def drawn(base, draw):
    """[base] with what [draw] draws over it, on a layer three times its size."""
    layer = Image.new("RGBA", (base.width * S, base.height * S), (0, 0, 0, 0))
    draw(ImageDraw.Draw(layer))
    out = base.convert("RGBA")
    out.alpha_composite(layer.resize(base.size, Image.LANCZOS))
    return out.convert("RGB")


def tapped(base, at, scale, step):
    """The mark of a finger at the screen point [at], growing with [step] (0 to 3): a ring that reads on a light and on a dark ground."""
    x, y = at[0] * scale * S, at[1] * scale * S
    r = (15 + 8 * step) * S

    def ring(d):
        d.ellipse((x - r, y - r, x + r, y + r), fill=(255, 255, 255, 110 - 22 * step), outline=(20, 22, 26, 235), width=2 * S)
        d.ellipse((x - r + 2 * S, y - r + 2 * S, x + r - 2 * S, y + r - 2 * S), outline=(255, 255, 255, 235), width=2 * S)

    return drawn(base, ring)


def lens(base, screen, bounds, theme, scale):
    """The line at [bounds] of the screenshot magnified to the loop's width, in a frame, over where it is."""
    t = THEMES[theme]
    pad, margin, border = 20, 10, 3
    x1, y1, x2, y2 = bounds[0] - pad, bounds[1] - pad // 5, bounds[2] + pad, bounds[3] + pad // 5
    width = WIDTH - 2 * (margin + border)
    line = screen.crop((x1, y1, x2, y2))
    line = line.resize((width, round(line.height * width / line.width)), Image.LANCZOS)
    top = round((y1 + y2) / 2 * scale - line.height / 2) - border
    out = drawn(base, lambda d: d.rounded_rectangle((margin * S, top * S, (WIDTH - margin) * S, (top + line.height + 2 * border) * S), radius=10 * S, fill=t["accent"]))
    glass = Image.new("L", (line.width * S, line.height * S), 0)
    ImageDraw.Draw(glass).rounded_rectangle((0, 0, glass.width - 1, glass.height - 1), radius=8 * S, fill=255)
    out.paste(line, (margin + border, top + border), glass.resize(line.size, Image.LANCZOS))
    return out


def loop(theme, shots):
    """The frames of the loop with the time each stays, written as a GIF on one palette."""
    scale = WIDTH / shots["now"].width
    now, log, day, chips, runs = (frame(shots[name], theme, beat) for name, beat in (("now", 0), ("log", 1), ("day", 2), ("chips", 2), ("runs", 2)))
    taps = lambda base, at: [(tapped(base, at, scale, step), TAP_MS) for step in range(4)]
    frames = [(now, NOW_MS), *taps(now, shots["logs"])]
    frames += [(log, LOG_MS), (lens(log, shots["log"], shots["error"], theme, scale), LENS_MS), *taps(log, shots["history"])]
    frames += [(day, HISTORY_MS), (chips, CHIPS_MS), *taps(chips, shots["errors"]), (runs, ERRORS_MS)]
    # One palette for every frame, read from all of them side by side: what stays between two frames costs nothing.
    sheet = Image.new("RGB", (WIDTH * len(frames), now.height))
    for i, (image, _) in enumerate(frames):
        sheet.paste(image, (WIDTH * i, 0))
    method = Image.Quantize.LIBIMAGEQUANT if features.check("libimagequant") else Image.Quantize.MEDIANCUT
    palette = sheet.quantize(COLORS, method=method, dither=Image.Dither.NONE)
    images = [image.quantize(palette=palette, dither=Image.Dither.NONE) for image, _ in frames]
    gif = ASSETS / f"loop-{theme}.gif"
    images[0].save(gif, save_all=True, append_images=images[1:], duration=[ms for _, ms in frames], loop=0, optimize=True, disposal=1)
    print(f"{gif.relative_to(ROOT)}: {gif.stat().st_size // 1024} KiB, {sum(ms for _, ms in frames) / 1000:.1f} s")


parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("--apk", default=str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
args = parser.parse_args()

OUT.mkdir(parents=True, exist_ok=True)
installed = subprocess.run(["adb", "-s", serial, "install", "-r", args.apk], capture_output=True, text=True)
if installed.returncode:
    sys.exit(f"{args.apk} does not install over the Lookout of {serial}: {(installed.stderr or installed.stdout).strip()}")
settings = {key: adb("shell", "settings", "get", "global", key).strip() for key in ("auto_time", "auto_time_zone", "window_animation_scale", "transition_animation_scale", "animator_duration_scale")}
zone = adb("shell", "getprop", "persist.sys.timezone").strip()
try:
    for key in settings:
        adb("shell", "settings", "put", "global", key, "0")
    adb("shell", "cmd", "alarm", "set-timezone", "UTC")
    status_bar(True)
    open_demo()
    for theme in THEMES:
        shots = record(theme)
        for name in ("now", "log", "day", "chips", "runs"):
            shots[name].save(OUT / f"{name}-{theme}.png")
        loop(theme, shots)
finally:
    status_bar(False)
    adb("shell", "cmd", "uimode", "night", "no")
    for key, value in settings.items():
        if value and value != "null":
            adb("shell", "settings", "put", "global", key, value)
    if zone:
        adb("shell", "cmd", "alarm", "set-timezone", zone)
