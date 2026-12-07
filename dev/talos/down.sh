#!/usr/bin/env bash
# Removes the cluster lookout-demo: its machines and their volumes, its registries and its
# network. Two things stay for the next cluster, and `--purge` removes them too: the image
# layers the pull-through caches hold, in their Docker volumes, and its certificate
# authorities, in secrets.yaml beside the kubeconfig.
set -euo pipefail
dir=$(cd "$(dirname "$0")" && pwd)
. "$dir/env.sh"

mirrors=()
for mirror in $MIRRORS; do
  mirrors+=("$NAME-mirror-$(echo "${mirror%%=*}" | tr . -)")
done

machines=$(docker ps -aq --filter "label=talos.cluster.name=$NAME")
[ -z "$machines" ] || docker rm -f -v $machines >/dev/null
docker rm -f -v "$REGISTRY" "${mirrors[@]}" >/dev/null 2>&1 || true
docker network rm "$NAME" >/dev/null 2>&1 || true
rm -f "$OUT/kubeconfig" "$OUT/talosconfig"
if [ "${1:-}" = "--purge" ]; then
  docker volume rm "${mirrors[@]}" >/dev/null 2>&1 || true
  rm -f "$OUT/secrets.yaml"
fi
echo "$NAME removed"
