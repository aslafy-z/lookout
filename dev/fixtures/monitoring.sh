#!/usr/bin/env bash
# Runs the Prometheus and VictoriaMetrics operators, at pinned versions from their upstream
# release manifests, in the kind cluster named by $KUBECONFIG, and loads monitoring.yaml.
# Only for a throwaway local cluster: it installs CRDs, operators and cluster roles.
set -euo pipefail
dir=$(dirname "$0")

PROMETHEUS_OPERATOR=v0.95.1
VM_OPERATOR=v0.75.2

kubectl apply --server-side --force-conflicts -f "https://github.com/prometheus-operator/prometheus-operator/releases/download/$PROMETHEUS_OPERATOR/bundle.yaml"
kubectl apply --server-side --force-conflicts -f "https://github.com/VictoriaMetrics/operator/releases/download/$VM_OPERATOR/install-no-webhook.yaml"
kubectl wait --for=condition=Established crd --all --timeout=60s
kubectl -n default rollout status deploy/prometheus-operator --timeout=180s
kubectl -n vm rollout status deploy/vm-operator --timeout=180s
kubectl apply -f "$dir/monitoring.yaml"
