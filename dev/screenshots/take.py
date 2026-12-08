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

from film import ASSETS, CAPTURED, DEMO, PACKAGE, ROOT, THEMES, WIDTH, adb, box, follows, frame, install, lens, open_demo, set_clock, shot, stage, tap, taps, wait, write

OUT = ROOT / "build/loop"
CAPTIONS = ("Now: a pod keeps crashing", "Logs: the run that just failed", "History: every run, 24 h back")
# How long each beat holds, in milliseconds: time to read it, the last one longest.
NOW_MS, LOG_MS, LENS_MS, HISTORY_MS, CHIPS_MS, ERRORS_MS = 1500, 800, 2200, 1100, 400, 3200


def at_capture():
    """The emulator's clock back on the instant the demo was captured."""
    set_clock(CAPTURED)


def record(theme):
    """The screenshots of the three beats, with what is drawn on them: where the taps land and the line to magnify."""
    adb("shell", "cmd", "uimode", "night", "yes" if theme == "dark" else "no")
    at_capture()
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "lookout://now", PACKAGE)
    screen = wait(DEMO, "need you", "CrashLoopBackOff", "Logs")
    now = shot()
    if not follows(now, theme):
        raise SystemExit(f"Lookout does not follow the {theme} theme of the system: set its theme to Auto in Settings")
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


def loop(theme, shots):
    """The frames of the loop with the time each stays, written as a GIF."""
    scale = WIDTH / shots["now"].width
    now, log, day, chips, runs = (frame(shots[name], theme, beat + 1, CAPTIONS[beat]) for name, beat in (("now", 0), ("log", 1), ("day", 2), ("chips", 2), ("runs", 2)))
    frames = [(now, NOW_MS), *taps(now, shots["logs"], scale)]
    frames += [(log, LOG_MS), (lens(log, shots["log"], shots["error"], theme, scale), LENS_MS), *taps(log, shots["history"], scale)]
    frames += [(day, HISTORY_MS), (chips, CHIPS_MS), *taps(chips, shots["errors"], scale), (runs, ERRORS_MS)]
    write(frames, ASSETS / f"loop-{theme}.gif")


parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("--apk", default=str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
args = parser.parse_args()

OUT.mkdir(parents=True, exist_ok=True)
install(args.apk)
with stage():
    open_demo()
    for theme in THEMES:
        shots = record(theme)
        for name in ("now", "log", "day", "chips", "runs"):
            shots[name].save(OUT / f"{name}-{theme}.png")
        loop(theme, shots)
