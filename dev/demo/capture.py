#!/usr/bin/env python3
"""Captures lookout-demo (mise run dev:talos, mise run dev:demo) as the demo cluster of the app.

Reads the cluster through `kubectl proxy`, as Lookout reads it, and writes what the in-app demo
answers with to app/src/main/assets/demo/cluster.json: discovery, every listable kind, the
pod table, a few log lines per container, the alerts and silences of the Alertmanager, and
what each kubelet's stats/summary tells of the claims' volumes (see kubelets). The lines the
log store kept of the runs a kubelet no longer has are made from the run before the current
one (see history). The status of
each autoscaler, disruption budget and quota is made from the pods held, and each VPA's from
VPA_RECOMMENDATIONS (see policies). The tracking annotation of Argo CD is put on what each
Application lists (see tracked). The homelab runs no Crossplane and its machines have no GPU: those
of the demo are written by hand (see acme.py, crossplane.py, devices.py, reports.py and rollouts.py).

Scrubbed on the way: managed fields, last-applied annotations, CA bundles, the variable that
tells a stand-in which application to play (STANDIN_APP), machine ids, node
images, certificates of ConfigMaps, and every value of every Secret, which becomes an obvious
fake, but the release a Secret of Helm holds: that one keeps what the Helm screens read of it
(see helm_release), and the certificate of a TLS Secret, which is made for the demo (see tls.py). What the kubelet of a machine in Docker reads from the host becomes the
machine's own (see own_node): its capacity, its disk, its kernel and swap, and the processors
Go programs count in their logs. Left out: leases (they change every few seconds), certificate
signing requests, the schemas of CRDs (dev/demo/schemas.py writes them from
upstream), the warnings about the disk of the host, and the Service of the metric
store, whose queries are bound to a time range that canned answers cannot follow
(the Service of the log store stays: the demo answers its queries from the lines held). The
capture fails when it holds the name of this host or of the person running
it, or one of the host's figures (see check).

Run from the repository root; KUBECONFIG is never read, only the demo's own kubeconfig. With
--rewrite no cluster is read: the cluster.json held goes through the same rewrite and check.
"""
import base64
import gzip
import hashlib
import json
import os
import re
import socket
import subprocess
import sys
import time
import uuid
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

import acme
import crossplane
import devices
import reports
import rollouts
import tls

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/main/assets/demo/cluster.json"
KUBECONFIG = Path(os.environ.get("LOOKOUT_DEMO_DIR", Path.home() / ".talos/lookout-demo")) / "kubeconfig"
CONTEXT = "admin@lookout-demo"

AGGREGATED = "application/json;g=apidiscovery.k8s.io;v=v2;as=APIGroupDiscoveryList,application/json"
TABLE = "application/json;as=Table;v=v1;g=meta.k8s.io,application/json"

# Lists left out whole: they change every few seconds, or hold key material of the cluster.
SKIPPED = {"coordination.k8s.io/v1/leases", "certificates.k8s.io/v1/certificatesigningrequests", "events.k8s.io/v1/events"}
# The Service of the metric store: its queries name a time range a canned answer cannot follow.
DROPPED_SERVICES = {("monitoring", "vmsingle-lookout")}
ALERTMANAGER = ("monitoring", "alertmanager-operated", 9093)
LOG_LINES = 25
SYSTEM_LOG_LINES = 8
NORMAL_EVENTS = 200
HELM_RELEASE = "helm.sh/release.v1"
# A value of a release under a key that names a credential becomes an obvious fake.
CREDENTIAL = re.compile(r"token|password|passwd|secret|credential|key", re.IGNORECASE)
# Warnings about the disk of the host the machines run on, which a homelab would not show.
HOST_EVENTS = {"FreeDiskSpaceFailed", "ImageGCFailed"}
# The kernel each Talos release ships, as `uname -r` gives it on a machine: a machine in Docker
# reports the host's. A release missing here stops the capture: add it from its release notes.
TALOS_KERNELS = {"v1.14.6": "6.18.63-talos"}
# The disk of a machine, in bytes: a control plane has a small NVMe drive, a worker one of
# these, picked by its name. EPHEMERAL, the filesystem of /var, takes all of it but the GiB of
# the other partitions of Talos.
CONTROL_PLANE_DISK = 256_060_514_304
WORKER_DISKS = (512_110_190_592, 1_000_204_886_016)
TALOS_PARTITIONS = 1 << 30
# How full the volume of a claim is, in percent: the volumes of the demo homelab are host paths
# in Docker, which a kubelet measures as the host's disk, so each claim reports a fill of its
# own size instead. Two need a person: the photo library filling up, a database nearly full.
# Any other claim takes one between FILL_LOW and FILL_HIGH, from its name.
VOLUME_FILLS = {("media", "immich-library"): 91.3, ("databases", "pg-main-1"): 96.2}
FILL_LOW, FILL_HIGH = 12, 64
# The expression of the rule behind an alert of the demo, by its name: Prometheus puts it in the
# address of the alert, where the stand-in of the homelab puts none. The page of the alert charts it.
ALERT_RULES = {"KubePersistentVolumeFillingUp": "kubelet_volume_stats_available_bytes / kubelet_volume_stats_capacity_bytes < 0.05"}
# What ext4 keeps for itself of a volume, and the bytes it gives each inode.
FILESYSTEM_SHARE = 0.984
BYTES_PER_INODE = 16384
# The CPU each autoscaler of the homelab reads, in percent of what its pods ask for: the demo
# has no metrics-server, so an autoscaler reports this load instead. Immich's server is held at
# its maximum past its target. An autoscaler missing here stops the capture.
AUTOSCALER_LOADS = {("media", "immich-server"): 92}
# How long before the capture the autoscalers last scaled and the conditions of the autoscalers
# and budgets last moved: after the homelab was made.
AUTOSCALER_SETTLED = timedelta(minutes=8)
# The kinds of the homelab's manifests a capture older than them is brought up to (see policies).
POLICY_LISTS = {
    "HorizontalPodAutoscaler": "autoscaling/v2/horizontalpodautoscalers",
    "PodDisruptionBudget": "policy/v1/poddisruptionbudgets",
    "ResourceQuota": "v1/resourcequotas",
    "LimitRange": "v1/limitranges",
    "VerticalPodAutoscaler": "autoscaling.k8s.io/v1/verticalpodautoscalers",
}
# What each VerticalPodAutoscaler of the homelab recommends, by container, and whether it says its
# confidence is low: the demo runs no recommender. A VPA missing here stops the capture.
VPA_RECOMMENDATIONS = {
    ("media", "immich-server"): (
        {"immich-server": {"lowerBound": {"cpu": "400m", "memory": "1536Mi"}, "target": {"cpu": "750m", "memory": "2662Mi"}, "upperBound": {"cpu": "1800m", "memory": "4Gi"}, "uncappedTarget": {"cpu": "750m", "memory": "2662Mi"}}},
        False,
    ),
    ("home", "home-assistant"): (
        {"home-assistant": {"lowerBound": {"cpu": "60m", "memory": "900Mi"}, "target": {"cpu": "120m", "memory": "1434Mi"}, "upperBound": {"cpu": "900m", "memory": "3Gi"}, "uncappedTarget": {"cpu": "120m", "memory": "1434Mi"}}},
        True,
    ),
}
# The kinds of the VPA's group as discovery serves the schemaless CRDs of dev/fixtures/lib.sh: a
# capture older than the homelab's VPAs is brought up to them (see vpa_discovery).
VPA_GROUP = "autoscaling.k8s.io"
VPA_KINDS = [("VerticalPodAutoscaler", "verticalpodautoscalers", True), ("VerticalPodAutoscalerCheckpoint", "verticalpodautoscalercheckpoints", False)]
WORKLOAD_LISTS = {"Deployment": "apps/v1/deployments", "StatefulSet": "apps/v1/statefulsets"}


