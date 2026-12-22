#!/usr/bin/env bash
# Loads the fixtures into the kind cluster named by $KUBECONFIG and fires a test alert.
# Only for a throwaway local cluster: it creates CRDs and objects.
set -euo pipefail
dir=$(dirname "$0")

. "$dir/lib.sh"

kubectl apply -f "$dir/crds.yaml"
crds | kubectl apply -f -
kubectl wait --for=condition=Established crd --all --timeout=60s
kubectl apply -f "$dir/objects.yaml"
kubectl apply -f "$dir/ceph.yaml"
dated "$dir/integrations.yaml" | kubectl apply -f -
# Certificates and CloudNativePG clusters keep their status behind the status subresource.
dated "$dir/integrations-status.yaml" | kubectl apply -f -
dated "$dir/integrations-status.yaml" | kubectl apply --server-side --force-conflicts --field-manager=lookout-fixtures --subresource=status -f -
# Velero's CRDs have no status subresource: its objects load with their status.
dated "$dir/velero.yaml" | kubectl apply -f -
# Kopiur's stand-in CRDs have no status subresource either.
dated "$dir/kopiur.yaml" | kubectl apply -f -
# Crossplane's objects name each other by uid: a script of its own loads them.
"$dir/crossplane.sh"
# A batch that waits for nodes and Cluster Autoscaler's status, Karpenter and a ProvisioningRequest
# with their status, then the autoscaler's events on the pods that wait.
dated "$dir/autoscaling.yaml" | kubectl apply -f -
dated "$dir/autoscalers.yaml" | kubectl apply -f -
dated "$dir/autoscalers.yaml" | kubectl apply --server-side --force-conflicts --field-manager=lookout-fixtures --subresource=status -f -
"$dir/autoscalers.sh"
# The Helm fixtures need the helm CLI; the rest loads without it.
if command -v helm >/dev/null; then "$dir/helm.sh"; else echo "helm not found: skipping the Helm fixtures" >&2; fi
kubectl apply -f "$dir/metrics.yaml"
kubectl apply -f "$dir/shell.yaml"
kubectl apply -f "$dir/logs.yaml"
kubectl apply -f "$dir/rollout.yaml"
kubectl -n monitoring rollout status deploy/alertmanager --timeout=180s
kubectl -n monitoring rollout status deploy/vmsingle-lookout --timeout=180s
kubectl -n shell rollout status deploy/busybox --timeout=180s
kubectl -n logging rollout status deploy/vlsingle-lookout --timeout=180s
kubectl -n logging rollout status ds/vlagent --timeout=180s
kubectl -n monitoring exec deploy/alertmanager -- amtool alert add KubePodCrashLooping severity=warning namespace=media pod=immich-machine-learning \
  --annotation='summary="Pod media/immich-machine-learning is crash looping"' --alertmanager.url=http://localhost:9093
kubectl -n monitoring exec deploy/alertmanager -- amtool alert add NodeMemoryHighUtilization severity=warning node=lookout-control-plane \
  --annotation='summary="Memory above 90% for 15 minutes"' --alertmanager.url=http://localhost:9093
