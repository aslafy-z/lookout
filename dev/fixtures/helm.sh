#!/usr/bin/env bash
# Installs the Helm fixtures into the kind cluster named by $KUBECONFIG: a release with three
# revisions that a Flux HelmRelease claims, a plain one, one whose install failed, one whose
# install never ended, and one kept in ConfigMaps.
# Only for a throwaway local cluster. Running it again leaves the releases that exist as they are.
set -euo pipefail
dir=$(dirname "$0")
chart=$dir/helm/demo
ns=helm-demo

kubectl create namespace "$ns" --dry-run=client -o yaml | kubectl apply -f -

has() { helm -n "$ns" status "$1" >/dev/null 2>&1; }

if ! has shop; then
  flux=(--set flux.name=shop --set flux.namespace="$ns")
  helm -n "$ns" install shop "$chart" "${flux[@]}" --set password=s3cr3t-fixture
  helm -n "$ns" upgrade shop "$chart" "${flux[@]}" --set password=s3cr3t-fixture --set greeting=bonjour
  helm -n "$ns" upgrade shop "$chart" "${flux[@]}" --set password=s3cr3t-fixture --set greeting=bonjour --set replicas=2
fi

has cache || helm -n "$ns" install cache "$chart"

# An object in a namespace that does not exist: Helm records the release, then marks it failed.
has broken || helm -n "$ns" install broken "$chart" --set strayNamespace=helm-demo-missing || true

# Helm waits for a hook Job that never runs and is killed there, which leaves the release
# pending-install. Its Secret is then dated a quarter of an hour back, so it counts as stuck at once.
if ! has stuck; then
  timeout --signal=KILL 20 helm -n "$ns" install stuck "$chart" --set hang=true || true
  kubectl -n "$ns" label secret -l owner=helm,name=stuck --overwrite "modifiedAt=$(($(date +%s) - 900))"
fi

HELM_DRIVER=configmap helm -n "$ns" status legacy >/dev/null 2>&1 || HELM_DRIVER=configmap helm -n "$ns" install legacy "$chart" --set greeting=configmap

# The Flux HelmRelease that the objects of shop are labelled with.
kubectl apply -f - <<YAML
apiVersion: helm.toolkit.fluxcd.io/v2
kind: HelmRelease
metadata: {name: shop, namespace: $ns}
spec:
  interval: 30m
  chart: {spec: {chart: demo, version: 1.x, sourceRef: {kind: HelmRepository, name: charts, namespace: flux-system}}}
status:
  lastAttemptedRevision: 1.0.0
  storageNamespace: $ns
  history:
  - {name: shop, namespace: $ns, version: 3, chartName: demo, chartVersion: 1.0.0, appVersion: "3.10", status: deployed}
  conditions:
  - {type: Ready, status: "True", reason: UpgradeSucceeded, message: "Helm upgrade succeeded for release $ns/shop.v3 with chart demo@1.0.0"}
YAML

# Two identities to see Helm under limited access, each with the read-only `view` role:
# helm-lister may also list Secrets but not read one, helm-viewer may do neither.
# `kubectl -n helm-demo create token <name>` gives the token of a kubeconfig for one.
kubectl apply -f - <<YAML
apiVersion: v1
kind: ServiceAccount
metadata: {name: helm-lister, namespace: $ns}
---
apiVersion: v1
kind: ServiceAccount
metadata: {name: helm-viewer, namespace: $ns}
---
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata: {name: helm-demo-list-secrets}
rules:
- {apiGroups: [""], resources: [secrets], verbs: [list]}
---
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRoleBinding
metadata: {name: helm-demo-lister}
roleRef: {apiGroup: rbac.authorization.k8s.io, kind: ClusterRole, name: helm-demo-list-secrets}
subjects: [{kind: ServiceAccount, name: helm-lister, namespace: $ns}]
---
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRoleBinding
metadata: {name: helm-demo-view}
roleRef: {apiGroup: rbac.authorization.k8s.io, kind: ClusterRole, name: view}
subjects:
- {kind: ServiceAccount, name: helm-lister, namespace: $ns}
- {kind: ServiceAccount, name: helm-viewer, namespace: $ns}
YAML
