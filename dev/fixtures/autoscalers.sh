#!/usr/bin/env bash
# Writes on the pods of autoscaling/render the events a node autoscaler leaves on pods it cannot
# place: Cluster Autoscaler's NotTriggerScaleUp on the first, TriggeredScaleUp on the second.
# Events go after an hour; run it again to see them. Only for a throwaway local cluster.
set -euo pipefail

kubectl -n autoscaling wait --for=jsonpath='{.status.phase}'=Pending pod -l app=render --timeout=60s
now=$(date -u +%FT%TZ)
i=0
for pod in $(kubectl -n autoscaling get pod -l app=render -o jsonpath='{.items[*].metadata.name}'); do
  uid=$(kubectl -n autoscaling get pod "$pod" -o jsonpath='{.metadata.uid}')
  if [ $i -eq 0 ]; then
    reason=NotTriggerScaleUp
    message="pod didn't trigger scale-up: 1 max node group size reached, 2 node(s) didn't match Pod's node affinity/selector"
  else
    reason=TriggeredScaleUp
    message="pod triggered scale-up: [{eks-general-a 4->5 (max: 10)}]"
  fi
  kubectl apply -f - <<EOF
apiVersion: v1
kind: Event
metadata: {name: $pod.autoscaler, namespace: autoscaling}
involvedObject: {kind: Pod, namespace: autoscaling, name: $pod, uid: $uid, apiVersion: v1}
reason: $reason
message: "$message"
type: Normal
source: {component: cluster-autoscaler}
firstTimestamp: "$now"
lastTimestamp: "$now"
count: 1
EOF
  i=$((i + 1))
done
