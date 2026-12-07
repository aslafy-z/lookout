# Names, addresses and ports shared by the scripts of this directory. Sourced, not run.
NAME=lookout-demo
OUT=${LOOKOUT_DEMO_DIR:-$HOME/.talos/$NAME}
CONTROL_PLANES=${LOOKOUT_DEMO_CONTROL_PLANES:-3}
WORKERS=${LOOKOUT_DEMO_WORKERS:-3}
# Away from 10.5.0.0/24, the default of `talosctl cluster create`, so both can run. Control
# planes take .11 and up, workers .21 and up, the registries .200 and up.
SUBNET_PREFIX=10.7.0
FIRST=$SUBNET_PREFIX.11
# Published on 127.0.0.1, the same at every run so the `adb reverse` lines never change:
# the APIs of the first control plane, and the registry that holds the demo's own images.
KUBE_PORT=${LOOKOUT_DEMO_KUBE_PORT:-26443}
TALOS_PORT=${LOOKOUT_DEMO_TALOS_PORT:-25000}
REGISTRY_PORT=${LOOKOUT_DEMO_REGISTRY_PORT:-25500}
REGISTRY=$NAME-registry
# What a machine tells Kubernetes it has for pods, as "cpus memory-in-GiB": the size of a
# small server, where the kubelet would otherwise announce the whole host six times.
CONTROL_PLANE_SIZE="4 8"
WORKER_SIZE="8 16"
# One pull-through cache per registry: name, upstream, last byte of its address.
MIRRORS="docker.io=https://registry-1.docker.io=201
ghcr.io=https://ghcr.io=202
registry.k8s.io=https://registry.k8s.io=203
quay.io=https://quay.io=204
gcr.io=https://gcr.io=205"

control_plane_names() { for i in $(seq 1 "$CONTROL_PLANES"); do echo "cp-$i"; done; }
worker_names() { for i in $(seq 1 "$WORKERS"); do echo "worker-$i"; done; }
