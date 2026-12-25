#!/usr/bin/env python3
"""Installs each APK named, opens the demo in it, and prints how long its cold starts take. Not to merge."""
import re
import statistics
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PACKAGE = "casa.nerds.lookout.dev"
ACTIVITY = f"{PACKAGE}/casa.nerds.lookout.MainActivity"
STARTS = 12


def adb(*args):
    return subprocess.run(["adb", "-e", *args], capture_output=True, timeout=300).stdout.decode(errors="replace")


def tap(text):
    for _ in range(60):
        adb("shell", "uiautomator", "dump", "/sdcard/m.xml")
        xml = adb("exec-out", "cat", "/sdcard/m.xml")
        if xml.startswith("<?xml"):
            for node in ET.fromstring(xml).iter("node"):
                if node.get("text") == text:
                    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                    return True
        time.sleep(1)
    return False


def cpu():
    pid = adb("shell", "pidof", PACKAGE).strip()
    stat = adb("shell", "cat", f"/proc/{pid}/stat")
    fields = stat.rsplit(")", 1)[-1].split()
    return (int(fields[11]) + int(fields[12])) * 10 if len(fields) > 12 else 0


def dexopt():
    said = adb("shell", "dumpsys", "package", "dexopt")
    at = said.find(f"[{PACKAGE}]")
    return " | ".join(line.strip() for line in said[at : at + 600].splitlines()[1:5])


def starts():
    first, busy = [], []
    for _ in range(STARTS):
        adb("shell", "am", "force-stop", PACKAGE)
        time.sleep(2)
        out = adb("shell", "am", "start", "-W", "-n", ACTIVITY)
        found = re.search(r"TotalTime: (\d+)", out)
        time.sleep(5)
        if found:
            first.append(int(found.group(1)))
            busy.append(cpu())
    return first, busy


def told(name, values):
    values = sorted(values)
    return f"{name} median {statistics.median(values):.0f} ({values[0]} to {values[-1]})"


print(adb("shell", "getprop", "ro.build.version.release").strip(), adb("shell", "nproc").strip(), "cores")
for turn in (1, 2):
    for apk in sys.argv[1:]:
        adb("uninstall", PACKAGE)
        t = time.time()
        subprocess.run(["adb", "-e", "install", apk], check=True, capture_output=True)
        took = time.time() - t
        print(f"RESULT turn {turn} {apk}: install {took:.1f} s; {dexopt()}", flush=True)
        adb("shell", "am", "start", "-W", "-n", ACTIVITY)
        if not tap("Explore a demo cluster"):
            print("no demo to open")
        time.sleep(15)
        first, busy = starts()
        print(f"RESULT turn {turn} {apk}: {told('first frame ms', first)}; {told('CPU ms in 5 s', busy)}", flush=True)
        if turn == 1:
            adb("shell", "cmd", "package", "compile", "-m", "speed-profile", "-f", PACKAGE)
            first, busy = starts()
            print(f"RESULT turn {turn} {apk} compiled by hand: {told('first frame ms', first)}; {told('CPU ms in 5 s', busy)}; {dexopt()}", flush=True)
