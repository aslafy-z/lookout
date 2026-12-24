"""What the films of docs/assets are made with: the emulator named by ANDROID_SERIAL, read and
tapped through adb, and what is drawn on its screenshots (the mark of a tap, a magnified line,
the caption under the screen) before they are written as a GIF.

Needs adb, and Pillow with libimagequant.
"""
import contextlib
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

from PIL import Image, ImageChops, ImageDraw, ImageFont, features

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "docs/assets"
INTER = ROOT / "app/src/main/res/font/inter.ttf"
# Lookout Dev: the debug build, and a pull request's APK from CI.
PACKAGE = "casa.nerds.lookout.dev"
CAPTURED = json.loads((ROOT / "app/src/main/assets/demo/cluster.json").read_text())["capturedAt"]

# The README shows a film 300 pixels wide: twice that, for the screens that draw two pixels for one.
WIDTH = 600
CAPTION = 76
# A film of a wider screen (a tablet) sets WIDTH and BIG before it draws: BIG is how much larger than a phone's its caption and its marks are.
BIG = 1
COLORS = 96
# Overlays are drawn at three times the size and scaled down, which smooths every edge.
S = 3
THEMES = {
    "light": dict(strip="#F6F7F9", line="#CDD2D8", text="#16191C", accent="#2B5CD6", on_accent="#FFFFFF"),
    "dark": dict(strip="#191C20", line="#2F353B", text="#ECEEF0", accent="#8AB4FF", on_accent="#10131A"),
}
TAP_MS = 70
DEMO = "Held in the app, offline"

serial = os.environ.get("ANDROID_SERIAL", "")
if not serial.startswith("emulator-"):
    sys.exit("set ANDROID_SERIAL to the emulator (emulator-<port>): screenshots are never taken on a phone")


def millis(instant):
    """The instant, written as `2026-12-07T11:40:00Z`, in milliseconds since 1970."""
    return int(datetime.fromisoformat(instant.replace("Z", "+00:00")).timestamp() * 1000)


def adb(*args, binary=False, check=True):
    out = subprocess.run(["adb", "-s", serial, *args], capture_output=True, check=check).stdout
    return out if binary else out.decode(errors="replace")


def front():
    """The activity in front, as the system names it."""
    return "".join(re.findall(r"topResumedActivity=.*", adb("shell", "dumpsys", "activity", "activities")))


def texts(package=PACKAGE):
    """The texts of [package] on screen with the bounds of each; nothing when the screen cannot be read or, for Lookout, another app is in front."""
    if package == PACKAGE and PACKAGE not in front():
        return []
    adb("shell", "rm", "-f", "/sdcard/lookout-ui.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/lookout-ui.xml", check=False)
    xml = adb("exec-out", "cat", "/sdcard/lookout-ui.xml", check=False)
    if not xml.startswith("<?xml"):
        return []
    found = []
    for node in ET.fromstring(xml).iter("node"):
        if package is not None and node.get("package") != package:
            continue
        text = (node.get("text") or node.get("content-desc") or "").replace("​", "")
        if text:
            found.append((text, tuple(map(int, re.findall(r"\d+", node.get("bounds"))))))
    return found


def wait(*wanted, until=None, timeout=60, package=PACKAGE):
    """Waits until every text wanted is on screen, in Lookout in front, and [until] holds of the screen, and gives the screen back."""
    end = time.time() + timeout
    while time.time() < end:
        screen = texts(package)
        if all(any(w in text for text, _ in screen) for w in wanted) and (until is None or until(screen)):
            return screen
        time.sleep(1)
    sys.exit(f"not on screen after {timeout} s: {wanted}")


def box(screen, text):
    """The bounds of the text of the screen that is [text], else of the first that starts with it."""
    same = [bounds for found, bounds in screen if found == text]
    return same[0] if same else next(bounds for found, bounds in screen if found.startswith(text))


# Where the text of a line of a log starts and ends across a phone's screen, after its time.
LINE = (114, 1055)


def lines(screen, words):
    """The bounds of the text of each line of a log that starts with [words]: a line is named whole, its time first."""
    return [(LINE[0], bounds[1], LINE[1], bounds[3]) for text, bounds in screen if f", {words}" in text]


