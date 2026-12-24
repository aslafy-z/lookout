#!/usr/bin/env python3
"""Takes a picture of every page of the demo, top to bottom, with what the screen says beside it.

    gallery.py --apk <apk> --mode phone|dark|large|tablet --part <n>/<of>

Saves build/shots/<mode>/<page>-<tab>-<n>.png and the uiautomator dump of the same moment (.xml).
A page that does not come is written in the log and the walk goes on.
"""
import argparse
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

import film
from film import PACKAGE, ROOT, adb

parser = argparse.ArgumentParser()
parser.add_argument("--apk", required=True)
parser.add_argument("--mode", default="phone")
parser.add_argument("--part", default="1/1")
args = parser.parse_args()
OUT = ROOT / "build/shots" / args.mode
OUT.mkdir(parents=True, exist_ok=True)

import base64
import json
import os
import shlex
DATA = json.loads((ROOT / "app/src/main/assets/demo/cluster.json").read_text())
CAPTURED = DATA["capturedAt"]
problems = []


def dump():
    adb("shell", "rm", "-f", "/sdcard/g.xml")
    adb("shell", "uiautomator", "dump", "/sdcard/g.xml", check=False)
    xml = adb("exec-out", "cat", "/sdcard/g.xml", check=False)
    return xml if xml.startswith("<?xml") else ""


def nodes(xml):
    if not xml:
        return []
    found = []
    for node in ET.fromstring(xml).iter("node"):
        if node.get("package") != PACKAGE:
            continue
        text = (node.get("text") or node.get("content-desc") or "").replace("\u200b", "")
        found.append((text, tuple(map(int, re.findall(r"\d+", node.get("bounds")))), node))
    return found


def said(xml):
    return [t for t, _, _ in nodes(xml) if t]


def settle(seconds=25):
    """Waits until the words on screen stay the same."""
    before, end = None, time.time() + seconds
    while time.time() < end:
        xml = dump()
        now = said(xml)
        if now and now == before:
            return xml
        before = now
        time.sleep(0.7)
    return dump()


