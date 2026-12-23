#!/usr/bin/env python3
"""Writes the schemas the in-app demo serves, from the upstream releases of what the homelab runs.

The demo cluster is captured without the schemas of its CRDs (the homelab installs schemaless
stand-ins) and without the OpenAPI v3 documents of its groups (see capture.py). This puts them
back from upstream, at the versions the homelab runs, so the pages that explain a kind, the
Schema tab of a CRD and the skeleton of a new object can be tried in the demo:

- app/src/main/assets/demo/schemas/crds/<name>.json.gz: for each CRD the demo holds without, the
  openAPIV3Schema of each of its versions, by version. DemoSchemas puts it in the CRD as the
  API server serves it, reading only the CRDs asked for.
- app/src/main/assets/demo/schemas/openapi/<api__v1>.json.gz: the OpenAPI v3 document of each
  built-in group version the demo holds a list of, as /openapi/v3/<api/v1> serves it, without
  its paths (Lookout reads the schemas alone).

Every source is a release of an Apache-2.0 project (see THIRD_PARTY_NOTICES). Run from the
repository root after a capture changes the CRDs or the groups of the demo, or to move to a
newer release; the files are written the same at every run.
"""
import glob
import gzip
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

try:
    import yaml
except ImportError:
    sys.exit("PyYAML is needed to read the upstream CRDs: pip install pyyaml")

ROOT = Path(__file__).resolve().parents[2]
CLUSTER = ROOT / "app/src/main/assets/demo/cluster.json"
OUT = ROOT / "app/src/main/assets/demo/schemas"
CRD_LIST = "apiextensions.k8s.io/v1/customresourcedefinitions"

KUBERNETES = "v1.37.1"
RAW = "https://raw.githubusercontent.com"
VELERO = f"{RAW}/vmware-tanzu/velero/v1.17.1/config/crd"
CROSSPLANE = f"{RAW}/crossplane/crossplane/v2.4.4/cluster/crds"
CILIUM = f"{RAW}/cilium/cilium/v1.18.4/pkg/k8s/apis/cilium.io/client/crds/v2"
# Where the CRDs of each project come from, at the release the homelab runs (its images), or a
# recent one where the homelab runs a stand-in.
CRD_SOURCES = [
    f"{RAW}/argoproj/argo-cd/v3.2.1/manifests/crds/application-crd.yaml",
    f"{RAW}/argoproj/argo-cd/v3.2.1/manifests/crds/applicationset-crd.yaml",
    f"{RAW}/argoproj/argo-cd/v3.2.1/manifests/crds/appproject-crd.yaml",
    "https://github.com/cert-manager/cert-manager/releases/download/v1.19.1/cert-manager.crds.yaml",
    f"{RAW}/cloudnative-pg/cloudnative-pg/v1.27.1/releases/cnpg-1.27.1.yaml",
    f"{RAW}/rook/rook/v1.19.0/deploy/examples/crds.yaml",
    "https://github.com/kubernetes-sigs/gateway-api/releases/download/v1.4.0/standard-install.yaml",
    f"{RAW}/VictoriaMetrics/operator/v0.66.1/config/crd/overlay/crd.yaml",
    f"{CILIUM}/ciliumnetworkpolicies.yaml",
    f"{CILIUM}/ciliumclusterwidenetworkpolicies.yaml",
    *(
        f"{VELERO}/v1/bases/velero.io_{plural}.yaml"
        for plural in ("backups", "backuprepositories", "backupstoragelocations", "deletebackuprequests", "podvolumebackups", "podvolumerestores", "restores", "schedules", "volumesnapshotlocations")
    ),
    *(f"{VELERO}/v2alpha1/bases/velero.io_{plural}.yaml" for plural in ("datauploads", "datadownloads")),
    *(f"{CROSSPLANE}/apiextensions.crossplane.io_{plural}.yaml" for plural in ("compositeresourcedefinitions", "compositions", "compositionrevisions")),
    *(f"{CROSSPLANE}/pkg.crossplane.io_{plural}.yaml" for plural in ("configurations", "functionrevisions", "functions", "providerrevisions", "providers")),
    f"{RAW}/crossplane-contrib/provider-kubernetes/v1.2.1/package/crds/kubernetes.m.crossplane.io_objects.yaml",
    f"{RAW}/crossplane-contrib/provider-keycloak/v2.18.0/package/crds/openidclient.keycloak.m.crossplane.io_clients.yaml",
]


