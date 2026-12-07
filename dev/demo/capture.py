#!/usr/bin/env python3
"""Captures lookout-demo (mise run dev:talos, mise run dev:demo) as the demo cluster of the app.

Reads the cluster through `kubectl proxy`, as Lookout reads it, and writes what the in-app demo
answers with to app/src/main/assets/demo/cluster.json: discovery, every listable kind, the
pod table, a few log lines per container, and the alerts and silences of the Alertmanager.

Scrubbed on the way: managed fields, last-applied annotations, CA bundles, machine ids, node
images, certificates of ConfigMaps, and every value of every Secret, which becomes an obvious
fake. Left out: leases (they change every few seconds), certificate signing requests, the
schemas of CRDs, the warnings about the disk of the host, and the Services of the metric and log stores, whose queries are bound to a
time range that canned answers cannot follow. The capture fails when it holds the name of
this host or of the person running it.

Run from the repository root; KUBECONFIG is never read, only the demo's own kubeconfig.
"""
import base64
import json
import os
import re
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/main/assets/demo/cluster.json"
KUBECONFIG = Path(os.environ.get("LOOKOUT_DEMO_DIR", Path.home() / ".talos/lookout-demo")) / "kubeconfig"
CONTEXT = "admin@lookout-demo"

AGGREGATED = "application/json;g=apidiscovery.k8s.io;v=v2;as=APIGroupDiscoveryList,application/json"
TABLE = "application/json;as=Table;v=v1;g=meta.k8s.io,application/json"

# Lists left out whole: they change every few seconds, or hold key material of the cluster.
SKIPPED = {"coordination.k8s.io/v1/leases", "certificates.k8s.io/v1/certificatesigningrequests", "events.k8s.io/v1/events"}
# Services of the metric and log stores: their queries name a time range a canned answer cannot follow.
DROPPED_SERVICES = {("monitoring", "vmsingle-lookout"), ("logging", "vlsingle-lookout")}
ALERTMANAGER = ("monitoring", "alertmanager-operated", 9093)
LOG_LINES = 25
SYSTEM_LOG_LINES = 8
NORMAL_EVENTS = 200
# Warnings about the disk of the host the machines run on, which a homelab would not show.
HOST_EVENTS = {"FreeDiskSpaceFailed", "ImageGCFailed"}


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
    """Drops what is noise or key material anywhere in an object: managed fields, CA bundles, last-applied copies."""
    if isinstance(value, dict):
        out = {}
        for key, item in value.items():
            if key in ("managedFields", "caBundle"):
                continue
            if key == "annotations" and isinstance(item, dict):
                item = {k: v for k, v in item.items() if k != "kubectl.kubernetes.io/last-applied-configuration"}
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
    return obj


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
    out["v1/secrets"] = [fake_secret(s) for s in out.get("v1/secrets", [])]
    out["v1/configmaps"] = [no_certificates(c) for c in out.get("v1/configmaps", [])]
    out["v1/nodes"] = [plain_node(n) for n in out.get("v1/nodes", [])]
    out["v1/services"] = [s for s in out.get("v1/services", []) if (s["metadata"]["namespace"], s["metadata"]["name"]) not in DROPPED_SERVICES]
    for key in [k for k in out if k.startswith("apiextensions.k8s.io/") and k.endswith("/customresourcedefinitions")]:
        out[key] = [without_schema(c) for c in out[key]]
    # Every warning, and the newest of the rest: what Now and the events feed show.
    events = sorted((e for e in out.get("v1/events", []) if e.get("reason") not in HOST_EVENTS), key=lambda e: e.get("lastTimestamp") or e.get("eventTime") or "", reverse=True)
    out["v1/events"] = [e for e in events if e.get("type") == "Warning"] + [e for e in events if e.get("type") != "Warning"][:NORMAL_EVENTS]
    return out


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


def check(text):
    """Fails on anything that names the machine or the person the capture ran on."""
    # The host's own addresses, but those of loopback and of the Docker bridges the machines run on.
    links = subprocess.run(["ip", "-o", "-4", "addr", "show"], capture_output=True, text=True).stdout.splitlines()
    addresses = {line.split()[3].split("/")[0] for line in links if not re.match(r"\d+: (lo|docker\d*|br-\w+) ", line)}
    for word in {os.environ.get("USER", ""), socket.gethostname(), str(Path.home())} - {""} | addresses:
        if len(word) > 2 and word in text:
            sys.exit(f"the capture holds {word!r}: scrub it before committing")


def main():
    process, base = proxy()
    try:
        discovery = [get(base, "/api", AGGREGATED), get(base, "/apis", AGGREGATED)]
        data = {
            "capturedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "version": get(base, "/version"),
            "aggregated": {"/api": discovery[0], "/apis": discovery[1]},
            "documents": {"/api": get(base, "/api"), "/apis": get(base, "/apis")},
            "lists": lists(base, discovery),
            "podTable": pod_table(base),
        }
        data["logs"] = logs(base, data["lists"]["v1/pods"])
        ns, name, port = ALERTMANAGER
        am = f"/api/v1/namespaces/{ns}/services/{name}:{port}/proxy"
        data["services"] = {f"{ns}/{name}:{port}": {"/api/v2/alerts": get(base, am + "/api/v2/alerts?active=true&silenced=true&inhibited=true"), "/api/v2/silences": get(base, am + "/api/v2/silences")}}
    finally:
        process.kill()
    text = json.dumps(data, separators=(",", ":"), sort_keys=True)
    check(text)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    # One line, as compact as JSON gets: the APK compresses its assets, and Git its objects.
    OUT.write_text(text + "\n")
    print(f"{OUT.relative_to(ROOT)}: {len(text) // 1024} KiB")


if __name__ == "__main__":
    main()
