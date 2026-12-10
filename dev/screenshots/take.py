#!/usr/bin/env python3
"""Draws the demo loop of docs/assets (loop-<theme>.gif), in both themes, from the demo cluster held in the app.

Three beats: Now with the pod that crashes, the log of its previous run with its last error
magnified, then the history of the last 24 hours, picked in the clock of the log's bar, with its
errors only, the same one at every run. Each beat is a screenshot of the emulator named by ANDROID_SERIAL; what moves between two
(the mark of a tap, the magnified line, the caption under the screen) is drawn here. The clock
is held as in shots.py, so the loop is the same at every run.

The app's data is left as it is: Lookout must be new (the demo is then explored from the
introduction), or have the demo cluster in use or still on offer in Settings, with the theme on
Auto. Installs the local debug build, or --apk (a release build such as a pull request's CI
artifact).

Needs adb and Pillow. Run from the repository root after a debug build (mise run screenshots:loop does both).
"""
import argparse

from film import ASSETS, CAPTURED, DEMO, PACKAGE, ROOT, THEMES, WIDTH, adb, follows, frame, install, lens, open_demo, set_clock, shot, stage, tap, taps, wait, write

OUT = ROOT / "build/loop"
CAPTIONS = ("Now: a pod keeps crashing", "Logs: the run that just failed", "History: every run, 24 h back")
# How long each beat holds, in milliseconds: time to read it, the last one longest.
NOW_MS, LOG_MS, LENS_MS, MENU_MS, HISTORY_MS, ERRORS_MS = 1500, 800, 2200, 700, 1100, 3200
# The controls of the log's bar, by what a screen reader names them: the clock, the errors chip.
CLOCK, ERRORS = "Run shown", "Errors only"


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
    logs, screen = tap("Logs", "previous run", "CUDA error", CLOCK)
    log = shot()
    # The last line of the run: the error Now quoted.
    error = [bounds for text, bounds in screen if text.startswith("CUDA error")][-1]
    at_capture()
    clock, _ = tap(CLOCK, "History from VictoriaLogs", "Last 24 h")
    menu = shot()
    history, _ = tap("Last 24 h", "history from VictoriaLogs, last 24 h", "CUDA error", ERRORS)
    day = shot()
    errors, _ = tap(ERRORS, until=lambda s: sum(text.startswith("CUDA error") for text, _ in s) > 2)
    runs = shot()
    return dict(now=now, log=log, menu=menu, day=day, runs=runs, logs=logs, clock=clock, history=history, errors=errors, error=error)


def loop(theme, shots):
    """The frames of the loop with the time each stays, written as a GIF."""
    scale = WIDTH / shots["now"].width
    now, log, menu, day, runs = (frame(shots[name], theme, beat + 1, CAPTIONS[beat]) for name, beat in (("now", 0), ("log", 1), ("menu", 2), ("day", 2), ("runs", 2)))
    frames = [(now, NOW_MS), *taps(now, shots["logs"], scale)]
    frames += [(log, LOG_MS), (lens(log, shots["log"], shots["error"], theme, scale), LENS_MS), *taps(log, shots["clock"], scale)]
    frames += [(menu, MENU_MS), *taps(menu, shots["history"], scale), (day, HISTORY_MS), *taps(day, shots["errors"], scale), (runs, ERRORS_MS)]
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
        for name in ("now", "log", "menu", "day", "runs"):
            shots[name].save(OUT / f"{name}-{theme}.png")
        loop(theme, shots)