def proxy():
    """kubectl proxy on a free port, for the requests that need an Accept header of their own."""
    process = subprocess.Popen(["kubectl", "--kubeconfig", str(KUBECONFIG), "--context", CONTEXT, "proxy", "--port=0"], stdout=subprocess.PIPE, text=True)
    line = process.stdout.readline()
    port = re.search(r":(\d+)", line)
    if not port:
        process.kill()
        sys.exit(f"kubectl proxy did not start: {line}")
    return process, f"http://127.0.0.1:{port.group(1)}"


def get(base, path, accept="application/json", text=False):
    request = urllib.request.Request(base + path, headers={"Accept": accept})
    for attempt in range(10):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                body = response.read().decode()
            return body if text else json.loads(body)
        except urllib.error.HTTPError as e:
            # A young cluster's priority and fairness turns a quick series of lists away for a moment.
            if e.code != 429 or attempt == 9:
                raise
            time.sleep(1 + attempt)


def scrub(value):
    """Drops what is noise or key material anywhere in an object: managed fields, CA bundles, last-applied copies, and the stand-in's own variable."""
    if isinstance(value, dict):
        out = {}
        for key, item in value.items():
            if key in ("managedFields", "caBundle"):
                continue
            if key == "annotations" and isinstance(item, dict):
                item = {k: v for k, v in item.items() if k != "kubectl.kubernetes.io/last-applied-configuration"}
            if key == "env" and isinstance(item, list):
                item = [v for v in item if not (isinstance(v, dict) and v.get("name") == "STANDIN_APP")]
                if not item:
                    continue
            out[key] = scrub(item)
        return out
    if isinstance(value, list):
        return [scrub(item) for item in value]
    return value


def fake_secret(obj):
    """Every value of a Secret becomes an obvious fake, named after its key."""
    data = obj.get("data") or {}
    obj["data"] = {key: base64.b64encode(f"demo-fake-{key.replace('.', '-')}".encode()).decode() for key in data}
    obj.pop("stringData", None)
    return obj


def fake_values(value, key=""):
    if isinstance(value, dict):
        return {k: fake_values(v, k) for k, v in value.items()}
    if isinstance(value, list):
        return [fake_values(v, key) for v in value]
    if isinstance(value, str) and CREDENTIAL.search(key):
        return f"demo-fake-{key}"
    return value


def manifest_heads(manifest):
    """Each object of a rendered manifest as its apiVersion, kind and metadata, which is what the
    release page lists: the data of a Secret or a ConfigMap and every spec are left out."""
    docs = []
    for doc in re.split(r"(?m)^---[ \t]*$", manifest):
        kept, in_metadata = [], False
        for line in doc.splitlines():
            if not line.strip() or line.lstrip().startswith("#"):
                continue
            if not line.startswith((" ", "-")):
                in_metadata = line.startswith("metadata:")
                if in_metadata or line.startswith(("apiVersion:", "kind:")):
                    kept.append(line)
            elif in_metadata:
                kept.append(line)
        if kept:
            docs.append("\n".join(kept))
    return "".join(f"---\n{doc}\n" for doc in docs)