def keep(name, xml=None):
    xml = xml or settle()
    (OUT / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    (OUT / f"{name}.xml").write_text(xml)
    print(name, flush=True)
    return xml


W, H = 0, 0


def swipe_up():
    x = W * 3 // 4 if W > H else W // 2
    adb("shell", "input", "swipe", str(x), str(H * 72 // 100), str(x), str(H * 28 // 100), "500")
    time.sleep(0.6)


def tap_at(b):
    adb("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))


def tap(text, near_bottom=False):
    hits = [b for t, b, _ in nodes(settle()) if t == text]
    if not hits:
        problems.append(f"no '{text}' to tap")
        print("::warning::", problems[-1], flush=True)
        return False
    tap_at(hits[-1] if near_bottom else hits[0])
    return True


def back():
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(0.6)


def pages(name, most):
    """The page from its top, one picture a screen, until it moves no more."""
    xml = keep(f"{name}-1")
    for n in range(2, most + 1):
        swipe_up()
        after = settle()
        if said(after) == said(xml):
            return
        xml = keep(f"{name}-{n}", after)


def link(target):
    film.set_clock(CAPTURED) if hasattr(film, "set_clock") else None
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", f"lookout://{target}", PACKAGE)
    time.sleep(1)


TABS = ["Resources", "Events", "YAML", "Instances", "Diff", "Pods", "System", "Conditions", "Files", "Rules"]


def tabs(xml):
    """The tabs of the page: what is in a tab role; the first is the one shown."""
    found = []
    for text, b, node in nodes(xml):
        if node.get("selected") in ("true", "false") and text and b[1] > H // 12 and b[3] < H * 88 // 100 and node.get("clickable") == "true":
            found.append((text, b))
    return found


def page(target, name, most=4, with_tabs=True):
    link(target)
    pages(name, most)
    if not with_tabs:
        return
    link(target)
    link("now")
    link(target)
    xml = settle()
    names = [t for t, _, node in nodes(xml) if any(t == w or t.startswith(w + " ") or t.startswith(w + ",") for w in TABS)]
    seen = set()
    for tab in names:
        short = tab.split()[0].strip(",").lower()
        if short in seen:
            continue
        seen.add(short)
        hits = [b for t, b, _ in nodes(dump()) if t == tab]
        if not hits:
            continue
        tap_at(hits[0])
        pages(f"{name}-{short}", 2)


def first(key, wanted=None):
    """The object of the demo of that list whose name starts with [wanted], else its first."""
    items = DATA["lists"].get(key, [])
    for o in items:
        if wanted is None or o["metadata"]["name"].startswith(wanted):
            return "/".join(p for p in (o["metadata"].get("namespace"), o["metadata"]["name"]) if p)
    return None


OBJECTS = [
    ("pod", "v1/pods", "immich-machine-learning", 5), ("pod", "v1/pods", "jellyfin", 5), ("deployment", "apps/v1/deployments", "immich-machine-learning", 5),
    ("deployment", "apps/v1/deployments", "immich-server", 5), ("statefulset", "apps/v1/statefulsets", "home-assistant", 4), ("daemonset", "apps/v1/daemonsets", "node-exporter", 4),
    ("replicaset", "apps/v1/replicasets", "immich-server", 3), ("job", "batch/v1/jobs", "library-backup", 4), ("cronjob", "batch/v1/cronjobs", "library-backup", 4),
    ("service", "v1/services", "immich-machine-learning", 3), ("configmap", "v1/configmaps", "argocd-cm", 3), ("secret", "v1/secrets", "lab-wildcard-tls", 3),
    ("persistentvolumeclaim", "v1/persistentvolumeclaims", "pg-main-1", 3), ("persistentvolume", "v1/persistentvolumes", None, 3), ("serviceaccount", "v1/serviceaccounts", None, 2),
    ("namespace", "v1/namespaces", "media", 5), ("resourcequota", "v1/resourcequotas", None, 2), ("limitrange", "v1/limitranges", None, 2),
    ("horizontalpodautoscaler", "autoscaling/v2/horizontalpodautoscalers", None, 3), ("poddisruptionbudget", "policy/v1/poddisruptionbudgets", None, 2),
    ("storageclass", "storage.k8s.io/v1/storageclasses", None, 2), ("clusterrole", "rbac.authorization.k8s.io/v1/clusterroles", "edit", 3),
    ("clusterrolebinding", "rbac.authorization.k8s.io/v1/clusterrolebindings", None, 2), ("rolebinding", "rbac.authorization.k8s.io/v1/rolebindings", None, 2),
    ("priorityclass", "scheduling.k8s.io/v1/priorityclasses", None, 2),
    ("NetworkPolicy.networking.k8s.io", "networking.k8s.io/v1/networkpolicies", "pg-main", 3), ("CiliumNetworkPolicy.cilium.io", "cilium.io/v2/ciliumnetworkpolicies", None, 3),
    ("EndpointSlice.discovery.k8s.io", "discovery.k8s.io/v1/endpointslices", None, 2),
    ("CustomResourceDefinition.apiextensions.k8s.io", "apiextensions.k8s.io/v1/customresourcedefinitions", "certificates", 3),
    ("APIService.apiregistration.k8s.io", "apiregistration.k8s.io/v1/apiservices", "v1beta1.metrics", 2),
    ("ResourceClaim.resource.k8s.io", "resource.k8s.io/v1/resourceclaims", None, 2), ("ResourceSlice.resource.k8s.io", "resource.k8s.io/v1/resourceslices", None, 2),
    ("DeviceClass.resource.k8s.io", "resource.k8s.io/v1/deviceclasses", None, 2),
    ("Application.argoproj.io", "argoproj.io/v1alpha1/applications", "home", 4), ("Application.argoproj.io", "argoproj.io/v1alpha1/applications", "media", 4),
    ("ApplicationSet.argoproj.io", "argoproj.io/v1alpha1/applicationsets", None, 3), ("AppProject.argoproj.io", "argoproj.io/v1alpha1/appprojects", None, 3),
    ("VerticalPodAutoscaler.autoscaling.k8s.io", "autoscaling.k8s.io/v1/verticalpodautoscalers", "immich-server", 3),
    ("CephCluster.ceph.rook.io", "ceph.rook.io/v1/cephclusters", None, 4), ("CephBlockPool.ceph.rook.io", "ceph.rook.io/v1/cephblockpools", "replicapool", 3),
    ("CephFilesystem.ceph.rook.io", "ceph.rook.io/v1/cephfilesystems", None, 3),
    ("Certificate.cert-manager.io", "cert-manager.io/v1/certificates", "mqtt", 3), ("Certificate.cert-manager.io", "cert-manager.io/v1/certificates", "lab-wildcard", 3),
    ("CertificateRequest.cert-manager.io", "cert-manager.io/v1/certificaterequests", None, 2), ("ClusterIssuer.cert-manager.io", "cert-manager.io/v1/clusterissuers", None, 2),
    ("Gateway.gateway.networking.k8s.io", "gateway.networking.k8s.io/v1/gateways", None, 4), ("HTTPRoute.gateway.networking.k8s.io", "gateway.networking.k8s.io/v1/httproutes", "jellyfin", 3),
    ("GRPCRoute.gateway.networking.k8s.io", "gateway.networking.k8s.io/v1/grpcroutes", None, 3), ("GatewayClass.gateway.networking.k8s.io", "gateway.networking.k8s.io/v1/gatewayclasses", None, 2),
    ("PublishedApp.platform.example.com", "platform.example.com/v1alpha1/publishedapps", "grafana", 3), ("PublishedApp.platform.example.com", "platform.example.com/v1alpha1/publishedapps", "radarr", 3),
    ("Object.kubernetes.m.crossplane.io", "kubernetes.m.crossplane.io/v1alpha1/objects", None, 3), ("Client.openidclient.keycloak.m.crossplane.io", "openidclient.keycloak.m.crossplane.io/v1alpha1/clients", None, 3),
    ("Composition.apiextensions.crossplane.io", "apiextensions.crossplane.io/v1/compositions", None, 3), ("CompositeResourceDefinition.apiextensions.crossplane.io", "apiextensions.crossplane.io/v2/compositeresourcedefinitions", None, 3),
    ("Provider.pkg.crossplane.io", "pkg.crossplane.io/v1/providers", None, 3), ("Function.pkg.crossplane.io", "pkg.crossplane.io/v1/functions", None, 2),
    ("VMAgent.operator.victoriametrics.com", "operator.victoriametrics.com/v1beta1/vmagents", None, 3), ("VMSingle.operator.victoriametrics.com", "operator.victoriametrics.com/v1beta1/vmsingles", None, 3),
    ("VMRule.operator.victoriametrics.com", "operator.victoriametrics.com/v1beta1/vmrules", "kubernetes-apps", 3), ("VMAlertmanager.operator.victoriametrics.com", "operator.victoriametrics.com/v1beta1/vmalertmanagers", None, 3),
    ("Cluster.postgresql.cnpg.io", "postgresql.cnpg.io/v1/clusters", None, 4), ("Backup.postgresql.cnpg.io", "postgresql.cnpg.io/v1/backups", None, 2),
    ("Backup.velero.io", "velero.io/v1/backups", "nightly-20261207", 4), ("Schedule.velero.io", "velero.io/v1/schedules", "nightly", 3),
    ("BackupStorageLocation.velero.io", "velero.io/v1/backupstoragelocations", None, 2), ("PodVolumeBackup.velero.io", "velero.io/v1/podvolumebackups", None, 2),
]


def sheet(name, *taps):
    """Opens what the taps lead to, takes it, and leaves with Back."""
    for text in taps:
        if not tap(text):
            return
        time.sleep(1.2)
    pages(name, 3)
    back()
    back()


def tour():
    link("now")
    pages("tab-now", 4)
    for tab in ("Events", "Machines", "Browse", "Settings"):
        link("now")
        if tap(tab, near_bottom=True):
            time.sleep(2)
            back() if tab == "Browse" and "mInputShown=true" in adb("shell", "dumpsys", "input_method") else None
            pages(f"tab-{tab.lower()}", 5)
    for query in ("cluster", "ns:media", "is:failing", "immich", "certifcate", "kind:pod%sns:media", "image:postgres", "zzzz"):
        link("now")
        if tap("Browse", near_bottom=True):
            time.sleep(1)
            hits = [b for t, b, n in nodes(settle()) if "Name, kind or namespace" in t]
            if hits:
                tap_at(hits[0])
                adb("shell", "input", "text", query)
                time.sleep(3)
                if "mInputShown=true" in adb("shell", "dumpsys", "input_method"):
                    back()
                pages("search-" + re.sub(r"\W+", "_", query), 2)
    page("alerts", "alerts", 3, False)
    page("kind/Certificate.cert-manager.io", "kind-certificate", 2, False)
    page("explain/deployment", "explain-deployment", 2, False)
    page("machine/worker-1", "machine-worker", 5)
    page("machine/cp-1", "machine-cp", 4)
    page("object/Release.helm.sh/releases", "helm-releases", 2, False)
    page("object/Release.helm.sh/monitoring/uptime-kuma", "helm-failed", 3)
    page("object/Release.helm.sh/home/homepage", "helm-release", 3)
    ml, jelly = first("v1/pods", "immich-machine-learning"), first("v1/pods", "jellyfin")
    page(f"logs/{ml}", "logs-crash", 1, False)
    page(f"logs/{jelly}", "logs-pod", 1, False)
    sheet("logs-menu", "More actions")
    link("object/deployment/media/immich-server")
    sheet("menu-deployment", "More actions")
    link("object/deployment/media/immich-server")
    sheet("sheet-scale", "More actions", "Scale")
    link("object/deployment/monitoring/grafana")
    sheet("sheet-restart", "Restart")
    link("object/deployment/monitoring/grafana")
    sheet("sheet-delete", "More actions", "Delete")
    link("object/deployment/monitoring/grafana")
    sheet("menu-edit", "Edit")
    link("object/deployment/monitoring/grafana")
    sheet("form-deployment", "Edit", "All its fields")
    link("object/service/media/jellyfin")
    sheet("form-service", "Edit", "All its fields")
    link("machine/worker-1")
    sheet("menu-machine", "More actions")
    link("machine/worker-1")
    sheet("sheet-drain", "More actions", "Drain")
    link("now")
    if tap("Browse", near_bottom=True):
        time.sleep(1)
        sheet("create-kind", "New")
    link("now")
    if tap("Settings", near_bottom=True):
        time.sleep(1)
        sheet("cluster-page", "lookout-demo")


def share(text):
    """Hands a config to Lookout, as another app does. In quotes for the shell of the device."""
    adb("shell", "am", "start", "-a", "android.intent.action.SEND", "-t", "text/plain", "-n", f"{PACKAGE}/casa.nerds.lookout.ImportActivity", "--es", "android.intent.extra.TEXT", shlex.quote(text))
    time.sleep(2)


# The clock of the emulator is the demo's.
NOW = film.millis(CAPTURED) // 1000


def token(ends):
    """A made-up ServiceAccount token that ends in that many seconds."""
    part = lambda d: base64.urlsafe_b64encode(json.dumps(d).encode()).decode().rstrip("=")
    return ".".join((part({"alg": "RS256"}), part({"iat": NOW - 86400, "exp": NOW + ends, "sub": "system:serviceaccount:default:viewer"}), "c2lnbmF0dXJl"))


def kubeconfig(*contexts):
    """Contexts as (name, server, user): nothing answers on these ports of the runner."""
    return json.dumps({
        "apiVersion": "v1", "kind": "Config", "current-context": contexts[0][0],
        "contexts": [{"name": n, "context": {"cluster": n, "user": n}} for n, _, _ in contexts],
        "clusters": [{"name": n, "cluster": {"server": s, "insecure-skip-tls-verify": True}} for n, s, _ in contexts],
        "users": [{"name": n, "user": u} for n, _, u in contexts],
    })


SEVERAL = [
    ("homelab", "https://10.0.2.2:6443", {"token": token(40 * 86400)}), ("staging", "https://10.0.2.2:6444", {"token": token(5 * 3600)}),
    ("client-prod", "https://10.0.2.2:6445", {"token": token(-3600)}),
    ("cloud", "https://10.0.2.2:6446", {"exec": {"apiVersion": "client.authentication.k8s.io/v1beta1", "command": "aws", "args": ["eks", "get-token", "--cluster-name", "cloud", "--region", "eu-west-3"]}}),
]


def again(*extras):
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity", "--es", "demo_now", CAPTURED, *extras)
    time.sleep(5)


def flows():
    """What a person goes through around the pages: configs that come in, clusters that do not answer, the demo's other days."""
    for name, extras in (("quiet", ("--ez", "demo_quiet", "true")), ("down", ("--ez", "demo_down", "true"))):
        again(*extras)
        pages(f"now-{name}", 4)
        for tab in ("Machines", "Events"):
            link("now")
            if tap(tab, near_bottom=True):
                time.sleep(2)
                pages(f"{name}-{tab.lower()}", 2)
        if name == "down":
            page("machine/worker-1", "down-machine", 4)
            page("machine/cp-1", "down-cp", 3)
            page("object/deployment/media/immich-server", "down-deployment", 2)
    again("--ez", "demo_down", "false", "--ez", "demo_quiet", "false")
    share("not a config")
    pages("import-nothing", 1)
    back()
    film.set_clock(CAPTURED)
    share(kubeconfig(*SEVERAL))
    pages("import-several", 3)
    for text in ("Add", "Add all"):
        if any(t == text for t in said(settle())):
            tap(text)
            break
    time.sleep(4)
    if PACKAGE not in film.front():
        film.unlock(os.environ["LOOKOUT_PIN"])
        time.sleep(3)
    pages("import-after", 3)
    for n in range(3):
        back()
    adb("shell", "am", "start", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity")
    time.sleep(2)
    pages("import-then", 3)
    if tap("Settings", near_bottom=True):
        time.sleep(2)
        pages("settings-several", 5)
        for cluster in ("homelab", "staging", "client-prod", "cloud"):
            if tap(cluster):
                time.sleep(6)
                pages(f"cluster-{cluster}", 4)
                back()
                time.sleep(1)
    share(kubeconfig(*SEVERAL[:2]))
    pages("import-again", 3)
    back()


def start():
    adb("install", "-r", args.apk)
    for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale", "auto_time", "auto_time_zone"):
        adb("shell", "settings", "put", "global", key, "0")
    adb("shell", "cmd", "alarm", "set-timezone", "UTC")
    adb("shell", "cmd", "uimode", "night", "yes" if args.mode == "dark" else "no")
    if args.mode == "large":
        adb("shell", "settings", "put", "system", "font_scale", "1.6")
    adb("shell", "pm", "clear", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/casa.nerds.lookout.MainActivity", "--es", "demo_now", CAPTURED)
    keep("intro")
    tap("Explore a demo cluster")
    time.sleep(6)


W, H = map(int, adb("shell", "wm", "size").split()[-1].split("x"))
if args.mode == "tablet" and W < H:
    W, H = H, W
part, of = (0, 0) if args.part == "flows" else map(int, args.part.split("/"))
start()
if of == 0:
    flows()
elif part == 1:
    tour()
else:
    mine = [o for i, o in enumerate(OBJECTS) if i % (of - 1) == part - 2]
    for kind, key, wanted, most in mine:
        name = first(key, wanted)
        if not name:
            problems.append(f"no {kind} {wanted}")
            continue
        # An artifact takes no ":" in a file name, which the name of an object may hold.
        file = re.sub(r"[^\w.-]", "_", f"{kind.split('.')[0].lower()}-{name.split('/')[-1][:24]}")
        try:
            page(f"object/{kind}/{name}", file, most)
        except Exception as e:
            problems.append(f"{file}: {e}")
            print("::warning::", problems[-1], flush=True)
crash = adb("logcat", "-d", "-b", "crash")
if f"Process: {PACKAGE}," in crash:
    print(crash)
    problems.append("the app crashed")
print("\n".join(problems) or "no problem")
