#!/usr/bin/env python3
"""Draws the on-call journey of docs/assets (journey-<theme>.gif), in both themes, from the demo cluster held in the app.

The journey: at night the widget says something needs a person, Now shows a pod that crashes
under an Argo CD app that is Degraded, the log tells why, the Deployment names the app that owns
it, the app shows the sync that broke it, and the fix goes through Argo CD. It has two roads,
--road:

- revert (the README's): the app syncs by itself, so the fix belongs in Git. The app's page
  opens its repository in the browser, on the mock forge of the demo (dev/demo/forge, a
  made-up forge served from here): the pull request behind the sync is reverted there and the
  revert merged. Back in Lookout the app is refreshed, syncs the revert and is healthy.
- rollback: the app syncs by hand, and is rolled back to the deployment before. It runs again
  and stays out of sync: Git still holds the commit. Written to
  build/journey/journey-rollback-<theme>.gif.

It is filmed on the story day of the demo (the `demo_story` extra, `demo/DemoStory.kt`): a day
made up from the demo's data, on which the demo plays the one change of the road. The demo a
person explores refuses every change. Each beat is a screenshot of the emulator named by
ANDROID_SERIAL; the mark of a tap, the magnified line and the caption are drawn here.
The clock is held, so the film is the same at every run.

Before: Lookout new, or with the demo cluster in use or on offer in Settings, and its theme on
Auto; a screen lock with a PIN on the emulator, given as LOOKOUT_PIN, for the change goes
through the unlock; and, for the first beat, the Now widget on the first home screen (without
it the film starts on Now). Installs the local debug build, or --apk.

The revert road needs Chrome on the emulator. The demo's apps name their repository as
https://forge.example/homelab/gitops, a name that resolves nowhere: for the time of the film
Chrome is told, through its command line file (read because Chrome is set as the debug app),
to reach that name on the port `adb reverse` brings back here, and to trust the certificate
serve.py made for this run. All of it is undone after.

Needs adb and Pillow, and openssl for the revert road. Run from the repository root after a debug build (mise run screenshots:journey does both).
"""
import argparse
import contextlib
import json
import os
import ssl
import subprocess
import sys
import time
import urllib.request

from film import ASSETS, DEMO, PACKAGE, ROOT, THEMES, WIDTH, adb, box, follows, frame, front, install, lens, middle, open_demo, set_clock, shot, stage, start, tap, taps, texts, wait, write

OUT = ROOT / "build/journey"
# The night of the journey: the demo moves its times to it, and the status bar shows it.
NOW = "2026-12-08T02:14:00Z"
APP = "media"
DATA = json.loads((ROOT / "app/src/main/assets/demo/cluster.json").read_text())
HISTORY = next(a for a in DATA["lists"]["argoproj.io/v1alpha1/applications"] if a["metadata"]["name"] == APP)["status"]["history"]
BAD, GOOD = HISTORY[-1], HISTORY[-2]
DRY_RUN = "The API server accepts this change (dry run)."
CONFIRM = "Confirm with screen lock"
# The road the README shows.
README = "revert"
FORGE = "https://forge.example/homelab/gitops"
FORGE_PORT = 18443
CHROME = "com.android.chrome"
CHROME_FLAGS = "/data/local/tmp/chrome-command-line"
# How long a beat holds, in milliseconds: a screen to read, one to glance at, the last one.
READ_MS, GLANCE_MS, LENS_MS, LAST_MS = 1900, 900, 2000, 3400


def still():
    """A screenshot with the clock back on the night's minute, so an age reads the same at every run."""
    set_clock(NOW)
    return shot()


def exact(text):
    """Taps the text that is exactly [text], and gives where."""
    at = middle(next(bounds for found, bounds in wait(text) if found == text))
    adb("shell", "input", "tap", str(at[0]), str(at[1]))
    return at


def down(text):
    """Scrolls up until [text] is on screen with room under it, and gives the screen."""
    for _ in range(8):
        screen = texts()
        if any(found.startswith(text) and bounds[3] < 1900 for found, bounds in screen):
            return screen
        adb("shell", "input", "swipe", "540", "1700", "540", "900", "400")
        time.sleep(1)
    sys.exit(f"no '{text}' after scrolling")


def widget():
    """The home screen with the Now widget, and where to tap it; nothing when no widget is there."""
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(2)
    for _ in range(20):
        found = [bounds for text, bounds in texts(None) if "need you" in text or "needs you" in text]
        if found and PACKAGE not in front():
            return still(), middle(found[0])
        time.sleep(1)
    return None, None


