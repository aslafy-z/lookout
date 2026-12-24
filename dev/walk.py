#!/usr/bin/env python3
"""Starts a release APK on an emulator and goes through the demo, to see that it runs once R8 has been over it.

    dev/walk.py <apk>

The unit tests run before R8 and the instrumented ones on the debug build: this is the only check of
the build that ships. It installs the APK (Lookout Dev, as CI builds it for a pull request) with a
clean state, explores the demo from the welcome, opens the tabs, a search, an object, a log, the
page of a Talos machine, the chart of an alert and what the demo has in trouble, and fails when a page
does not come or the app ends. It asks for one emulator, and touches no other device. A picture of each
page is left in walk/, and its words are printed with those one screen says twice.
The demo makes no TLS connection: what Bouncy Castle does is not seen here (docs/development.md).
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "casa.nerds.lookout.dev"
TIMEOUT = 90
PICTURES = Path("walk")


def adb(*args, check=True):
    return subprocess.run(["adb", "-e", *args], capture_output=True, check=check, timeout=120).stdout.decode(errors="replace")


def fail(why):
    crash = adb("logcat", "-d", "-b", "crash", check=False).strip()
    print(crash or "nothing in the crash log")
    print(f"::error::{why}")
    sys.exit(1)


def texts():
    """The texts of the app on screen with the middle of each; nothing when the screen cannot be read."""
    adb("shell", "rm", "-f", "/sdcard/walk.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/walk.xml", check=False)
    xml = adb("exec-out", "cat", "/sdcard/walk.xml", check=False)
    if not xml.startswith("<?xml"):
        return []
    found = []
    for node in ET.fromstring(xml).iter("node"):
        text = (node.get("text") or node.get("content-desc") or "").replace("\u200b", "")
        if text and node.get("package") == PACKAGE:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
            found.append((text, (x1 + x2) // 2, (y1 + y2) // 2))
    return found


def picture(name):
    """Keeps the screen as walk/<number>-<name>.png. The walk goes on without it when the screen cannot be taken."""
    PICTURES.mkdir(exist_ok=True)
    number = len(list(PICTURES.glob("*.png"))) + 1
    png = subprocess.run(["adb", "-e", "exec-out", "screencap", "-p"], capture_output=True, check=False, timeout=120).stdout
    if png.startswith(b"\x89PNG"):
        (PICTURES / f"{number:02}-{re.sub(r'[^a-z0-9]+', '-', name.lower()).strip('-')}.png").write_bytes(png)


def twice(screen):
    """The words that more than one text of the [screen] says: each line of a text, and what " · " parts in it."""
    said = [text for text, _, _ in screen]
    parts = {part.strip(" .") for text in said for line in text.split("\n") for part in line.split(" · ")}
    return {part: n for part in parts if len(part) > 11 and " " in part and (n := sum(part in text for text in said)) > 1}


def words(name, screen):
    """Prints the texts of the [screen] in a group of the log."""
    print(f"::group::{name}")
    for text, _, _ in screen:
        print("  " + text.replace("\n", "\n    "))
    print("::endgroup::")
    for part, n in sorted(twice(screen).items()):
        print(f"said {n} times: {part}", flush=True)


def wait(*wanted):
    """Waits until every text wanted is on screen; the app must still be the process that was started."""
    end = time.time() + TIMEOUT
    screen = []
    while time.time() < end:
        if adb("shell", "pidof", PACKAGE, check=False).strip() != pid:
            fail(f"the app ended before {wanted}")
        screen = texts()
        if all(any(w in text for text, _, _ in screen) for w in wanted):
            print("seen", *wanted, sep=" · ", flush=True)
            picture(wanted[0])
            words(" · ".join(wanted), screen)
            return screen
        time.sleep(1)
    fail(f"not on screen after {TIMEOUT} s: {wanted}, but {[text for text, _, _ in screen]}")


def tap(text, *then):
    """Taps the last text that says it, exactly (the tabs come after the page), then waits for what follows."""
    said = [(x, y) for found, x, y in wait(text) if found == text]
    if not said:
        fail(f"no '{text}' to tap")
    adb("shell", "input", "tap", *map(str, said[-1]))
    wait(*then)


def link(target, *then):
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{target}", PACKAGE)
    wait(*then)


def down(name, screens=2):
    """Goes down the page [name], which came, a screen at a time, to its end or for so many [screens]."""
    before = texts()
    for _ in range(screens):
        adb("shell", "input", "swipe", "540", "1500", "540", "500", "400")
        time.sleep(1)
        screen = texts()
        if [text for text, _, _ in screen] == [text for text, _, _ in before]:
            return
        picture(f"{name} further")
        words(f"{name}, further", screen)
        before = screen


if len(sys.argv) != 2:
    sys.exit(__doc__)
adb("uninstall", PACKAGE, check=False)
adb("install", sys.argv[1])
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity")
pid = adb("shell", "pidof", PACKAGE, check=False).strip()
if not pid:
    fail("the app did not start")
tap("Explore a demo cluster", "need you", "Keeps crashing")
tap("Events", "events")
tap("Machines", "Talos v")
tap("Browse", "Workloads")
link("object/deployment/monitoring/grafana", "Deployment", "Containers")
link("logs/home/home-assistant-0", "home-assistant")
link("object/Application.argoproj.io/argocd/home", "Application · argocd")
link("machine/worker-1", "worker-1", "System")
link("alert/a1c0de0000000001", "KubePersistentVolumeFillingUp", "What the rule measures", "fires when < 0.05")
# What the demo has in trouble: a card, its pods, its events.
for kind, namespace, name in [
    ("deployment", "media", "immich-machine-learning"),
    ("pod", "media", "immich-machine-learning-7d669cd878-gfmz7"),
    ("pod", "home", "frigate-7fc59d8d5b-8x7cg"),
    ("deployment", "home", "frigate"),
    ("job", "media", "library-backup-29944351"),
    ("cronjob", "media", "library-backup"),
    ("CertificateRequest.cert-manager.io", "home", "mqtt-3"),
    ("Application.argoproj.io", "argocd", "media"),
]:
    link(f"object/{kind}/{namespace}/{name}", name)
    down(name)
# One page of each kind the demo has.
for target in [
    "statefulset/home/home-assistant",
    "daemonset/logging/vlagent",
    "pod/home/home-assistant-0",
    "service/home/home-assistant",
    "service/gateway/cloudflared",
    "HTTPRoute.gateway.networking.k8s.io/media/jellyfin",
    "Gateway.gateway.networking.k8s.io/gateway/main",
    "TCPRoute.gateway.networking.k8s.io/home/mqtt",
    "PersistentVolumeClaim/databases/pg-main-1",
    "PersistentVolumeClaim/media/immich-library",
    "StorageClass.storage.k8s.io/ceph-block",
    "Certificate.cert-manager.io/home/mqtt",
    "Certificate.cert-manager.io/gateway/lab-wildcard",
    "Order.acme.cert-manager.io/home/mqtt-3-1041887230",
    "Challenge.acme.cert-manager.io/home/mqtt-3-1041887230-2210944817",
    "ClusterIssuer.cert-manager.io/letsencrypt",
    "Cluster.postgresql.cnpg.io/databases/pg-main",
    "Backup.postgresql.cnpg.io/databases/pg-main-daily-1",
    "CephCluster.ceph.rook.io/rook-ceph/rook-ceph",
    "CephBlockPool.ceph.rook.io/rook-ceph/replicapool",
    "Schedule.velero.io/velero/nightly",
    "Backup.velero.io/velero/nightly-20261207020001",
    "HorizontalPodAutoscaler.autoscaling/media/immich-server",
    "VerticalPodAutoscaler.autoscaling.k8s.io/media/immich-server",
    "PodDisruptionBudget.policy/media/immich-server",
    "NetworkPolicy.networking.k8s.io/media/immich-internal",
    "ResourceQuota/media/media",
    "LimitRange/media/media",
    "Namespace/media",
    "Secret/gateway/lab-wildcard-tls",
    "ConfigMap/home/frigate-config",
    "ServiceAccount/argocd/argocd-server",
    "PublishedApp.platform.example.com/media/radarr",
    "Provider.pkg.crossplane.io/provider-kubernetes",
    "AppProject.argoproj.io/argocd/homelab",
    "ApplicationSet.argoproj.io/argocd/homelab",
    "ResourceClaim.resource.k8s.io/media/jellyfin-57d65cfcc4-twcjx-gpu-8h4wz",
    "job/media/recyclarr-29944351",
    "cronjob/home/home-assistant-backup",
    "replicaset/argocd/argocd-server-5c68c47bbf",
]:
    name = target.split("/")[-1]
    link(f"object/{target}", name)
    time.sleep(2)
    down(target, 2)
# The system's own tools write there too: uiautomator crashes at times as it ends.
if f"Process: {PACKAGE}," in adb("logcat", "-d", "-b", "crash"):
    fail("the app crashed")
print("the release build runs")
