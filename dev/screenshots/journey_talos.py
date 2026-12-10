#!/usr/bin/env python3
"""Draws the Talos journey of docs/assets (journey-talos-<theme>.gif), in both themes, on a tablet, from the demo cluster held in the app.

The journey: the Kubernetes API answers nothing. Now says so, and that Talos answers. Machines
lists the six machines from the Talos API alone: one control plane does not answer, another has
etcd failed. Its page, its services, the log of etcd, then a restart of etcd behind the quorum
guard and the screen lock. etcd has its three members again, and Now reads the cluster.

It is filmed on the down day of the demo (the `demo_down` extra, `demo/DemoDown.kt`): a day
written over the demo's data, on which the demo plays the one change, the restart. The demo a
person explores refuses every change. A tablet shows a list and what it opens side by side, so
most beats hold both. Each beat is a screenshot of the emulator named by ANDROID_SERIAL; the
mark of a tap, the magnified line and the caption are drawn here. The clock is held, so the film
is the same at every run.

Before: a tablet emulator (a screen wider than high), with a screen lock whose PIN is given as
LOOKOUT_PIN: the restart goes through the unlock. Lookout new, or with the demo cluster in use
or on offer in Settings, and its theme on Auto. What Now kept of the demo is cleared (the
cluster's Clear cache): a film of a cluster that cannot be read starts with nothing saved.
Installs the local debug build, or --apk.

Needs adb and Pillow. Run from the repository root after a debug build (mise run screenshots:journey:talos does both).
"""
import argparse
import os
import sys
import time

import film
from film import ASSETS, PACKAGE, ROOT, THEMES, adb, exact, follows, frame, install, lens, middle, set_clock, shot, stage, start, tap, taps, texts, unlock, wait, write

OUT = ROOT / "build/journey"
# The night of the journey: the demo moves its times to it, and the status bar shows it.
NOW = "2026-12-08T03:41:00Z"
DOWN = ("--ez", "demo_down", "true")
# The rail names the cluster in use; a tablet's Now has no line for it.
IN_USE = "Cluster lookout-demo."
MACHINE = "cp-3"
SERVICE = "etcd"
# A tablet's film is twice a phone's width, its caption and marks half as large again.
film.WIDTH, film.BIG = 1200, 1.5
# How long a beat holds, in milliseconds: a screen to read, one to glance at, the last one.
READ_MS, GLANCE_MS, LENS_MS, LAST_MS = 2200, 1100, 2200, 3600


def still():
    """A screenshot with the clock back on the night's minute, so an age reads the same at every run."""
    set_clock(NOW)
    return shot()


def at(text, near=None, right_of=0):
    """The middle of the text that is exactly [text], right of [right_of], the closest in height to [near] when several are."""
    found = [middle(bounds) for seen, bounds in wait(text) if seen == text and bounds[0] >= right_of]
    if not found:
        sys.exit(f"no '{text}' to tap")
    return min(found, key=lambda point: abs(point[1] - near)) if near is not None else found[0]


def touch(point):
    adb("shell", "input", "tap", str(point[0]), str(point[1]))
    return point


def shown(text):
    """Scrolls the page of the right pane until [text] is in that pane above its action bar, and gives where it is with the screen."""
    width, height = map(int, adb("shell", "wm", "size").split()[-1].split("x"))
    for _ in range(6):
        screen = texts()
        bar = min((bounds[1] for seen, bounds in screen if seen == "More actions"), default=height)
        found = [bounds for seen, bounds in screen if seen == text and bounds[0] >= width // 3 and bounds[3] < bar]
        if found:
            return found[0], screen
        x, y = width * 3 // 4, bar - 150
        adb("shell", "input", "swipe", str(x), str(y), str(x), str(y - 250), "400")
        time.sleep(1)
    sys.exit(f"no '{text}' in the right pane after scrolling")


def forgotten():
    """The demo cluster in use with nothing kept of it, and Lookout stopped: its next start reads everything anew."""
    start(NOW, *DOWN)
    screen = wait(until=lambda s: any(t in ("Explore", "Settings") for t, _ in s))
    if not any(t == "Settings" for t, _ in screen):
        tap("Explore", "lookout-demo", "Next")
        tap("Next", "Open Lookout")
        tap("Open Lookout", IN_USE)
    else:
        adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "lookout://now", PACKAGE)
        if not any(t.startswith(IN_USE) for t, _ in wait("Settings")):
            sys.exit("another cluster is in use: put lookout-demo in use, then run this again")
    tap("Settings", "Clusters")
    # Its row of Settings, at the right of its radio, opens its page; the pill of Now has its name too.
    touch(max((middle(bounds) for seen, bounds in wait("Clusters") if seen == "lookout-demo"), key=lambda point: point[0]))
    wait("Clear cache", "Rescan integrations")
    exact("Clear cache")
    # The confirmation has the same words on its button, under the first.
    confirm = max((middle(bounds) for seen, bounds in wait("Clear what Lookout kept") if seen == "Clear cache"), key=lambda point: point[1])
    touch(confirm)
    wait("Cache cleared")
    adb("shell", "am", "force-stop", PACKAGE)


