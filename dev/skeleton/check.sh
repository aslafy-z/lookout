#!/usr/bin/env bash
# Creates every skeleton of SchemaSkeletonTest, placeholders filled, in a
# server-side dry run on the kind cluster of KUBECONFIG: what the create editor
# opens on must be accepted once its placeholders are replaced. Nothing is
# created; the namespace and the CRD it adds are deleted at the end.
#
#   GATEWAY_API_CRDS=<dir of the standard Gateway API CRDs> dev/skeleton/check.sh
#
# The cluster needs the Gateway API CRDs with their schemas (the stand-ins of
# dev:fixtures have none): set GATEWAY_API_CRDS to apply them first, on a
# throwaway kind cluster.
set -euo pipefail
cd "$(dirname "$0")/../.."

context=$(kubectl config current-context)
[[ $context == kind-* ]] || { echo "refusing: $context is not a kind cluster" >&2; exit 2; }

ns=lookout-skeleton
out=$(mktemp -d -t sk-skeleton.XXXXXX)
cleanup() {
  kubectl delete namespace "$ns" --ignore-not-found --wait=false >/dev/null
  kubectl delete -f dev/skeleton/crd.yaml --ignore-not-found >/dev/null
  rm -rf "$out"
}
trap cleanup EXIT

if [[ -n ${GATEWAY_API_CRDS:-} ]]; then kubectl apply --server-side -f "$GATEWAY_API_CRDS" >/dev/null; fi
kubectl apply -f dev/skeleton/crd.yaml >/dev/null
kubectl wait --for=condition=Established crd/backups.skeleton.lookout.test crd/httproutes.gateway.networking.k8s.io --timeout=60s >/dev/null
kubectl create namespace "$ns" >/dev/null

LOOKOUT_SKELETON_OUT=$out LOOKOUT_SKELETON_NS=$ns ./gradlew -q :app:testDebugUnitTest --tests casa.nerds.lookout.kube.SchemaSkeletonTest --rerun

failed=0
for f in "$out"/*.yaml; do
  if result=$(kubectl create --dry-run=server -f "$f" 2>&1); then
    echo "ok      $(basename "$f" .yaml): $result"
  else
    echo "REFUSED $(basename "$f" .yaml): $result"
    failed=1
  fi
done
exit $failed
