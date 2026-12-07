#!/usr/bin/env python3
"""return-frames.py <video.mp4> <launcher.png> <content.png> [sheet.png]

Names every frame of a recording of a return to the app, resampled to 60 fps: H (the launcher),
C (the app's content), F (flat: one color between the bars, the system's cover or the empty lock
screen; black while a prompt of the system hides the screen from the recorder), ? (anything
else: a frame of an animation, Recents). Prints the runs, the frames between the launcher and
content when content came, or how many frames of content showed when the return locked, and the
color of the flat frames. The sheet lays the frames of the return side by side to look at.
"""
import subprocess
import sys

import numpy as np
from PIL import Image

W, H = 108, 240


def small(path):
    return np.asarray(Image.open(path).convert("RGB").resize((W, H), Image.BILINEAR), dtype=np.int16)


video, home, content = sys.argv[1], small(sys.argv[2]), small(sys.argv[3])
raw = subprocess.run(
    ["ffmpeg", "-v", "error", "-i", video, "-vf", f"fps=60,scale={W}:{H}:flags=bilinear", "-pix_fmt", "rgb24", "-f", "rawvideo", "-"],
    capture_output=True, check=True,
).stdout
frames = np.frombuffer(raw, dtype=np.uint8).reshape(-1, H, W, 3).astype(np.int16)
# Between the status bar and the navigation bar.
body = slice(14, 222)


def name(f):
    b = f[body]
    if b.reshape(-1, 3).std(axis=0).max() < 3:
        return "F"
    dh = np.abs(b - home[body]).mean()
    dc = np.abs(b - content[body]).mean()
    if dh < 6 and dh < dc:
        return "H"
    if dc < 6:
        return "C"
    return "?"


names = [name(f) for f in frames]
runs = []
for n in names:
    if runs and runs[-1][0] == n:
        runs[-1][1] += 1
    else:
        runs.append([n, 1])
print(" ".join(f"{n}{c}" for n, c in runs))
# Content is there once it holds for 5 frames; the return starts after the last launcher frame before it.
first_c = next((i for i in range(len(names) - 4) if names[i:i + 5] == ["C"] * 5), None)
left = None
if first_c is not None:
    left = max((i for i in range(first_c) if names[i] == "H"), default=-1) + 1
    between = names[left:first_c]
    print("frames between the launcher and content:", len(between), "| flat:", between.count("F"), "| other:", between.count("?"),
          "| content before:", between.count("C"))
else:
    # No content held (a return that locked): everything after the last launcher frame.
    left = max((i for i, n in enumerate(names) if n == "H"), default=-1) + 1
    print("no content held | frames after the launcher:", len(names) - left, "| content among them:", names[left:].count("C"))
flat = [f[body].reshape(-1, 3).mean(axis=0) for f, n in zip(frames, names) if n == "F"]
if flat:
    print("flat color, first and last:", "#%02X%02X%02X" % tuple(int(round(v)) for v in flat[0]), "#%02X%02X%02X" % tuple(int(round(v)) for v in flat[-1]))
if len(sys.argv) > 4 and left is not None:
    pick = frames[max(0, left - 2): left + 70]
    cols = 18
    rows = (len(pick) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * (W + 2), rows * (H + 2)), (255, 0, 255))
    for i, f in enumerate(pick):
        sheet.paste(Image.fromarray(f.astype(np.uint8)), ((i % cols) * (W + 2), (i // cols) * (H + 2)))
    sheet.save(sys.argv[4])
