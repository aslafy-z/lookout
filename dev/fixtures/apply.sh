#!/usr/bin/env bash
# Loads the fixtures into the kind cluster named by $KUBECONFIG and fires a test alert.
# Only for a throwaway local cluster: it creates CRDs and objects.
set -euo pipefail
dir=$(dirname "$0")
kubectl apply -f "$dir/crds.yaml"
kubectl wait --for=condition=Established crd/applications.argoproj.io crd/cephclusters.ceph.rook.io crd/cephblockpools.ceph.rook.io
kubectl apply -f "$dir/objects.yaml"
kubectl apply -f "$dir/metrics.yaml"
kubectl apply -f "$dir/shell.yaml"
kubectl -n monitoring rollout status deploy/alertmanager --timeout=180s
kubectl -n monitoring rollout status deploy/vmsingle-lookout --timeout=180s
kubectl -n shell rollout status deploy/busybox --timeout=180s
kubectl -n monitoring exec deploy/alertmanager -- amtool alert add KubePodCrashLooping severity=warning namespace=media pod=immich-machine-learning \
  --annotation=summary="Pod media/immich-machine-learning is crash looping" --alertmanager.url=http://localhost:9093
kubectl -n monitoring exec deploy/alertmanager -- amtool alert add NodeMemoryHighUtilization severity=warning node=lookout-control-plane \
  --annotation=summary="Memory above 90% for 15 minutes" --alertmanager.url=http://localhost:9093