def utc(text):
    """A time as Helm writes it, with the offset of the machine it ran on, as UTC to the second."""
    if not text:
        return text
    plain = re.sub(r"\.\d+", "", text)
    return datetime.fromisoformat(plain.replace("Z", "+00:00")).astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def helm_release(secret):
    """The release a Secret of Helm stores, cut to what the Helm screens read: its name, revision,
    status, description, notes and times, the name and versions of its chart, the values given
    (credentials faked) and the objects of its manifest. The chart's templates, files, default
    values and schema and the hooks are left out. Encoded back as Helm does: gzip, base64, and
    the API server's base64. Gives the release kept, for the check of the capture."""
    stored = base64.b64decode(base64.b64decode(secret["data"]["release"]))
    release = json.loads(gzip.decompress(stored) if stored[:3] == b"\x1f\x8b\x08" else stored)
    info = release.get("info") or {}
    chart = (release.get("chart") or {}).get("metadata") or {}
    kept = {
        "name": release.get("name"),
        "namespace": release.get("namespace"),
        "version": release.get("version"),
        "info": {
            "status": info.get("status", ""),
            "description": info.get("description", ""),
            "notes": info.get("notes", ""),
            "first_deployed": utc(info.get("first_deployed")),
            "last_deployed": utc(info.get("last_deployed")),
        },
        "chart": {"metadata": {k: chart[k] for k in ("apiVersion", "name", "version", "appVersion") if k in chart}},
        "config": fake_values(release.get("config") or {}),
        "manifest": manifest_heads(release.get("manifest", "")),
    }
    text = json.dumps(kept, separators=(",", ":"), sort_keys=True)
    encoded = base64.b64encode(gzip.compress(text.encode(), mtime=0)).decode()
    secret["data"] = {"release": base64.b64encode(encoded.encode()).decode()}
    return text


def no_certificates(obj):
    data = obj.get("data") or {}
    obj["data"] = {key: ("demo: certificate left out" if "-----BEGIN" in value else value) for key, value in data.items()}
    return obj


def plain_node(obj):
    info = obj.get("status", {}).get("nodeInfo", {})
    name = obj["metadata"]["name"]
    for key in ("machineID", "systemUUID", "bootID"):
        if key in info:
            info[key] = f"demo-{name}-{key.lower()}"
    obj.get("status", {}).pop("images", None)
    return own_node(obj)


def disk(name):
    """The size of the EPHEMERAL filesystem of the machine [name], in bytes, the same at every run."""
    size = CONTROL_PLANE_DISK if name.startswith("cp-") else WORKER_DISKS[hashlib.sha256(name.encode()).digest()[0] % len(WORKER_DISKS)]
    return (size - TALOS_PARTITIONS) // 4096 * 4096


def own_node(obj):
    """A Node as a machine of its own reports it: its capacity is what it allocates (the kubelet
    in Docker counts the host's processors and memory), its disk is its own, its kernel the one
    its Talos ships, and the host's swap is gone. A Node passed twice comes out the same."""
    status = obj.get("status", {})
    allocatable = status.get("allocatable", {})
    allocatable["ephemeral-storage"] = str(disk(obj["metadata"]["name"]))
    status["capacity"] = {**status.get("capacity", {}), **allocatable}
    info = status.get("nodeInfo", {})
    release = re.fullmatch(r"Talos \((v[\d.]+)\)", info.get("osImage", ""))
    if not release or release.group(1) not in TALOS_KERNELS:
        sys.exit(f"no kernel known for {info.get('osImage')!r}: add its release to TALOS_KERNELS")
    info["kernelVersion"] = TALOS_KERNELS[release.group(1)]
    info.pop("swap", None)
    return obj


def own_logs(logs, pods, nodes):
    """A Go program that logs the processors it uses (GOMAXPROCS) counts those of the machine its pod runs on."""
    cores = {n["metadata"]["name"]: n["status"]["allocatable"]["cpu"] for n in nodes}
    node_of = {(p["metadata"]["namespace"], p["metadata"]["name"]): p["spec"].get("nodeName") for p in pods}
    out = {}
    for key, text in logs.items():
        ns, name = key.split("/")[:2]
        count = cores.get(node_of.get((ns, name)))
        out[key] = re.sub(r"GOMAXPROCS=\d+", f"GOMAXPROCS={count}", text) if count else text
    return out


def restart_delay(restart):
    """The seconds the kubelet waits before the [restart]th restart of a container: none, then 10 doubled each time, 300 at most."""
    return 0 if restart < 2 else min(10 * 2 ** (restart - 2), 300)


def at(time, moved):
    """[time] as the API server writes one, [moved] seconds later, its fraction kept as written."""
    then = datetime.strptime(time[:19], "%Y-%m-%dT%H:%M:%S") + timedelta(seconds=moved)
    return then.strftime("%Y-%m-%dT%H:%M:%S") + time[19:]