def record(theme, pin):
    """The screenshots of the beats, with where the taps land and the line to magnify."""
    shots = {}
    adb("shell", "cmd", "uimode", "night", "yes" if theme == "dark" else "no")
    forgotten()
    start(NOW, *DOWN)
    wait(IN_USE, "Cluster not read", "Talos answers", "no leader")
    shots["now"] = still()
    if not follows(shots["now"], theme):
        sys.exit(f"Lookout does not follow the {theme} theme of the system: set its theme to Auto in Settings")
    shots["on_talos"], _ = tap("Talos answers", "from the Talos API alone", MACHINE, "Talos API not answering")
    wait(until=lambda s: any(seen == SERVICE for seen, _ in s))
    shots["machines"] = still()
    shots["on_machine"] = touch(at(MACHINE))
    wait("Kubernetes node not read", "member of", "System")
    shots["machine"] = still()
    shots["on_system"] = exact("System")
    wait("Services")
    # Under the notice of the refused connection, the row of etcd can start below the fold.
    failed, _ = shown("Failed")
    shots["system"] = still()
    # The row of the service that failed: its name opens its log, its Restart is at its end.
    row = middle(failed)[1]
    shots["on_service"] = touch(at(SERVICE, near=row, right_of=shots["now"].width // 3))
    screen = wait("failed to save Raft hard state")
    shots["log"] = still()
    shots["error"] = [bounds for seen, bounds in screen if "failed to save Raft hard state" in seen][-1]
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    # Back on System, the page is at its top again.
    wait("Services")
    failed, _ = shown("Failed")
    shots["back"] = still()
    row = middle(failed)[1]
    shots["on_restart"] = touch(at("Restart", near=row, right_of=shots["now"].width // 3))
    wait("Restart this service?", "has no dry run", "Unlock and restart")
    shots["sheet"] = still()
    shots["on_unlock"] = exact("Unlock and restart")
    unlock(pin)
    wait("The machine restarts", "Close")
    exact("Close")
    # The page reads its machine again after the change; the list beside it, when it is pulled.
    wait("Services", until=lambda s: not any(seen == "Failed" for seen, _ in s))
    width = shots["now"].width
    adb("shell", "input", "swipe", str(width // 4), "500", str(width // 4), "1200", "300")
    wait("6/6 ready", until=lambda s: not any("Talos API not answering" in seen for seen, _ in s))
    adb("shell", "input", "swipe", str(width * 3 // 4), "500", str(width * 3 // 4), "1200", "300")
    wait("Services", until=lambda s: not any("node not read" in seen for seen, _ in s))
    shots["restored"] = still()
    shots["on_etcd"] = touch(at(SERVICE, near=middle(next(bounds for seen, bounds in texts() if seen == "member of"))[1], right_of=width // 3))
    wait("3 members", "quorum 2")
    shots["etcd"] = still()
    shots["on_now"] = exact("Now")
    # Now can stay on "Checking…" after the restart; a pull reads the cluster again.
    for _ in range(3):
        end = time.time() + 30
        while time.time() < end and not any(seen == "Nothing needs you" for seen, _ in texts()):
            time.sleep(1)
        if any(seen == "Nothing needs you" for seen, _ in texts()):
            break
        adb("shell", "input", "swipe", str(width // 4), "500", str(width // 4), "1200", "300")
    wait(IN_USE, "Nothing needs you")
    shots["after"] = still()
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    return shots


def draw(theme, shots):
    """The frames of the journey with the time each stays, written as a GIF."""
    scale = film.WIDTH / shots["now"].width
    frames, beats = [], []

    def show(name, hold, on=None, caption=None):
        """One more screen, held, then the tap that leaves it: under a new [caption] it opens a beat, else it stays in the last one."""
        if caption:
            beats.append(caption)
        image = frame(shots[name], theme, len(beats), beats[-1])
        frames.append((image, hold))
        if on:
            frames.extend(taps(image, shots[on], scale))
        return image

    show("now", READ_MS, "on_talos", "03:41: Kubernetes answers nothing. Talos does")
    show("machines", READ_MS, "on_machine", "Machines, from the Talos API alone: cp-2 silent, cp-3 flagged")
    show("machine", READ_MS, "on_system", "cp-3, without its Node: Talos still tells")
    show("system", READ_MS, "on_service", "Its services: etcd has failed")
    log = show("log", GLANCE_MS, caption="The log of etcd, through the Talos API")
    frames.append((lens(log, shots["log"], shots["error"], theme, scale), LENS_MS))
    show("back", GLANCE_MS, "on_restart", "Restart it, from the same row")
    show("sheet", READ_MS + 600, "on_unlock", "No dry run in Talos: the quorum guard, the call, the screen lock")
    show("restored", READ_MS, "on_etcd", "etcd runs, and Kubernetes is read again")
    show("etcd", READ_MS, "on_now", "Three members, a quorum of two")
    show("after", LAST_MS, caption="Now reads the cluster: nothing needs you")
    write(frames, ASSETS / f"journey-talos-{theme}.gif")


parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("--apk", default=str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
args = parser.parse_args()
pin = os.environ.get("LOOKOUT_PIN")
if not pin:
    sys.exit("set LOOKOUT_PIN to the PIN of the emulator's screen lock: the restart goes through the unlock")
width, height = map(int, adb("shell", "wm", "size").split()[-1].split("x"))
if width < height:
    sys.exit("this journey is filmed on a tablet: start an emulator whose screen is wider than high")

OUT.mkdir(parents=True, exist_ok=True)
install(args.apk)
with stage(clock=NOW[11:13] + NOW[14:16]):
    try:
        for theme in THEMES:
            shots = record(theme, pin)
            for name, image in shots.items():
                if hasattr(image, "save"):
                    image.save(OUT / f"talos-{name}-{theme}.png")
            draw(theme, shots)
    finally:
        # The demo as a person explores it: the down day ends with the film.
        adb("shell", "am", "force-stop", PACKAGE)
        set_clock(time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()))
        adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--ez", "demo_down", "false")
