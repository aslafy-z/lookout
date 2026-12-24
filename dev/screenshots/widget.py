#!/usr/bin/env python3
"""Puts the Now widget on a home screen of the emulator named by ANDROID_SERIAL, for the first beat of journey.py.

By hand on the launcher, as a person does: a long press on the home screen, Widgets, Lookout,
the widget, Add. No command of adb places one. Installs the local debug build, or --apk.
"""
import argparse
import sys
import time

from film import DEMO, ROOT, adb, install, middle, open_demo, texts

LABEL = "Lookout"


def find(*wanted, timeout=30):
    """Where the first text on screen that holds one of [wanted] is, whatever the case."""
    end = time.time() + timeout
    while time.time() < end:
        screen = texts(None)
        for text, bounds in screen:
            if any(w.lower() in text.lower() for w in wanted):
                return middle(bounds)
        time.sleep(1)
    print([text for text, _ in screen], file=sys.stderr)
    sys.exit(f"the launcher does not show {wanted}")


def tap(*wanted):
    x, y = find(*wanted)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(2)


parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("--apk", default=str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
args = parser.parse_args()

install(args.apk)
open_demo()
adb("shell", "input", "keyevent", "KEYCODE_HOME")
time.sleep(3)
# Where the first page of a new phone has neither an icon nor a widget.
adb("shell", "input", "swipe", "540", "1100", "540", "1100", "1200")
time.sleep(2)
tap("Widgets")
tap("Search")
adb("shell", "input", "text", LABEL)
# The keyboard stays: the key that hides it closes the picker when none is up.
find("Lookout Dev")
time.sleep(2)
# What the search finds is folded or not; a tap on the picture of a widget offers to add it.
if not any("Now widget," in text for text, _ in texts(None)):
    tap("Lookout Dev")
tap("Now widget,")
tap("Add")
# The app then asks which clusters it shows: Back keeps the one in use, Home would take the widget away.
find("Every cluster")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
time.sleep(3)
adb("shell", "input", "keyevent", "KEYCODE_HOME")
time.sleep(2)
if not any("need you" in text or "needs you" in text for text, _ in texts(None)):
    # The launcher adds to its second page.
    adb("shell", "input", "swipe", "900", "1100", "150", "1100", "200")
find("need you", "needs you")
print("the widget is on a home screen")
