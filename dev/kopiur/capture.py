#!/usr/bin/env python3
"""Captures the Kopiur objects of a throwaway kind cluster as the test fixtures of the Kopiur pages.

Reads the cluster of KUBECONFIG with kubectl and writes one list per kind to
app/src/test/resources/kopiur/<plural>.json, without managed fields, the annotation kubectl
apply leaves, the uids and resource versions. See docs/development.md, "Kopiur on kind", for the
cluster it expects. Names given as arguments (plural/name) keep only those objects of a kind;
`--out <dir>` writes the lists under app/src/test/resources/kopiur/<dir>/ instead.
"""
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "app/src/test/resources/kopiur"
KINDS = [
    "snapshotschedules",
    "snapshotpolicies",
    "snapshots",
    "restores",
    "repositories",
    "clusterrepositories",
    "maintenances",
    "repositoryreplications",
    "snapshotreplications",
]
DROPPED = {"managedFields", "resourceVersion", "generation", "uid"}
APPLIED = "kubectl.kubernetes.io/last-applied-configuration"


def clean(obj):
    meta = obj.get("metadata", {})
    for key in DROPPED:
        meta.pop(key, None)
    for owner in meta.get("ownerReferences", []):
        owner.pop("uid", None)
    annotations = meta.get("annotations", {})
    annotations.pop(APPLIED, None)
    if not annotations:
        meta.pop("annotations", None)
    return obj


def main():
    keep = {}
    out = OUT
    args = sys.argv[1:]
    if args[:1] == ["--out"]:
        out = OUT / args[1]
        args = args[2:]
    for arg in args:
        kind, name = arg.split("/", 1)
        keep.setdefault(kind, set()).add(name)
    out.mkdir(parents=True, exist_ok=True)
    for plural in KINDS:
        text = subprocess.run(["kubectl", "get", f"{plural}.v1alpha1.kopiur.home-operations.com", "-A", "-o", "json"], check=True, capture_output=True, text=True).stdout
        items = [clean(o) for o in json.loads(text)["items"] if plural not in keep or o["metadata"]["name"] in keep[plural]]
        (out / f"{plural}.json").write_text(json.dumps({"items": items}, indent=1, sort_keys=True) + "\n")
        print(f"{plural}: {len(items)}")


if __name__ == "__main__":
    main()
