#!/usr/bin/env python3
"""Reads `adb shell dumpsys gfxinfo casa.nerds.lookout framestats` on stdin.

Prints what the system counted (frames, janky share, frame time percentiles), the main thread's
part of each frame, and when the frames were drawn, as bursts. The main thread's part runs from
the vsync a frame was due at to its hand-over to the render thread: a busy main thread shows
there, a slow GPU does not. Frames less than 120 ms apart make one burst (an animation, a
scroll); a gap is the screen at rest, so after one touch the end of the last burst is how long
the screen took to settle.
"""
import re
import sys

text = sys.stdin.read()


def summary(pattern):
    m = re.search(pattern, text)
    return m.group(1) if m else "?"


frames = []
for block in re.findall(r"---PROFILEDATA---\n(.*?)---PROFILEDATA---", text, re.S):
    rows = block.strip().split("\n")
    header = rows[0].split(",")
    if "IntendedVsync" not in header:
        continue
    due, queued, done = header.index("IntendedVsync"), header.index("SyncQueued"), header.index("FrameCompleted")
    for row in rows[1:]:
        cells = row.split(",")
        if len(cells) > done and int(cells[done]) > int(cells[due]):
            frames.append((int(cells[due]) / 1e6, int(cells[queued]) / 1e6, int(cells[done]) / 1e6))
frames.sort()

print("frames %s, janky %s%%" % (summary(r"Total frames rendered: (\d+)"), summary(r"Janky frames: \d+ \(([\d.]+)%\)")))
print("frame time p50 %s p90 %s p95 %s p99 %s ms" % tuple(summary(r"%dth percentile: (\d+)ms" % p) for p in (50, 90, 95, 99)))
if not frames:
    sys.exit(0)

main = sorted(queued - due for due, queued, _ in frames)


def percentile(p):
    return main[min(len(main) - 1, int(len(main) * p))]


print(
    "main thread p50 %.0f p90 %.0f p99 %.0f max %.0f ms, over 16.7 ms: %d of %d"
    % (percentile(0.5), percentile(0.9), percentile(0.99), main[-1], sum(m > 16.7 for m in main), len(main))
)

start = frames[0][0]
bursts = [[frames[0]]]
for frame in frames[1:]:
    if frame[0] - bursts[-1][-1][2] > 120:
        bursts.append([frame])
    else:
        bursts[-1].append(frame)
print("bursts: " + " | ".join("%.0f-%.0f ms (%d)" % (b[0][0] - start, b[-1][2] - start, len(b)) for b in bursts))