def run_at(text, moved):
    """The lines of a run as it wrote them [moved] seconds later: the time of each line, and that time where the line itself tells it (the formats of dev/demo/standin)."""
    told = ("%m/%d/%y %H:%M:%S", "%Y-%m-%dT%H:%M:%S.000Z", "%m%d %H:%M:%S.000000", "%Y/%m/%d %H:%M:%S", "%s")
    out = []
    for line in text.splitlines():
        time, _, said = line.partition(" ")
        was = datetime.strptime(time[:19], "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc)
        for form in told:
            said = said.replace(was.strftime(form), (was + timedelta(seconds=moved)).strftime(form))
        out.append(f"{at(time, moved)} {said}")
    return "\n".join(out) + "\n"


def history(logs, pods):
    """What the log store kept of a container that restarted, beyond the two runs its kubelet
    still has: each earlier run of this pod, by `namespace/pod/container`, oldest first. The
    store itself is not read, its answers being bound to the time of the question: a stand-in
    writes the same lines at every run, so each earlier run is the run before the current one,
    written when the kubelet's restart delays say it started, and never before the pod did."""
    out = {}
    for pod in pods:
        ns, name = pod["metadata"]["namespace"], pod["metadata"]["name"]
        status = pod.get("status", {})
        for container in (status.get("initContainerStatuses") or []) + (status.get("containerStatuses") or []):
            last = container.get("lastState", {}).get("terminated")
            text = logs.get(f"{ns}/{name}/{container['name']}/previous")
            if not last or not text or not status.get("startTime"):
                continue
            seconds = lambda time: datetime.fromisoformat(time.replace("Z", "+00:00")).timestamp()
            # The run that ended last is the one before the current run, or the last one when none runs now.
            run = container["restartCount"] + (0 if "running" in container.get("state", {}) else 1)
            lasted = seconds(last["finishedAt"]) - seconds(last["startedAt"])
            moved, runs = 0, []
            while run > 1:
                moved -= restart_delay(run - 1) + lasted
                run -= 1
                if seconds(last["startedAt"]) + moved < seconds(status["startTime"]):
                    break
                runs.insert(0, run_at(text, moved))
            if runs:
                out[f"{ns}/{name}/{container['name']}"] = "".join(runs)
    return out


def quantity(text):
    """A storage quantity of a claim (20Gi, 4Ti, 500M) in bytes."""
    units = {"Ki": 1 << 10, "Mi": 1 << 20, "Gi": 1 << 30, "Ti": 1 << 40, "Pi": 1 << 50, "k": 10**3, "M": 10**6, "G": 10**9, "T": 10**12, "P": 10**15}
    match = re.fullmatch(r"(\d+)([A-Za-z]*)", text)
    if not match or match.group(2) not in units and match.group(2):
        sys.exit(f"no size known for {text!r}")
    return int(match.group(1)) * units.get(match.group(2), 1)


def millicores(text):
    """A CPU quantity (500m, 2) in thousandths of a core."""
    return int(text[:-1]) if text.endswith("m") else int(float(text) * 1000)


def cores_text(millis):
    """Thousandths of a core as the API server writes them: whole cores bare, the rest in m."""
    return str(millis // 1000) if millis % 1000 == 0 else f"{millis}m"


def bytes_text(n):
    """Bytes as the API server writes a sum of binary quantities: the largest unit that holds it whole."""
    for unit, size in (("Ti", 1 << 40), ("Gi", 1 << 30), ("Mi", 1 << 20), ("Ki", 1 << 10)):
        if n and n % size == 0:
            return f"{n // size}{unit}"
    return str(n)


def live(pod):
    """A pod a quota still counts and a budget may still expect: not ended."""
    return pod.get("status", {}).get("phase") not in ("Succeeded", "Failed")


def ready(pod):
    conditions = pod.get("status", {}).get("conditions") or []
    return pod.get("status", {}).get("phase") == "Running" and any(c["type"] == "Ready" and c["status"] == "True" for c in conditions)


def selects(selector, labels):
    """Whether a selector of matchLabels picks these labels; any other form stops the capture."""
    if set(selector) - {"matchLabels"}:
        sys.exit(f"no reading of the selector {selector}: use matchLabels in the homelab's budgets")
    return all(labels.get(k) == v for k, v in (selector.get("matchLabels") or {}).items())


def container_sum(pods, field, resource, parse):
    return sum(parse(((c.get("resources") or {}).get(field) or {}).get(resource, "0")) for p in pods for c in p["spec"]["containers"])


def homelab_policies(lists):
    """The autoscalers, budgets, quotas and limit ranges of the homelab's manifests the lists
    lack, as the API server holds them (with the defaults it sets on an autoscaler's behavior):
    a rewrite brings a capture made before them up to the manifests. Their ids come from their
    names, their age from their namespace's, the same at every run."""
    try:
        import yaml
    except ImportError:
        sys.exit("reading the homelab's manifests needs PyYAML (pip install pyyaml)")
    namespaces = {n["metadata"]["name"]: n for n in lists["v1/namespaces"]}
    for path in sorted((ROOT / "dev/demo/homelab").glob("*.yaml")):
        for doc in yaml.safe_load_all(path.read_text()):
            if not doc or doc.get("kind") not in POLICY_LISTS:
                continue
            held = lists.setdefault(POLICY_LISTS[doc["kind"]], [])
            meta = doc["metadata"]
            if any(o["metadata"]["name"] == meta["name"] and o["metadata"].get("namespace") == meta["namespace"] for o in held):
                continue
            ns = meta["namespace"]
            doc["metadata"] = {
                **meta,
                "uid": str(uuid.uuid5(uuid.NAMESPACE_URL, f"lookout-demo/{doc['kind']}/{ns}/{meta['name']}")),
                "creationTimestamp": namespaces[ns]["metadata"]["creationTimestamp"],
                "resourceVersion": "1",
                "generation": 1,
            }
            if doc["kind"] == "HorizontalPodAutoscaler":
                behavior = doc["spec"].setdefault("behavior", {})
                behavior.setdefault("scaleUp", {"stabilizationWindowSeconds": 0, "selectPolicy": "Max", "policies": [{"type": "Pods", "value": 4, "periodSeconds": 15}, {"type": "Percent", "value": 100, "periodSeconds": 15}]})
                behavior.setdefault("scaleDown", {"selectPolicy": "Max", "policies": [{"type": "Percent", "value": 100, "periodSeconds": 15}]}).setdefault("selectPolicy", "Max")
            held.append(doc)
            held.sort(key=lambda o: (o["metadata"]["namespace"], o["metadata"]["name"]))


# How long before the capture each revision of a release was deployed, by release and revision.
HELM_AGES = {
    "cloudflared": [timedelta(days=21, hours=3), timedelta(days=6, hours=4)],
    "homepage": [timedelta(days=34, hours=2), timedelta(days=12, hours=7), timedelta(days=2, hours=3), timedelta(days=2, hours=2)],
    # Installed this week: the quiet day, which leaves the failed upgrade out, still has it under "Changed lately".
    "uptime-kuma": [timedelta(days=4, hours=5), timedelta(minutes=38)],
}


def helm_ages(lists, captured_at):
    """Each Helm revision at the age HELM_AGES gives it, in its payload, its label and its Secret:
    the homelab installs every release in one go right before the capture, so all of them would
    read "1 min ago". Gives the releases as they read then, for the check of the capture."""
    end = datetime.fromisoformat(captured_at.replace("Z", "+00:00"))
    texts = []
    for secret in lists.get("v1/secrets", []):
        if secret.get("type") != HELM_RELEASE:
            continue
        release = json.loads(gzip.decompress(base64.b64decode(base64.b64decode(secret["data"]["release"]))))
        ages = HELM_AGES.get(release["name"])
        if ages is None or release["version"] > len(ages):
            sys.exit(f"HELM_AGES has no age for revision {release['version']} of {release['name']}")
        first, last = (end - ages[0]).strftime("%Y-%m-%dT%H:%M:%SZ"), end - ages[release["version"] - 1]
        stamp = last.strftime("%Y-%m-%dT%H:%M:%SZ")
        release["info"].update(first_deployed=first, last_deployed=stamp)
        secret["metadata"]["creationTimestamp"] = stamp
        secret["metadata"]["labels"]["modifiedAt"] = str(int(last.timestamp()))
        text = json.dumps(release, separators=(",", ":"), sort_keys=True)
        encoded = base64.b64encode(gzip.compress(text.encode(), mtime=0)).decode()
        secret["data"]["release"] = base64.b64encode(encoded.encode()).decode()
        texts.append(text)
    return texts


def operated(lists):
    """The ownerReferences the CloudNativePG operator writes on what it makes for a Cluster: its
    pods, claims, Services and Secrets, named after it in its namespace. The homelab runs no
    operator, so its objects are written by hand and nothing owns them: this does, the same at
    every run, for the Resources tab of a Cluster's page."""
    for cluster in lists.get("postgresql.cnpg.io/v1/clusters", []):
        meta = cluster["metadata"]
        owner = {"apiVersion": "postgresql.cnpg.io/v1", "blockOwnerDeletion": True, "controller": True, "kind": "Cluster", "name": meta["name"], "uid": meta["uid"]}
        for kind in ("v1/pods", "v1/persistentvolumeclaims", "v1/services", "v1/secrets"):
            for o in lists.get(kind, []):
                m = o["metadata"]
                if m.get("namespace") == meta["namespace"] and m["name"].startswith(meta["name"] + "-"):
                    m["ownerReferences"] = [owner]
    return lists


def tracked(lists):
    """The tracking annotation of Argo CD on each resource an Application lists, as its controller
    writes it (`<app>:<group>/<kind>:<namespace>/<name>`). The homelab runs the controller without
    a repository to sync from, so the status of each Application is written by hand and nothing
    marks what it manages: this does, from that status, the same at every run."""
    held = {}
    for objects in lists.values():
        for o in objects:
            held[(o.get("kind"), o["metadata"].get("namespace"), o["metadata"]["name"])] = o
    for app in lists.get("argoproj.io/v1alpha1/applications", []):
        name = app["metadata"]["name"]
        for r in app.get("status", {}).get("resources", []):
            ns = r.get("namespace") or app["spec"]["destination"].get("namespace")
            target = held.get((r["kind"], ns, r["name"])) or held.get((r["kind"], None, r["name"]))
            if target is None:
                sys.exit(f"the Application {name} lists {r['kind']} {ns}/{r['name']}, which the capture does not hold")
            target["metadata"].setdefault("annotations", {})["argocd.argoproj.io/tracking-id"] = f"{name}:{r.get('group', '')}/{r['kind']}:{ns}/{r['name']}"
    return lists


def policies(lists, captured_at):
    """The status of each autoscaler, budget and quota, made from the pods held as their
    controllers make it, the same at every run: an autoscaler reads the load AUTOSCALER_LOADS
    gives it (the demo has no metrics-server), a budget counts the ready pods its selector picks,
    a quota sums what the namespace's pods ask for. The homelab's are added first where the
    capture predates them (see homelab_policies)."""
    homelab_policies(lists)
    pods = lists.get("v1/pods", [])
    moved = (datetime.fromisoformat(captured_at.replace("Z", "+00:00")) - AUTOSCALER_SETTLED).strftime("%Y-%m-%dT%H:%M:%SZ")
    for hpa in lists.get(POLICY_LISTS["HorizontalPodAutoscaler"], []):
        ns, name, spec = hpa["metadata"]["namespace"], hpa["metadata"]["name"], hpa["spec"]
        load = AUTOSCALER_LOADS.get((ns, name))
        if load is None:
            sys.exit(f"no load known for the autoscaler {ns}/{name}: add it to AUTOSCALER_LOADS")
        if [(m["type"], m.get("resource", {}).get("name"), m.get("resource", {}).get("target", {}).get("type")) for m in spec["metrics"]] != [("Resource", "cpu", "Utilization")]:
            sys.exit(f"the autoscaler {ns}/{name} scales on more than CPU utilization: say what the others read")
        ref = spec["scaleTargetRef"]
        target = next(w for w in lists[WORKLOAD_LISTS[ref["kind"]]] if w["metadata"]["namespace"] == ns and w["metadata"]["name"] == ref["name"])
        current = target["spec"]["replicas"]
        low, high = spec.get("minReplicas", 1), spec["maxReplicas"]
        wanted = -(-current * load // spec["metrics"][0]["resource"]["target"]["averageUtilization"])
        request = sum(millicores(((c.get("resources") or {}).get("requests") or {}).get("cpu", "0")) for c in target["spec"]["template"]["spec"]["containers"])
        limited = wanted > high or wanted < low
        condition = lambda kind, status, reason, message: {"type": kind, "status": status, "reason": reason, "message": message, "lastTransitionTime": moved}
        hpa["status"] = {
            "currentReplicas": current,
            "desiredReplicas": max(low, min(high, wanted)),
            "lastScaleTime": moved,
            "currentMetrics": [{"type": "Resource", "resource": {"name": "cpu", "current": {"averageUtilization": load, "averageValue": cores_text(request * load // 100)}}}],
            "conditions": [
                condition("AbleToScale", "True", "ReadyForNewScale", "recommended size matches current size"),
                condition("ScalingActive", "True", "ValidMetricFound", "the HPA was able to successfully calculate a replica count from cpu resource utilization (percentage of request)"),
                condition("ScalingLimited", "True", "TooManyReplicas", "the desired replica count is more than the maximum replica count") if limited
                else condition("ScalingLimited", "False", "DesiredWithinRange", "the desired count is within the acceptable range"),
            ],
        }
    for pdb in lists.get(POLICY_LISTS["PodDisruptionBudget"], []):
        ns, spec = pdb["metadata"]["namespace"], pdb["spec"]
        picked = [p for p in pods if p["metadata"]["namespace"] == ns and live(p) and selects(spec["selector"], p["metadata"].get("labels") or {})]
        healthy = sum(1 for p in picked if ready(p))
        if not all(isinstance(spec.get(k, 0), int) for k in ("minAvailable", "maxUnavailable")):
            sys.exit(f"the budget {ns}/{pdb['metadata']['name']} counts in percent: write it in pods")
        desired = spec["minAvailable"] if "minAvailable" in spec else len(picked) - spec["maxUnavailable"]
        allowed = max(0, healthy - desired)
        pdb["status"] = {
            "observedGeneration": 1,
            "currentHealthy": healthy,
            "desiredHealthy": desired,
            "expectedPods": len(picked),
            "disruptionsAllowed": allowed,
            "conditions": [{"type": "DisruptionAllowed", "status": "True" if allowed else "False", "reason": "SufficientPods" if allowed else "InsufficientPods", "message": "", "observedGeneration": 1, "lastTransitionTime": moved}],
        }
    for quota in lists.get(POLICY_LISTS["ResourceQuota"], []):
        ns, hard = quota["metadata"]["namespace"], quota["spec"]["hard"]
        counted = [p for p in pods if p["metadata"]["namespace"] == ns and live(p)]
        claims = [c for c in lists.get("v1/persistentvolumeclaims", []) if c["metadata"]["namespace"] == ns]
        sums = {
            "pods": lambda: str(len(counted)),
            "persistentvolumeclaims": lambda: str(len(claims)),
            "requests.cpu": lambda: cores_text(container_sum(counted, "requests", "cpu", millicores)),
            "limits.cpu": lambda: cores_text(container_sum(counted, "limits", "cpu", millicores)),
            "requests.memory": lambda: bytes_text(container_sum(counted, "requests", "memory", quantity)),
            "limits.memory": lambda: bytes_text(container_sum(counted, "limits", "memory", quantity)),
        }
        if set(hard) - set(sums):
            sys.exit(f"the quota {ns}/{quota['metadata']['name']} caps {sorted(set(hard) - set(sums))}: say how they are summed")
        quota["status"] = {"hard": dict(hard), "used": {k: sums[k]() for k in hard}}
    for vpa in lists.get(POLICY_LISTS["VerticalPodAutoscaler"], []):
        ns, name = vpa["metadata"]["namespace"], vpa["metadata"]["name"]
        if (ns, name) not in VPA_RECOMMENDATIONS:
            sys.exit(f"no recommendation known for the VPA {ns}/{name}: add it to VPA_RECOMMENDATIONS")
        containers, low = VPA_RECOMMENDATIONS[(ns, name)]
        conditions = [{"type": "RecommendationProvided", "status": "True", "lastTransitionTime": moved}]
        if low:
            conditions.append({"type": "LowConfidence", "status": "True", "lastTransitionTime": moved})
        vpa["status"] = {"conditions": conditions, "recommendation": {"containerRecommendations": [{"containerName": c, **r} for c, r in containers.items()]}}
    return lists


def vpa_discovery(data):
    """Discovery and the lists of the VPA's group where the homelab has a VPA the capture predates."""
    if not data["lists"].get(POLICY_LISTS["VerticalPodAutoscaler"]):
        return data
    version = "v1"
    for _, plural, _ in VPA_KINDS:
        data["lists"].setdefault(f"{VPA_GROUP}/{version}/{plural}", [])
    aggregated = data["aggregated"]["/apis"]["items"]
    if not any(g["metadata"]["name"] == VPA_GROUP for g in aggregated):
        verbs = ["delete", "deletecollection", "get", "list", "patch", "create", "update", "watch"]
        resources = []
        for kind, plural, status in VPA_KINDS:
            kind_of = {"group": VPA_GROUP, "kind": kind, "version": version}
            resource = {"resource": plural, "responseKind": kind_of, "scope": "Namespaced", "singularResource": kind.lower(), "verbs": verbs}
            if status:
                resource["subresources"] = [{"responseKind": kind_of, "subresource": "status", "verbs": ["get", "patch", "update"]}]
            resources.append(resource)
        aggregated.append({"metadata": {"name": VPA_GROUP}, "versions": [{"freshness": "Current", "resources": resources, "version": version}]})
    groups = data["documents"]["/apis"]["groups"]
    if not any(g["name"] == VPA_GROUP for g in groups):
        served = {"groupVersion": f"{VPA_GROUP}/{version}", "version": version}
        groups.append({"name": VPA_GROUP, "preferredVersion": served, "versions": [served]})
    return data


def kubelets(lists, captured_at):
    """The stats/summary of each node, cut to what Lookout reads of it: the volumes of the
    claims its running pods mount. Made from the claims and pods held, not read from the cluster:
    a host path in Docker would report the host's disk. Each claim reports its own size, less
    what ext4 keeps, filled as VOLUME_FILLS says, the same at every run."""
    claims = {(c["metadata"]["namespace"], c["metadata"]["name"]): c for c in lists.get("v1/persistentvolumeclaims", [])}
    # Every kubelet answers, the ones without such a pod with no pod.
    out = {n["metadata"]["name"]: {"node": {"nodeName": n["metadata"]["name"]}, "pods": []} for n in lists.get("v1/nodes", [])}
    for pod in sorted(lists.get("v1/pods", []), key=lambda p: (p["metadata"]["namespace"], p["metadata"]["name"])):
        node, ns = pod["spec"].get("nodeName"), pod["metadata"]["namespace"]
        if not node or pod.get("status", {}).get("phase") != "Running":
            continue
        volumes = []
        for volume in pod["spec"].get("volumes") or []:
            name = (volume.get("persistentVolumeClaim") or {}).get("claimName")
            claim = claims.get((ns, name))
            if not claim or claim.get("status", {}).get("phase") != "Bound":
                continue
            fill = VOLUME_FILLS.get((ns, name))
            if fill is None:
                fill = FILL_LOW + hashlib.sha256(f"{ns}/{name}".encode()).digest()[0] % (FILL_HIGH - FILL_LOW)
            capacity = int(quantity(claim["status"]["capacity"]["storage"]) * FILESYSTEM_SHARE) // 4096 * 4096
            used = int(capacity * fill / 100) // 4096 * 4096
            inodes = capacity // BYTES_PER_INODE
            volumes.append({
                "time": captured_at,
                "availableBytes": capacity - used,
                "capacityBytes": capacity,
                "usedBytes": used,
                "inodesFree": inodes - inodes * int(fill) // 400,
                "inodes": inodes,
                "inodesUsed": inodes * int(fill) // 400,
                "name": volume["name"],
                "pvcRef": {"name": name, "namespace": ns},
            })
        if volumes:
            out[node]["pods"].append({"podRef": {"name": pod["metadata"]["name"], "namespace": ns, "uid": pod["metadata"].get("uid", "")}, "volume": volumes})
    return {node: {"/stats/summary": summary} for node, summary in sorted(out.items())}


def ruled(services):
    """[services] with the address of its rule on each alert of ALERT_RULES, as Prometheus writes it."""
    for service in services.values():
        for alert in service["/api/v2/alerts"]:
            rule = ALERT_RULES.get(alert["labels"]["alertname"])
            if rule:
                alert["generatorURL"] = "https://prometheus.lab.example.com/graph?g0.expr=" + urllib.parse.quote_plus(rule) + "&g0.tab=1"
    return services


def without_schema(obj):
    for version in obj.get("spec", {}).get("versions", []):
        version.pop("schema", None)
    obj.get("spec", {}).pop("conversion", None)
    return obj


def lists(base, discovery):
    """Every listable kind, keyed by group/version/plural as its path names them; subresources are left out."""
    out = {}
    for doc in discovery:
        for group in doc.get("items", []):
            name = group.get("metadata", {}).get("name", "")
            for version in group.get("versions", []):
                gv = f"{name}/{version['version']}" if name else version["version"]
                for resource in version.get("resources", []):
                    key = f"{gv}/{resource['resource']}"
                    if "list" not in resource.get("verbs", []) or key in SKIPPED:
                        continue
                    prefix = f"/apis/{gv}" if name else f"/api/{gv}"
                    try:
                        items = get(base, f"{prefix}/{resource['resource']}").get("items") or []
                    except Exception as e:  # an aggregated API that does not answer lists nothing
                        print(f"skipped {key}: {e}", file=sys.stderr)
                        items = []
                    kind = resource.get("responseKind", {}).get("kind")
                    for item in items:
                        item.setdefault("apiVersion", gv)
                        item.setdefault("kind", kind)
                    out[key] = [scrub(item) for item in items]
    releases = []
    for secret in out.get("v1/secrets", []):
        if secret.get("type") == HELM_RELEASE:
            releases.append(helm_release(secret))
        else:
            fake_secret(secret)
    out["v1/configmaps"] = [no_certificates(c) for c in out.get("v1/configmaps", [])]
    out["v1/nodes"] = [plain_node(n) for n in out.get("v1/nodes", [])]
    out["v1/services"] = [s for s in out.get("v1/services", []) if (s["metadata"]["namespace"], s["metadata"]["name"]) not in DROPPED_SERVICES]
    for key in [k for k in out if k.startswith("apiextensions.k8s.io/") and k.endswith("/customresourcedefinitions")]:
        out[key] = [without_schema(c) for c in out[key]]
    # Every warning, and the newest of the rest: what Now and the events feed show.
    events = sorted((e for e in out.get("v1/events", []) if e.get("reason") not in HOST_EVENTS), key=lambda e: e.get("lastTimestamp") or e.get("eventTime") or "", reverse=True)
    out["v1/events"] = [e for e in events if e.get("type") == "Warning"] + [e for e in events if e.get("type") != "Warning"][:NORMAL_EVENTS]
    return out, releases


def pod_table(base):
    table = get(base, "/api/v1/pods?includeObject=Metadata", TABLE)
    rows = [{"namespace": r["object"]["metadata"]["namespace"], "name": r["object"]["metadata"]["name"], "cells": r["cells"]} for r in table["rows"]]
    return {"columnDefinitions": [{"name": c["name"], "type": c["type"]} for c in table["columnDefinitions"]], "rows": rows}


def logs(base, pods):
    """The last lines of every container, and of the run before for one that restarted."""
    out = {}
    for pod in pods:
        ns, name = pod["metadata"]["namespace"], pod["metadata"]["name"]
        lines = SYSTEM_LOG_LINES if ns == "kube-system" else LOG_LINES
        statuses = {s["name"]: s for s in (pod.get("status", {}).get("containerStatuses") or []) + (pod.get("status", {}).get("initContainerStatuses") or [])}
        containers = (pod["spec"].get("initContainers") or []) + pod["spec"]["containers"]
        for container in containers:
            c = container["name"]
            path = f"/api/v1/namespaces/{ns}/pods/{name}/log?timestamps=true&tailLines={lines}&container={urllib.parse.quote(c)}"
            for previous in (False, True):
                if previous and not statuses.get(c, {}).get("lastState", {}).get("terminated"):
                    continue
                try:
                    text = get(base, path + ("&previous=true" if previous else ""), "*/*", text=True)
                except Exception:
                    continue
                if text:
                    out[f"{ns}/{name}/{c}" + ("/previous" if previous else "")] = text
    return out


def host_figures():
    """What this host leaks through a machine in Docker: its kernel, and its memory, swap and disk in KiB and bytes."""
    meminfo = dict(line.split(":", 1) for line in Path("/proc/meminfo").read_text().splitlines())
    figures = {os.uname().release}
    for key in ("MemTotal", "SwapTotal"):
        kib = int(meminfo[key].split()[0])
        if kib:
            figures |= {str(kib), str(kib * 1024)}
    for path in ("/", "/var/lib/docker"):
        try:
            stat = os.statvfs(path)
            figures.add(str(stat.f_blocks * stat.f_frsize))
        except OSError:
            pass
    return figures


def check(text, nodes):
    """Fails on anything that names the machine or the person the capture ran on, or that is one
    of its figures: a number of its memory or disk, its kernel, a device of its disk, its
    processors in a Node's capacity or in a log."""
    # The host's own addresses, but those of loopback and of the Docker bridges the machines run on.
    links = subprocess.run(["ip", "-o", "-4", "addr", "show"], capture_output=True, text=True).stdout.splitlines()
    addresses = {line.split()[3].split("/")[0] for line in links if not re.match(r"\d+: (lo|docker\d*|br-\w+) ", line)}
    for word in {os.environ.get("USER", ""), socket.gethostname(), str(Path.home())} - {""} | addresses:
        if len(word) > 2 and word in text:
            sys.exit(f"the capture holds {word!r}: scrub it before committing")
    for figure in host_figures():
        if re.search(rf"(?<![\w.]){re.escape(figure)}(?![\w.])", text):
            sys.exit(f"the capture holds {figure!r}, a figure of this host: turn it to the machine's own")
    if "/dev/mapper/" in text:
        sys.exit("the capture holds a device of this host's disk (/dev/mapper/)")
    for node in nodes:
        capacity, allocatable = node["status"]["capacity"], node["status"]["allocatable"]
        if any(capacity.get(k) != allocatable.get(k) for k in ("cpu", "memory", "ephemeral-storage")):
            sys.exit(f"the capacity of {node['metadata']['name']} is not what it allocates: it is the host's")
    cpus = str(os.cpu_count())
    if cpus not in {n["status"]["allocatable"].get("cpu") for n in nodes} and f"GOMAXPROCS={cpus}" in text:
        sys.exit(f"the capture holds GOMAXPROCS={cpus}, the processors of this host")


def main():
    if "--rewrite" in sys.argv[1:]:
        data = json.loads(OUT.read_text())
        data["lists"]["v1/nodes"] = [own_node(n) for n in data["lists"]["v1/nodes"]]
        data["logs"] = own_logs(data["logs"], data["lists"]["v1/pods"], data["lists"]["v1/nodes"])
        data["history"] = history(data["logs"], data["lists"]["v1/pods"])
        data["kubelets"] = kubelets(data["lists"], data["capturedAt"])
        data["lists"] = tracked(operated(policies(data["lists"], data["capturedAt"])))
        data = tls.add(rollouts.add(reports.add(devices.add(crossplane.add(acme.add(vpa_discovery(data)))))))
        data["services"] = ruled(data["services"])
        write(data, [])
        return
    process, base = proxy()
    try:
        discovery = [get(base, "/api", AGGREGATED), get(base, "/apis", AGGREGATED)]
        data = {
            "capturedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "version": get(base, "/version"),
            "aggregated": {"/api": discovery[0], "/apis": discovery[1]},
            "documents": {"/api": get(base, "/api"), "/apis": get(base, "/apis")},
            "podTable": pod_table(base),
        }
        data["lists"], releases = lists(base, discovery)
        data["logs"] = own_logs(logs(base, data["lists"]["v1/pods"]), data["lists"]["v1/pods"], data["lists"]["v1/nodes"])
        data["history"] = history(data["logs"], data["lists"]["v1/pods"])
        data["kubelets"] = kubelets(data["lists"], data["capturedAt"])
        data["lists"] = tracked(operated(policies(data["lists"], data["capturedAt"])))
        data = tls.add(rollouts.add(reports.add(devices.add(crossplane.add(acme.add(vpa_discovery(data)))))))
        ns, name, port = ALERTMANAGER
        am = f"/api/v1/namespaces/{ns}/services/{name}:{port}/proxy"
        data["services"] = ruled({f"{ns}/{name}:{port}": {"/api/v2/alerts": get(base, am + "/api/v2/alerts?active=true&silenced=true&inhibited=true"), "/api/v2/silences": get(base, am + "/api/v2/silences")}})
    finally:
        process.kill()
    write(data, releases)


def write(data, releases):
    releases = releases + helm_ages(data["lists"], data["capturedAt"])
    text = json.dumps(data, separators=(",", ":"), sort_keys=True)
    # The releases are checked as they read, not as they are encoded.
    check(text + "\n".join(releases), data["lists"]["v1/nodes"])
    OUT.parent.mkdir(parents=True, exist_ok=True)
    # One line, as compact as JSON gets: the APK compresses its assets, and Git its objects.
    OUT.write_text(text + "\n")
    print(f"{OUT.relative_to(ROOT)}: {len(text) // 1024} KiB")


if __name__ == "__main__":
    main()