def unlock(pin):
    """Passes the screen lock the confirmation asks for, and gives the moment it did. The system keeps its prompt out of screenshots, so the film has none of it."""
    for _ in range(20):
        if PACKAGE not in front() or not texts():
            break
        time.sleep(0.5)
    time.sleep(2)
    adb("shell", "input", "text", pin)
    adb("shell", "input", "keyevent", "66")
    return time.monotonic()


def asked(path):
    """What the forge's server answers at [path], as text."""
    with urllib.request.urlopen(f"https://127.0.0.1:{FORGE_PORT}{path}", context=ssl._create_unverified_context(), timeout=5) as answer:
        return answer.read().decode()


def page(screen):
    """The bounds of the forge's page on [screen]: the web view, which the screen names by itself or by the page's title."""
    return next((bounds for text, bounds in screen if text in ("Web View", "homelab/gitops · forgehub")), None)


def drawn_by_forge(mark, path=None, state=None):
    """Waits until the forge's page drew [mark] at an address ending in [path], in [state], and gives where it is on screen."""
    for _ in range(40):
        where = json.loads(asked("/where"))
        view = page(texts(None))
        if CHROME in front() and view and mark in where.get("marks", {}) and (path is None or where["path"].endswith(path)) and (state is None or where["state"] == state):
            left, top, right, bottom = where["marks"][mark]
            # The view may count the browser's bar in: the page is the foot of it, as high as it says.
            start = view[3] - where["height"] * where["ratio"]
            return round(view[0] + (left + right) / 2 * where["ratio"]), round(start + (top + bottom) / 2 * where["ratio"])
        time.sleep(1)
    sys.exit(f"the forge did not draw '{mark}'")


def on_forge(at):
    adb("shell", "input", "tap", str(at[0]), str(at[1]))
    return at


@contextlib.contextmanager
def forge():
    """The mock forge served from here, and the emulator's Chrome led to it under the name the demo gives its repository."""
    server = subprocess.Popen([sys.executable, str(ROOT / "dev/demo/forge/serve.py"), str(FORGE_PORT), str(OUT / "forge")], stdout=subprocess.PIPE, text=True)
    try:
        key = server.stdout.readline().strip()
        if not key:
            sys.exit("the forge's server did not start")
        adb("reverse", f"tcp:{FORGE_PORT}", f"tcp:{FORGE_PORT}")
        adb("shell", "am", "set-debug-app", "--persistent", CHROME)
        flags = f'chrome --host-resolver-rules="MAP forge.example 127.0.0.1:{FORGE_PORT}" --ignore-certificate-errors-spki-list={key} --disable-fre --no-first-run --no-default-browser-check'
        adb("shell", f"echo '{flags}' > {CHROME_FLAGS}")
        adb("shell", "am", "force-stop", CHROME)
        # Once, out of the film: Chrome asks what a browser asks on its first page.
        adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", FORGE, CHROME)
        for _ in range(40):
            screen = texts(None)
            refusal = [bounds for text, bounds in screen if text in ("No thanks", "No, thanks")]
            if refusal:
                adb("shell", "input", "tap", *map(str, middle(refusal[0])))
            elif page(screen) and json.loads(asked("/where")):
                break
            time.sleep(1)
        else:
            sys.exit(f"Chrome does not show {FORGE}")
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        yield
    finally:
        adb("shell", "am", "force-stop", CHROME, check=False)
        adb("shell", "rm", "-f", CHROME_FLAGS, check=False)
        adb("shell", "am", "clear-debug-app", check=False)
        adb("reverse", "--remove", f"tcp:{FORGE_PORT}", check=False)
        server.terminate()


def reverted(shots):
    """On the forge, from the app's page: the pull request behind the sync, its revert, the revert merged; then back."""
    asked("/reset")
    link = next(bounds for text, bounds in wait("Open " + FORGE) if text.startswith("Open " + FORGE))
    shots["on_link"] = middle(link)
    adb("shell", "input", "tap", *map(str, shots["on_link"]))
    at = drawn_by_forge("/homelab/gitops/pulls/12", path="/gitops", state="none")
    # The first tab a browser opens for an app comes with a tip over the page: it goes at a touch, here on the empty foot of the page.
    for _ in range(5):
        if not any("Minimize tab" in text for text, _ in texts(None)):
            break
        adb("shell", "input", "tap", "540", "1900")
        time.sleep(2)
    shots["forge"] = still()
    shots["on_pull"] = on_forge(at)
    at = drawn_by_forge("revert", path="/pulls/12")
    shots["pull"] = still()
    shots["on_revert"] = on_forge(at)
    at = drawn_by_forge("merge", path="/pulls/13", state="open")
    shots["revert"] = still()
    shots["on_merge"] = on_forge(at)
    for _ in range(30):
        if asked("/state") == "merged":
            break
        time.sleep(1)
    else:
        sys.exit("the revert was not merged on the forge")
    shots["merged"] = still()
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    wait("Application", "Degraded")


