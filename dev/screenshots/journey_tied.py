#!/usr/bin/env python3
"""Draws the README's third journey (docs/assets/journey-tied-<theme>.gif), in both themes, from the demo cluster held in the app: hands tied on purpose.

Five beats: a Secret with its values masked, the same with one shown, which leaves the
screenshot black, a restart with its request and the dry run the API server accepts, another it
refuses, and the cluster set read-only, with every change dimmed on a page. Nothing is confirmed,
so nothing is played: this is the demo as a person explores it.

The screenshots are of the emulator named by ANDROID_SERIAL, on the clock of the demo's capture;
the marks of the taps, the words on the black screen and the captions are drawn here. Lookout
must be new, or have the demo cluster in use or on offer in Settings, with its theme on Auto.
Installs the local debug build, or --apk. The cluster is left writable, as it is found.

Needs adb and Pillow. Run from the repository root after a debug build (mise run screenshots:journey:tied does both).
"""
import argparse
import sys
import time

from PIL import ImageDraw

from film import ASSETS, CAPTURED, PACKAGE, ROOT, S, THEMES, WIDTH, adb, exact, follows, font, frame, install, open_demo, set_clock, shot, stage, taps, texts, wait, write

OUT = ROOT / "build/journey"
SECRET, WORKLOAD, REFUSED = "object/Secret/media/immich-db", "object/deployment/monitoring/grafana", "object/deployment/media/immich-machine-learning"
READ_ONLY = "Read-only cluster: no changes"
# How long a beat holds, in milliseconds: a screen to read, one to glance at, the last one.
READ_MS, GLANCE_MS, LAST_MS = 2200, 1000, 3400


def link(target, *then):
    set_clock(CAPTURED)
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{target}", PACKAGE)
    return wait(*then)


def still():
    set_clock(CAPTURED)
    return shot()


def back():
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(1)


def safety():
    """The cluster's page, scrolled to its read-only switch."""
    link("now", "need you")
    exact("Settings")
    screen = wait("Clusters", "lookout-demo")
    # Its row of Settings, under the title of the section; the pill of Now has its name too.
    x1, y1, x2, y2 = [bounds for text, bounds in screen if text == "lookout-demo"][-1]
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    wait("Integrations", "Rescan integrations")
    for _ in range(12):
        if any(text == "Read-only" for text, _ in texts()):
            return
        adb("shell", "input", "swipe", "540", "1700", "540", "900", "400")
        time.sleep(1)
    sys.exit("no read-only switch on the cluster's page")


def writable():
    """The demo cluster with its read-only switch off."""
    if any(text.startswith(READ_ONLY) for text, _ in link(WORKLOAD, "Deployment", "Revision")):
        safety()
        exact("Read-only")
        time.sleep(1)


def record(theme):
    """The screenshots of the beats, with where the taps land."""
    shots = {}
    adb("shell", "cmd", "uimode", "night", "yes" if theme == "dark" else "no")
    link(SECRET, "Opaque", "Show")
    shots["masked"] = still()
    if not follows(shots["masked"], theme):
        sys.exit(f"Lookout does not follow the {theme} theme of the system: set its theme to Auto in Settings")
    shots["on_show"] = exact("Show")
    wait("Hide")
    shots["shown"] = still()
    # The app is black whole; the system draws its status bar and its gesture handle over it.
    width, height = shots["shown"].size
    if shots["shown"].crop((0, 130, width, height - 100)).getbbox():
        sys.exit("the screenshot of a shown value is not black: the film would show it")
    exact("Hide")
    for name, target, said in (("accepted", WORKLOAD, "accepts this change (dry run)"), ("refused", REFUSED, "no endpoints available")):
        link(target, "Deployment", "Restart")
        shots[f"before_{name}"] = still()
        shots[f"on_{name}"] = exact("Restart")
        wait(f"Restart {target.split('/')[-1]}", said)
        shots[name] = still()
        back()
    safety()
    shots["switch"] = still()
    shots["on_switch"] = exact("Read-only")
    time.sleep(1)
    shots["switched"] = still()
    link(WORKLOAD, "Deployment", READ_ONLY)
    shots["dimmed"] = still()
    writable()
    return shots


def told(image, theme):
    """The black screen with the reason it is black, which the app does not write itself."""
    out = image.copy()
    d = ImageDraw.Draw(out)
    d.multiline_text((out.width // 2, out.height // 2 - 60), "The value is on the phone's screen.\nThe system keeps it out of\nscreenshots and Recents.", font=font(48 // S, 500), fill=THEMES["dark"]["text"], anchor="mm", align="center", spacing=18)
    return out


def draw(theme, shots):
    """The frames of the journey with the time each stays, written as a GIF."""
    scale = WIDTH / shots["masked"].width
    shots["shown"] = told(shots["shown"], theme)
    frames, beats = [], []

    def show(name, hold, on=None, caption=None):
        """One more screen, held, then the tap that leaves it: under a new [caption] it opens a beat, else it stays in the last one."""
        if caption:
            beats.append(caption)
        image = frame(shots[name], theme, len(beats), beats[-1])
        frames.append((image, hold))
        if on:
            frames.extend(taps(image, shots[on], scale))

    show("masked", READ_MS, "on_show", "A Secret: its values are masked")
    show("shown", READ_MS, caption="Shown: a screenshot stays black")
    show("before_accepted", GLANCE_MS, "on_accepted", "A change: its request, a dry run")
    show("accepted", READ_MS + 300)
    show("before_refused", GLANCE_MS, "on_refused", "A dry run refused: nothing sent")
    show("refused", READ_MS + 300)
    show("switch", READ_MS - 600, "on_switch", "Read-only: every change dimmed")
    show("switched", GLANCE_MS)
    show("dimmed", LAST_MS)
    write(frames, ASSETS / f"journey-tied-{theme}.gif")


parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("--apk", default=str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
args = parser.parse_args()

OUT.mkdir(parents=True, exist_ok=True)
install(args.apk)
with stage():
    adb("shell", "am", "force-stop", PACKAGE)
    open_demo()
    try:
        writable()
        for theme in THEMES:
            shots = record(theme)
            for name, image in shots.items():
                if hasattr(image, "save"):
                    image.save(OUT / f"tied-{name}-{theme}.png")
            draw(theme, shots)
    finally:
        set_clock(time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()))