def middle(bounds):
    return (bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2


def tap(text, *then, until=None):
    """Taps the text that is [text], else the first that starts with it, read on screen just before, then waits for what follows; gives where it tapped and the screen after."""
    at = middle(box(wait(text), text))
    adb("shell", "input", "tap", str(at[0]), str(at[1]))
    return at, wait(*then, until=until)


def exact(text):
    """Taps the text that is exactly [text], and gives where."""
    at = middle(next(bounds for found, bounds in wait(text) if found == text))
    adb("shell", "input", "tap", str(at[0]), str(at[1]))
    return at


def unlock(pin):
    """Passes the screen lock a confirmation asks for, and gives the moment it did. The system keeps its prompt out of screenshots, so a film has none of it."""
    for _ in range(20):
        if PACKAGE not in front() or not texts():
            break
        time.sleep(0.5)
    time.sleep(2)
    adb("shell", "input", "text", pin)
    adb("shell", "input", "keyevent", "66")
    return time.monotonic()


def set_clock(instant):
    """The emulator's clock on [instant]."""
    adb("shell", "cmd", "alarm", "set-time", str(millis(instant)))


def shot():
    time.sleep(2)  # The screen finishes drawing.
    return Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", binary=True))).convert("RGB")


def status_bar(on, clock="1200"):
    """The demo status bar: [clock] as hhmm, full Wi-Fi and battery, no notification."""
    demo = lambda *extras: adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", *extras)
    if not on:
        demo("-e", "command", "exit")
        return
    adb("shell", "settings", "put", "global", "sysui_demo_allowed", "1")
    demo("-e", "command", "enter")
    demo("-e", "command", "clock", "-e", "hhmm", clock)
    demo("-e", "command", "network", "-e", "wifi", "show", "-e", "level", "4", "-e", "fully", "true", "-e", "mobile", "hide")
    demo("-e", "command", "battery", "-e", "level", "100", "-e", "plugged", "false")
    demo("-e", "command", "notifications", "-e", "visible", "false")


def start(now, *extras):
    """Lookout started with the demo's clock on [now] and the [extras] of its day."""
    set_clock(now)
    adb("shell", "am", "start", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity", "--es", "demo_now", now, *extras)


def open_demo(now=CAPTURED, *extras):
    """Lookout on Now with the demo cluster in use, its clock on [now], whatever the app held."""
    start(now, *extras)
    screen = wait(until=lambda s: any(t in ("Explore a demo cluster", "Settings") for t, _ in s))
    if not any(t == "Settings" for t, _ in screen):
        tap("Explore a demo cluster", DEMO, "need you")
        return
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "lookout://now", PACKAGE)
    if any(t == DEMO for t, _ in wait("Settings", "Now")):
        return
    tap("Settings", "Clusters")
    if not any(t == "Explore" for t, _ in texts()):
        sys.exit("another cluster is in use: put lookout-demo in use, then run this again")
    tap("Explore", DEMO)


def follows(image, theme):
    """Whether the screenshot is drawn in [theme]: Lookout follows the system when its theme is on Auto."""
    return (sum(image.getpixel((8, image.height // 2))) < 384) == (theme == "dark")


def font(size, weight):
    f = ImageFont.truetype(str(INTER), size * S)
    # The axes of Inter: optical size (the display cut), then weight.
    f.set_variation_by_axes([32, weight])
    return f


def frame(screen, theme, number, caption):
    """The screenshot at the film's width over the caption of its beat, numbered from 1."""
    t = THEMES[theme]
    scale = WIDTH / screen.width
    height = round(screen.height * scale)
    band = round(CAPTION * BIG)
    out = Image.new("RGB", (WIDTH, height + band), t["strip"])
    out.paste(screen.resize((WIDTH, height), Image.LANCZOS), (0, 0))
    strip = Image.new("RGB", (WIDTH * S, band * S), t["strip"])
    d = ImageDraw.Draw(strip)
    d.line((0, S // 2, WIDTH * S, S // 2), fill=t["line"], width=S)
    r, cx, cy = round(17 * BIG) * S, round(38 * BIG) * S, band * S // 2
    d.ellipse((cx - r, cy - r, cx + r, cy + r), fill=t["accent"])
    d.text((cx, cy), str(number), font=font(round(20 * BIG), 700), fill=t["on_accent"], anchor="mm")
    d.text((round(68 * BIG) * S, cy), caption, font=font(round(25 * BIG), 600), fill=t["text"], anchor="lm")
    out.paste(strip.resize((WIDTH, band), Image.LANCZOS), (0, height))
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
    r = round((15 + 8 * step) * BIG) * S

    def ring(d):
        d.ellipse((x - r, y - r, x + r, y + r), fill=(255, 255, 255, 110 - 22 * step), outline=(20, 22, 26, 235), width=2 * S)
        d.ellipse((x - r + 2 * S, y - r + 2 * S, x + r - 2 * S, y + r - 2 * S), outline=(255, 255, 255, 235), width=2 * S)

    return drawn(base, ring)


def taps(base, at, scale):
    """The frames of a tap at the screen point [at], each with the time it stays."""
    return [(tapped(base, at, scale, step), TAP_MS) for step in range(4)]


def lens(base, screen, bounds, theme, scale):
    """The line at [bounds] of the screenshot magnified to the film's width, in a frame, over where it is."""
    t = THEMES[theme]
    pad, margin, border = 12, 10, 3
    # The words alone, without the ground after them.
    row = screen.crop(bounds)
    ink = ImageChops.difference(row, Image.new("RGB", row.size, row.getpixel((row.width - 1, 0)))).convert("L").point(lambda v: 255 if v > 60 else 0).getbbox()
    bounds = (bounds[0] + ink[0], bounds[1], bounds[0] + ink[2], bounds[3])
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


def write(frames, gif):
    """The [frames], each with the time it stays, written as a GIF on one palette."""
    # One palette for every frame, read from all of them side by side: what stays between two frames costs nothing.
    first = frames[0][0]
    sheet = Image.new("RGB", (WIDTH * len(frames), first.height))
    for i, (image, _) in enumerate(frames):
        sheet.paste(image, (WIDTH * i, 0))
    # Median cut drops the colors few pixels have, the red of a failure among them.
    if not features.check("libimagequant"):
        raise SystemExit("This Pillow has no libimagequant: install the one of the distribution (python3-pil).")
    palette = sheet.quantize(COLORS, method=Image.Quantize.LIBIMAGEQUANT, dither=Image.Dither.NONE)
    images = [image.quantize(palette=palette, dither=Image.Dither.NONE) for image, _ in frames]
    gif.parent.mkdir(parents=True, exist_ok=True)
    images[0].save(gif, save_all=True, append_images=images[1:], duration=[ms for _, ms in frames], loop=0, optimize=True, disposal=1)
    print(f"{gif.relative_to(ROOT)}: {gif.stat().st_size // 1024} KiB, {sum(ms for _, ms in frames) / 1000:.1f} s")


def install(apk):
    """Installs [apk] over the Lookout of the emulator, whose data stays."""
    installed = subprocess.run(["adb", "-s", serial, "install", "-r", apk], capture_output=True, text=True)
    if installed.returncode:
        sys.exit(f"{apk} does not install over the Lookout of {serial}: {(installed.stderr or installed.stdout).strip()}")


@contextlib.contextmanager
def stage(clock="1200"):
    """The emulator set for a film: no animation, its clock held and in UTC, the demo status bar on [clock]; all put back after."""
    settings = {key: adb("shell", "settings", "get", "global", key).strip() for key in ("auto_time", "auto_time_zone", "window_animation_scale", "transition_animation_scale", "animator_duration_scale")}
    zone = adb("shell", "getprop", "persist.sys.timezone").strip()
    try:
        for key in settings:
            adb("shell", "settings", "put", "global", key, "0")
        adb("shell", "cmd", "alarm", "set-timezone", "UTC")
        status_bar(True, clock)
        yield
    finally:
        status_bar(False)
        adb("shell", "cmd", "uimode", "night", "no")
        for key, value in settings.items():
            if value and value != "null":
                adb("shell", "settings", "put", "global", key, value)
        if zone:
            adb("shell", "cmd", "alarm", "set-timezone", zone)
