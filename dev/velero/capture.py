#!/usr/bin/env python3
"""Captures the Velero objects of a throwaway kind cluster as the test fixtures of the Velero pages.

Reads the cluster of KUBECONFIG with kubectl and writes one list per kind to
app/src/test/resources/velero/<plural>.json, without managed fields, the annotation kubectl
apply leaves, the uids and resource versions. See docs/development.md, "Velero on kind", for the
cluster it expects. Names given as arguments (kind/name) keep only those objects of a kind.
"""
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/test/resources/velero"
KINDS = {
    "backups": "v1",
    "restores": "v1",
    "schedules": "v1",
    "backupstoragelocations": "v1",
    "volumesnapshotlocations": "v1",
    "backuprepositories": "v1",
    "podvolumebackups": "v1",
    "podvolumerestores": "v1",
    "datauploads": "v2alpha1",
    "datadownloads": "v2alpha1",
}
DROPPED = {"managedFields", "resourceVersion", "generation"}
APPLIED = "kubectl.kubernetes.io/last-applied-configuration"


def clean(obj):
    meta = obj.get("metadata", {})
    for key in DROPPED:
        meta.pop(key, None)
    annotations = meta.get("annotations", {})
    annotations.pop(APPLIED, None)
    if not annotations:
        meta.pop("annotations", None)
    return obj


def main():
    keep = {}
    for arg in sys.argv[1:]:
        kind, name = arg.split("/", 1)
        keep.setdefault(kind, set()).add(name)
    OUT.mkdir(parents=True, exist_ok=True)
    for plural, version in KINDS.items():
        text = subprocess.run(["kubectl", "get", f"{plural}.{version}.velero.io", "-A", "-o", "json"], check=True, capture_output=True, text=True).stdout
        items = [clean(o) for o in json.loads(text)["items"] if plural not in keep or o["metadata"]["name"] in keep[plural]]
        (OUT / f"{plural}.json").write_text(json.dumps({"items": items}, indent=1, sort_keys=True) + "\n")
        print(f"{plural}: {len(items)}")


if __name__ == "__main__":
    main()
