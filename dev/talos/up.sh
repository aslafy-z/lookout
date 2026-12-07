#!/usr/bin/env bash
# Creates the local Talos cluster lookout-demo in Docker: three control planes (cp-1..3) and
# three workers (worker-1..3), each a Talos container, behind a pull-through cache per
# registry so the machines pull any image. Writes a kubeconfig and a talosconfig and prints
# how to reach both APIs from an emulator.
#
# `talosctl cluster create docker` is not used: it makes one control plane, names the machines
# after the cluster and publishes the APIs on ports that change at every run. The containers
# here are the ones it would run, with a configuration from `talosctl gen config`.
set -euo pipefail
dir=$(cd "$(dirname "$0")" && pwd)
. "$dir/env.sh"
start=$(date +%s)

if [ -n "$(docker ps -aq --filter "label=talos.cluster.name=$NAME")" ]; then
  echo "$NAME exists: run 'mise run dev:talos:down' first to start over" >&2
  exit 1
fi
mkdir -p "$OUT"
rm -f "$OUT/kubeconfig" "$OUT/talosconfig"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

docker network inspect "$NAME" >/dev/null 2>&1 || docker network create "$NAME" --subnet "$SUBNET_PREFIX.0/24" >/dev/null

# The registry of the demo's own images, empty until `mise run dev:demo` fills it. Every
# mirror asks it first, so an image it holds under the name of a real one stands in for it.
docker container inspect "$REGISTRY" >/dev/null 2>&1 || docker run -d --name "$REGISTRY" --restart unless-stopped \
  --network "$NAME" --ip "$SUBNET_PREFIX.200" -p "127.0.0.1:$REGISTRY_PORT:5000" registry:2 >/dev/null
