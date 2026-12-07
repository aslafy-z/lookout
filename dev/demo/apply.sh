#!/usr/bin/env bash
# Fills the Talos cluster lookout-demo (mise run dev:talos) with a homelab: media, home
# automation, monitoring, a PostgreSQL cluster, Argo CD, cert-manager, a Gateway, Rook Ceph and
# three Helm releases, healthy but for a handful of staged problems. Every application is the
# stand-in of standin/, pushed to the cluster's registry under the name of the real image; what
# Lookout talks to (VictoriaMetrics, VictoriaLogs, Alertmanager, metrics-server) is the real
# thing. No operator runs: the objects of the integrations carry the status one would write.
set -euo pipefail
dir=$(cd "$(dirname "$0")" && pwd)
. "$dir/../talos/env.sh"
. "$dir/../fixtures/lib.sh"
fixtures=$dir/../fixtures
export KUBECONFIG=$OUT/kubeconfig

# Only ever this cluster: the kubeconfig is the one dev:talos wrote, never the caller's.
if [ "$(kubectl config current-context 2>/dev/null)" != "admin@$NAME" ]; then
  echo "no cluster $NAME: run 'mise run dev:talos' first" >&2
  exit 1
fi

# The stand-in, built once per image of homelab/ and of workloads.sh and pushed under its
# name. A label makes each build an image of its own: the same image under two names would
# show under either name in the status of a pod.
local_registry=127.0.0.1:$REGISTRY_PORT
images=$({ cat "$dir"/homelab/*.yaml "$dir"/helm/values/*.yaml; "$dir/workloads.sh"; } | sed -n 's/.*image: *"\{0,1\}\([^" ,}]*\/[^" ,}]*\).*/\1/p' | sort -u)
for image in $images; do
  # A registry holds an image under its path, without the host it is asked for.
  tag=$local_registry/${image#*/}
  docker build -q --label "casa.nerds.lookout.stands-in-for=$image" -t "$tag" "$dir/standin" >/dev/null
  docker push -q "$tag" >/dev/null
  docker rmi "$tag" >/dev/null
done
echo "pushed the stand-in as $(echo "$images" | wc -l) images"

# One zone per pair of machines, so the list of machines has groups and pods can spread.
zone=0
for node in $(control_plane_names) $(worker_names); do
  kubectl label node "$node" --overwrite "topology.kubernetes.io/zone=rack-$(echo abc | cut -c$((zone % 3 + 1)))" >/dev/null
  zone=$((zone + 1))
done

kubectl apply -f "$fixtures/crds.yaml"
# This homelab deploys with Argo CD and alerts through the VictoriaMetrics operator: no Flux,
# no Prometheus operator.
crds 'fluxcd\.io|monitoring\.coreos\.com' | kubectl apply -f -
kubectl wait --for=condition=Established crd --all --timeout=60s
kubectl apply -f "$dir/platform.yaml"
kubectl -n rook-ceph rollout status deploy/csi-rbdplugin-provisioner deploy/csi-cephfsplugin-provisioner --timeout=300s
# The log collector of dev/fixtures/logs.yaml reads the logs of the machine, which Talos
# allows in a namespace labelled for it. The label is set by hand, so applying the file that
# declares the namespace without it leaves it there.
kubectl get namespace logging >/dev/null 2>&1 || kubectl create namespace logging
kubectl label namespace logging --overwrite pod-security.kubernetes.io/enforce=privileged >/dev/null
for file in metrics.yaml logs.yaml; do
  # Their claims ask for a volume measured by the kubelet, which these provisioners do not make.
  sed '/annotations: {volumeType: local}/d' "$fixtures/$file" | kubectl apply -f - 2>&1 | grep -v 'missing the kubectl.kubernetes.io/last-applied-configuration'
done
for file in "$dir"/homelab/*.yaml; do dated "$file" | kubectl apply -f -; done
"$dir/workloads.sh" | kubectl apply -f -
"$dir/routes.sh" | kubectl apply -f -
# Certificates and CloudNativePG clusters keep their status behind the status subresource.
dated "$dir/status.yaml" | kubectl apply -f -
dated "$dir/status.yaml" | kubectl apply --server-side --force-conflicts --field-manager=lookout-demo --subresource=status -f -

echo "waiting for the workloads"
kubectl -n monitoring rollout status deploy/alertmanager deploy/vmsingle-lookout --timeout=600s
kubectl -n logging rollout status deploy/vlsingle-lookout ds/vlagent --timeout=600s
for ns in media home monitoring databases argocd cert-manager gateway rook-ceph cnpg-system; do
  # Two workloads never get ready, on purpose.
  for workload in $(kubectl -n "$ns" get deploy,sts,ds -o name | grep -v -e immich-machine-learning -e frigate); do
    kubectl -n "$ns" rollout status "$workload" --timeout=600s >/dev/null
  done
done

# Releases installed with the helm CLI, beside what Argo CD deploys.
"$dir/helm.sh"

# Past runs of the CronJobs, named as the controller names them, after a minute of the past.
run() {
  local ns=$1 cronjob=$2 minutes_ago=$3
  local name=$cronjob-$(($(date +%s) / 60 - minutes_ago))
  kubectl -n "$ns" get job "$name" >/dev/null 2>&1 || kubectl -n "$ns" create job "$name" --from="cronjob/$cronjob" >/dev/null
}
run media library-backup 0
run media recyclarr 720
run media recyclarr 360
run media recyclarr 0
run home home-assistant-backup 2880
run home home-assistant-backup 1440
run home home-assistant-backup 0

# Alerts that fire for a month, since a few hours.
amtool() {
  kubectl -n monitoring exec deploy/alertmanager -- amtool alert add "$@" --alertmanager.url=http://localhost:9093 \
    --start="$(date -u -d '3 hours ago' +%FT%TZ)" --end="$(date -u -d '30 days' +%FT%TZ)"
}
amtool KubePodCrashLooping severity=warning namespace=media container=immich-machine-learning \
  pod="$(kubectl -n media get pod -l app.kubernetes.io/name=immich-machine-learning -o jsonpath='{.items[0].metadata.name}')" \
  --annotation='summary="Pod is crash looping"' \
  --annotation='description="Pod media/immich-machine-learning (immich-machine-learning) is in waiting state (reason: CrashLoopBackOff)."'
amtool CertManagerCertExpirySoon severity=warning namespace=home name=mqtt \
  --annotation='summary="The certificate home/mqtt expires in less than 7 days"'

echo "the demo is in $NAME"
