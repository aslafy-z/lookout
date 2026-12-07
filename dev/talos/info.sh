#!/usr/bin/env bash
# Prints where lookout-demo answers and how to reach it from an emulator. With --adb it also
# runs those adb lines on the device adb talks to (pin it with ANDROID_SERIAL).
set -euo pipefail
dir=$(cd "$(dirname "$0")" && pwd)
. "$dir/env.sh"

kube=$KUBE_PORT
talos=$TALOS_PORT
lines=(
  "adb reverse tcp:$kube tcp:$kube"
  "adb reverse tcp:$talos tcp:$talos"
  "adb push $OUT/kubeconfig /sdcard/Download/$NAME-kubeconfig"
  "adb push $OUT/talosconfig /sdcard/Download/$NAME-talosconfig"
)

cat <<EOF
kubeconfig   $OUT/kubeconfig    (Kubernetes API on 127.0.0.1:$kube)
talosconfig  $OUT/talosconfig   (Talos API of the first control plane on 127.0.0.1:$talos)

  export KUBECONFIG=$OUT/kubeconfig TALOSCONFIG=$OUT/talosconfig

From an emulator (mise run dev:talos:adb runs these):
EOF
printf '  %s\n' "${lines[@]}"
echo "then import both files from Downloads in Lookout: Settings, Clusters."

if [ "${1:-}" = "--adb" ]; then
  for line in "${lines[@]}"; do $line >/dev/null; done
  echo "done on ${ANDROID_SERIAL:-the attached device}"
fi