def fetch(url):
    with urllib.request.urlopen(url, timeout=60) as response:
        return response.read().decode()


def written(path, value):
    """[value] as compact JSON, gzipped with no time or name in its header, so a run that changes nothing changes no byte."""
    path.parent.mkdir(parents=True, exist_ok=True)
    data = json.dumps(value, separators=(",", ":")).encode()
    with open(path, "wb") as out, gzip.GzipFile(filename="", mode="wb", fileobj=out, mtime=0, compresslevel=9) as zipped:
        zipped.write(data)
    return len(data), path.stat().st_size


def main():
    cluster = json.loads(CLUSTER.read_text())
    # A version that has its schema in the demo (the composites of crossplane.py) needs none from upstream.
    held = {crd["metadata"]["name"]: [v["name"] for v in crd["spec"]["versions"] if "schema" not in v] for crd in cluster["lists"][CRD_LIST]}

    schemas = {}
    for url in CRD_SOURCES:
        for doc in yaml.load_all(fetch(url), Loader=getattr(yaml, "CSafeLoader", yaml.SafeLoader)):
            if not doc or doc.get("kind") != "CustomResourceDefinition" or doc["metadata"]["name"] not in held:
                continue
            name = doc["metadata"]["name"]
            versions = {v["name"]: v["schema"]["openAPIV3Schema"] for v in doc["spec"]["versions"] if v["name"] in held[name] and v.get("schema")}
            if versions:
                schemas[name] = versions
    missing = sorted(f"{name} {version}" for name, versions in held.items() for version in versions if version not in schemas.get(name, {}))
    if missing:
        sys.exit("no upstream schema for " + ", ".join(missing) + ": add its source to CRD_SOURCES")
    for stale in glob.glob(str(OUT / "crds/*.json.gz")):
        Path(stale).unlink()
    total = 0
    for name, versions in sorted(schemas.items()):
        total += written(OUT / "crds" / f"{name}.json.gz", versions)[1]
    print(f"crds/: {len(schemas)} CRDs, {total} bytes gzipped")

    custom = {crd["spec"]["group"] for crd in cluster["lists"][CRD_LIST]}
    group_versions = sorted({key.rsplit("/", 1)[0] for key in cluster["lists"]})
    for stale in glob.glob(str(OUT / "openapi/*.json.gz")):
        Path(stale).unlink()
    for gv in group_versions:
        if "/" in gv and gv.split("/")[0] in custom:
            continue
        name = "api__v1" if gv == "v1" else f"apis__{gv.replace('/', '__')}"
        try:
            doc = json.loads(fetch(f"{RAW}/kubernetes/kubernetes/{KUBERNETES}/api/openapi-spec/v3/{name}_openapi.json"))
        except urllib.error.HTTPError as e:
            # A group of a stand-in CRD or of an aggregated server (metrics.k8s.io): Kubernetes publishes no document of it.
            if e.code != 404:
                raise
            print(f"{gv}: not a group of Kubernetes, left out")
            continue
        trimmed = {"openapi": doc["openapi"], "info": doc["info"], "components": {"schemas": doc["components"]["schemas"]}}
        raw, zipped = written(OUT / "openapi" / f"{name}.json.gz", trimmed)
        print(f"openapi/{name}.json.gz: {raw} bytes, {zipped} gzipped")


if __name__ == "__main__":
    main()
