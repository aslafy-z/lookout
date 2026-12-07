#!/usr/bin/env bash
# Starts a slow rollout on the workloads of rollout.yaml in the kind cluster named by $KUBECONFIG,
# to watch it on their pages: each run swaps the image between two tags of the same busybox.
#   rollout.sh [all|deployment|statefulset|daemonset]   a rollout of that workload (all by default)
#   rollout.sh fail                                      a Deployment rollout that cannot finish:
#                                                        its image does not exist, and after a
#                                                        minute it is ProgressDeadlineExceeded
# Only for a throwaway local cluster.
set -euo pipefail
dir=$(dirname "$0")
ns=rollout

kubectl get namespace "$ns" >/dev/null 2>&1 || {
  kubectl apply -f "$dir/rollout.yaml"
  kubectl -n "$ns" rollout status deploy/slow-web --timeout=180s
  kubectl -n "$ns" rollout status sts/slow-db --timeout=180s
  kubectl -n "$ns" rollout status ds/slow-agent --timeout=180s
}

# The other tag of the image a workload runs now: both name the same busybox, so nothing is pulled.
swap() {
  local now
  now=$(kubectl -n "$ns" get "$1" -o jsonpath='{.spec.template.spec.containers[0].image}')
  if [ "$now" = busybox:1.36 ]; then echo busybox:stable; else echo busybox:1.36; fi
}

roll() {
  kubectl -n "$ns" set image "$1" "app=$(swap "$1")"
}

case ${1:-all} in
  all)
    roll deploy/slow-web
    roll sts/slow-db
    roll ds/slow-agent
    ;;
  deployment) roll deploy/slow-web ;;
  statefulset) roll sts/slow-db ;;
  daemonset) roll ds/slow-agent ;;
  fail) kubectl -n "$ns" set image deploy/slow-web app=busybox:no-such-tag ;;
  *)
    echo "usage: $0 [all|deployment|statefulset|daemonset|fail]" >&2
    exit 2
    ;;
esac
