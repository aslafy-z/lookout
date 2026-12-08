#!/usr/bin/env python3
"""Writes the OpenAPI v3 fixtures of the create skeleton tests.

Reads /openapi/v3/<group-version> from the cluster of KUBECONFIG (kubectl), keeps
only the schemas the kinds below reach through $ref, and drops descriptions but
a "Deprecated" mark, so the fixtures stay small. The cluster needs the Gateway
API CRDs (standard channel) and dev/skeleton/crd.yaml; dev/skeleton/check.sh
sets up such a cluster.

  dev/skeleton/capture.py [output directory]
"""
import json
import pathlib
import subprocess
import sys

KINDS = {
    "api/v1": ["Pod", "Service", "ConfigMap", "PersistentVolumeClaim"],
    "apis/apps/v1": ["Deployment", "StatefulSet", "DaemonSet"],
    "apis/batch/v1": ["Job", "CronJob"],
    "apis/networking.k8s.io/v1": ["Ingress", "NetworkPolicy"],
    "apis/rbac.authorization.k8s.io/v1": ["RoleBinding"],
    "apis/gateway.networking.k8s.io/v1": ["HTTPRoute", "Gateway"],
    "apis/skeleton.lookout.test/v1": ["Backup"],
}


def refs(node, found):
    if isinstance(node, dict):
        ref = node.get("$ref")
        if isinstance(ref, str):
            found.add(ref.rsplit("/", 1)[-1])
        for value in node.values():
            refs(value, found)
    elif isinstance(node, list):
        for value in node:
            refs(value, found)


def trimmed(node):
    if isinstance(node, dict):
        out = {}
        for key, value in node.items():
            if key == "description" and isinstance(value, str):
                if value.lstrip().lower().startswith("deprecated"):
                    out[key] = "Deprecated"
                continue
            # A property named "description" is a schema, not a text.
            out[key] = {k: trimmed(v) for k, v in value.items()} if key == "properties" else trimmed(value)
        return out
    if isinstance(node, list):
        return [trimmed(v) for v in node]
    return node


def main():
    out = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "app/src/test/resources/openapi")
    out.mkdir(parents=True, exist_ok=True)
    for gv, kinds in KINDS.items():
        doc = json.loads(subprocess.check_output(["kubectl", "get", "--raw", f"/openapi/v3/{gv}"]))
        schemas = doc["components"]["schemas"]
        roots = [
            name
            for name, schema in schemas.items()
            if any(g.get("kind") in kinds for g in schema.get("x-kubernetes-group-version-kind", []))
        ]
        keep, todo = set(), list(roots)
        while todo:
            name = todo.pop()
            if name in keep or name not in schemas:
                continue
            keep.add(name)
            found = set()
            refs(schemas[name], found)
            todo.extend(found - keep)
        pruned = {"components": {"schemas": {n: trimmed(schemas[n]) for n in sorted(keep)}}}
        path = out / (gv.replace("/", "_") + ".json")
        path.write_text(json.dumps(pruned, separators=(",", ":"), sort_keys=False) + "\n")
        print(f"{path}: {len(keep)} schemas, {path.stat().st_size} bytes")


if __name__ == "__main__":
    main()