for mirror in $MIRRORS; do
  IFS== read -r registry upstream byte <<<"$mirror"
  container=$NAME-mirror-${registry//./-}
  # The cached layers live in a volume that `dev:talos:down` keeps.
  docker container inspect "$container" >/dev/null 2>&1 || docker run -d --name "$container" --restart unless-stopped \
    --network "$NAME" --ip "$SUBNET_PREFIX.$byte" -v "$container:/var/lib/registry" \
    -e "REGISTRY_PROXY_REMOTEURL=$upstream" registry:2 >/dev/null
  cat >>"$work/mirrors.yaml" <<YAML
---
apiVersion: v1alpha1
kind: RegistryMirrorConfig
name: $registry
endpoints:
  - url: http://$SUBNET_PREFIX.200:5000
  - url: http://$SUBNET_PREFIX.$byte:5000
YAML
done

# The kubelet of a machine in a container sees the disk, the processors and the memory of the
# host. It would evict every pod when that disk is nearly full, so the disk thresholds are
# off; and it reserves what the host has above the size of the machine (env.sh), when the
# host has that much.
kubelet_patch() {
  local cpus=$1 gib=$2 reserved=""
  local spare_cpus=$(($(nproc) - cpus))
  local spare_kib=$(($(sed -n 's/^MemTotal: *\([0-9]*\) kB/\1/p' /proc/meminfo) - gib * 1024 * 1024))
  if [ "$spare_cpus" -ge 0 ] && [ "$spare_kib" -ge 0 ]; then
    reserved="  systemReserved: {cpu: \"$spare_cpus\", memory: ${spare_kib}Ki}"
  fi
  cat <<YAML
apiVersion: v1alpha1
kind: KubeletConfig
config:
  evictionHard: {nodefs.available: "0%", nodefs.inodesFree: "0%", imagefs.available: "0%"}
$reserved
YAML
}
# shellcheck disable=SC2086
kubelet_patch $CONTROL_PLANE_SIZE >"$work/control-plane.yaml"
# Without the br_netfilter module on the host, the answer of a pod reached through a Service
# from a pod of the same machine goes straight back over the bridge and is dropped: DNS fails
# for every pod beside a CoreDNS. Masquerading all Service traffic sends it through the
# machine instead.
cat >>"$work/control-plane.yaml" <<'YAML'
---
apiVersion: v1alpha1
kind: KubeProxyConfig
config:
  iptables: {masqueradeAll: true}
  nftables: {masqueradeAll: true}
YAML
# shellcheck disable=SC2086
kubelet_patch $WORKER_SIZE >"$work/kubelet-worker.yaml"

# The certificate authorities are made once and kept beside the kubeconfig, so a cluster made
# again is the same cluster to an emulator that already holds its two files.
[ -f "$OUT/secrets.yaml" ] || talosctl gen secrets --output-file "$OUT/secrets.yaml" >/dev/null
chmod 600 "$OUT/secrets.yaml"
talosctl gen config "$NAME" "https://$FIRST:6443" --output "$work" --with-docs=false --with-examples=false \
  --with-secrets "$OUT/secrets.yaml" \
  --additional-sans 127.0.0.1 --config-patch "@$work/mirrors.yaml" \
  --config-patch-control-plane "@$work/control-plane.yaml" --config-patch-worker "@$work/kubelet-worker.yaml" >/dev/null 2>&1
image=ghcr.io/siderolabs/talos:$(talosctl version --client --short | sed -n 's/^Talos //p')

# A machine: the container `talosctl cluster create docker` runs. Its configuration holds the
# secrets of the cluster and reaches it through the environment, never a command line.
machine() {
  local name=$1 type=$2 address=$3 memory=$4
  shift 4
  USERDATA=$(base64 -w0 "$work/$type.yaml") docker run -d --name "$NAME-$name" --hostname "$name" \
    --network "$NAME" --ip "$address" "$@" \
    --privileged --security-opt seccomp=unconfined --security-opt label=disable --read-only \
    --cpus 2 --memory "$memory" \
    --mount type=tmpfs,destination=/run --mount type=tmpfs,destination=/system --mount type=tmpfs,destination=/tmp \
    --mount type=volume,destination=/var --mount type=volume,destination=/system/state --mount type=volume,destination=/opt \
    -e PLATFORM=container -e "TALOSSKU=2CPU-${memory}RAM" -e USERDATA \
    --label talos.owned=true --label "talos.cluster.name=$NAME" --label "talos.type=$type" \
    "$image" >/dev/null
  echo "created $name ($address)"
}
i=0
for name in $(control_plane_names); do
  machine "$name" controlplane "$SUBNET_PREFIX.$((11 + i))" 2g \
    -p "127.0.0.1:$((KUBE_PORT + i)):6443" -p "127.0.0.1:$((TALOS_PORT + i)):50000"
  i=$((i + 1))
done
i=0
for name in $(worker_names); do
  machine "$name" worker "$SUBNET_PREFIX.$((21 + i))" 4g
  i=$((i + 1))
done

export TALOSCONFIG=$OUT/talosconfig KUBECONFIG=$OUT/kubeconfig
install -m 600 "$work/talosconfig" "$TALOSCONFIG"
talosctl config endpoint "127.0.0.1:$TALOS_PORT"
talosctl config node "$FIRST"

echo "waiting for the Talos API, then for etcd"
until talosctl bootstrap >/dev/null 2>&1; do sleep 2; done
until talosctl kubeconfig "$KUBECONFIG" --merge=false --force >/dev/null 2>&1; do sleep 2; done
kubectl config set-cluster "$NAME" --server "https://127.0.0.1:$KUBE_PORT" >/dev/null

nodes=$((CONTROL_PLANES + WORKERS))
echo "waiting for $CONTROL_PLANES etcd members and $nodes Ready nodes"
for _ in $(seq 1 240); do
  members=$(talosctl etcd members 2>/dev/null | grep -c ' cp-' || true)
  ready=$(kubectl get nodes --no-headers 2>/dev/null | grep -cw Ready || true)
  if [ "$members" -eq "$CONTROL_PLANES" ] && [ "$ready" -eq "$nodes" ]; then
    echo "Ready in $(($(date +%s) - start)) s"
    exec "$dir/info.sh"
  fi
  sleep 5
done
echo "timed out: $members etcd members, $ready Ready nodes" >&2
exit 1