def followed(shots, played, steps):
    """
    The app's page as it follows the played change by itself: a still in the middle of each step
    of the story day, by its name, [steps] giving how long each lasts in seconds
    (`demo/DemoStory.kt`). By the clock, not by the screen: a page that moves cannot be read.
    """
    start = played
    for name, lasts in steps:
        time.sleep(max(0, start + lasts / 2 - 2 - time.monotonic()))
        shots[name] = still()
        start += lasts
    time.sleep(max(0, start + 3 - time.monotonic()))
    wait("Synced to")
    shots["synced"] = still()


def until(*wanted):
    """The page in front, read again until it shows every text wanted."""
    for _ in range(30):
        if all(any(w in text for text, _ in texts()) for w in wanted):
            return still()
        adb("shell", "input", "swipe", "540", "700", "540", "1500", "300")
        time.sleep(2)
    sys.exit(f"the page does not show {wanted}")


def refreshed(*wanted):
    """Now, read again until it shows every text wanted."""
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "lookout://now", PACKAGE)
    wait(DEMO)
    return until(*wanted)


def record(theme, road, pin):
    """The screenshots of the beats of [road], with where the taps land and the line to magnify."""
    shots = {}
    adb("shell", "cmd", "uimode", "night", "yes" if theme == "dark" else "no")
    # The story from its start: the app is stopped, so nothing of the run before stays on screen.
    adb("shell", "am", "force-stop", PACKAGE)
    start(NOW, "--es", "demo_story", road)
    wait(DEMO, "need you", "CrashLoopBackOff", "Logs")
    # Now saves what the widget draws.
    time.sleep(3)
    shots["home"], shots["on_widget"] = widget()
    if shots["home"] is not None:
        adb("shell", "input", "tap", *map(str, shots["on_widget"]))
    else:
        adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", "lookout://now", PACKAGE)
    wait(DEMO, "need you", "CrashLoopBackOff", "Logs")
    shots["now"] = still()
    if not follows(shots["now"], theme):
        sys.exit(f"Lookout does not follow the {theme} theme of the system: set its theme to Auto in Settings")
    shots["on_logs"], screen = tap("Logs", "Previous run", "CUDA error")
    shots["log"] = still()
    # The last line of the run: the error Now quoted.
    shots["error"] = [bounds for text, bounds in screen if text.startswith("CUDA error")][-1]
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    # The log of a Now item opens over its workload's page, where Back lands; else Back is on Now, and Open leads there.
    banner = ("Owned by Argo CD app", "Open Argo CD app")
    screen = wait(until=lambda s: any(text.startswith(banner) or text == "Open" for text, _ in s))
    if any(text.startswith(banner) for text, _ in screen):
        shots["on_open"] = None
        wait("Rollout failed")
    else:
        shots["on_open"], _ = tap("Open", "Rollout failed", "Owned by Argo CD app")
    shots["workload"] = still()
    # The banner of the owner opens it.
    banner = next(bounds for start in ("Open Argo CD app", "Owned by Argo CD app") for text, bounds in texts() if text.startswith(start))
    shots["on_app"] = middle(banner)
    adb("shell", "input", "tap", *map(str, shots["on_app"]))
    wait("Application", "Degraded")
    shots["app"] = still()
    if road == "rollback":
        down(f"#{GOOD['id']}")
        shots["syncs"] = still()
        shots["on_entry"], _ = tap(f"#{GOOD['id']}", f"Deployment {GOOD['id']}", "Roll back")
        shots["entry"] = still()
        shots["on_change"], _ = tap("Roll back", "Roll this application back?", DRY_RUN)
        shots["change"] = still()
        shots["on_confirm"] = exact(CONFIRM)
        played = unlock(pin)
        # The history is at the foot of the page, its progress at the top.
        time.sleep(2)
        for _ in range(8):
            adb("shell", "input", "swipe", "540", "700", "540", "1900", "150")
        followed(shots, played, (("applying", 10), ("waiting", 12)))
        shots["after"] = refreshed("Argo CD app · OutOfSync")
    else:
        reverted(shots)
        shots["on_change"], _ = tap("Refresh", "Refresh this application?", DRY_RUN)
        shots["change"] = still()
        shots["on_confirm"] = exact(CONFIRM)
        followed(shots, unlock(pin), (("refreshing", 10), ("compared", 10), ("applying", 10), ("waiting", 12)))
        shots["after"] = refreshed("Nothing needs you", "Changed lately")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    return shots


def film(theme, road, shots):
    """The frames of the journey with the time each stays, written as a GIF."""
    scale = WIDTH / shots["now"].width
    frames, beats = [], []

    def show(name, hold, on=None, caption=None, beat=None):
        """One more screen, held, then the tap that leaves it: under a new [caption] it opens a beat, else it stays in the last one, or goes back to [beat]."""
        if caption:
            beats.append(caption)
        number = beat or len(beats)
        image = frame(shots[name], theme, number, beats[number - 1])
        frames.append((image, hold))
        if on:
            frames.extend(taps(image, shots[on], scale))
        return image

    if shots["home"] is not None:
        show("home", READ_MS, "on_widget", "02:14: something needs you")
    show("now", READ_MS, "on_logs", "Now: a crash loop, under an app")
    now = len(beats)
    log = show("log", GLANCE_MS, caption="Logs: the run that just failed")
    frames.append((lens(log, shots["log"], shots["error"], theme, scale), LENS_MS))
    if shots["on_open"]:
        show("now", GLANCE_MS, "on_open", beat=now)
    show("workload", READ_MS + 300, "on_app", "Owned by Argo CD: no live edit")
    if road == "rollback":
        show("app", GLANCE_MS + 300, caption=f"The app: Degraded since #{BAD['id']}")
        show("syncs", READ_MS, "on_entry")
        show("entry", READ_MS, "on_change", f"#{GOOD['id']} ran fine for six days")
        show("change", READ_MS + 400, "on_confirm", "Roll back: dry run, then unlock")
        show("applying", GLANCE_MS, caption=f"Argo CD syncs back to #{GOOD['id']}")
        show("waiting", READ_MS - 400)
        show("synced", READ_MS - 400)
        show("after", LAST_MS, caption="It runs. Git is next, tomorrow")
    else:
        show("app", READ_MS, "on_link", "The app: Degraded. Open its Git")
        show("forge", GLANCE_MS, "on_pull", f"A mock forge: what #{BAD['id']} synced")
        show("pull", READ_MS, "on_revert")
        show("revert", GLANCE_MS + 300, "on_merge", "Revert it, merge the revert")
        show("merged", GLANCE_MS)
        show("app", GLANCE_MS, "on_change", "Back in Lookout: Refresh")
        show("change", READ_MS, "on_confirm", "Dry run, then the screen lock")
        show("refreshing", GLANCE_MS, caption="Refreshed: Git has the revert")
        show("compared", READ_MS - 400)
        show("applying", GLANCE_MS + 300, caption="Auto-sync, wave by wave")
        show("waiting", READ_MS - 400)
        show("synced", READ_MS, caption="Synced to the revert")
        show("after", LAST_MS, caption="Nothing needs you")
    write(frames, ASSETS / f"journey-{theme}.gif" if road == README else OUT / f"journey-{road}-{theme}.gif")


parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
parser.add_argument("--apk", default=str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
parser.add_argument("--road", choices=("rollback", "revert"), default=README)
args = parser.parse_args()
pin = os.environ.get("LOOKOUT_PIN")
if not pin:
    sys.exit("set LOOKOUT_PIN to the PIN of the emulator's screen lock: the change of the journey goes through the unlock")

OUT.mkdir(parents=True, exist_ok=True)
install(args.apk)
with stage(clock=NOW[11:13] + NOW[14:16]), forge() if args.road == "revert" else contextlib.nullcontext():
    try:
        open_demo(NOW, "--es", "demo_story", args.road)
        for theme in THEMES:
            shots = record(theme, args.road, pin)
            for name, image in shots.items():
                if hasattr(image, "save"):
                    image.save(OUT / f"{args.road}-{name}-{theme}.png")
            film(theme, args.road, shots)
    finally:
        # The demo as a person explores it: the story ends with the film.
        adb("shell", "am", "force-stop", PACKAGE)
        set_clock(time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()))
        adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "--es", "demo_story", "none")
