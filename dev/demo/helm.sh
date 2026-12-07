#!/usr/bin/env bash
# Installs the demo's Helm releases with the helm CLI, run by apply.sh. The chart of helm/app is
# packaged under the name and the versions of the real chart at each revision, so nothing is
# pulled, and each revision gets its values from helm/values:
#   home/homepage           four revisions: an install, two upgrades, and a rollback to the second
#   monitoring/uptime-kuma  an install, then an upgrade to a chart that changes the selector of
#                           its Deployment: the API server refuses it and the release is failed
#   gateway/cloudflared     an install and an upgrade, with a fake tunnel token in its values
# Running it again leaves the releases that exist as they are.
set -euo pipefail
dir=$(cd "$(dirname "$0")" && pwd)
. "$dir/../talos/env.sh"
values=$dir/helm/values

# Only ever this cluster: the kubeconfig is the one dev:talos wrote, never the caller's.
export KUBECONFIG=$OUT/kubeconfig
if [ "$(kubectl config current-context 2>/dev/null)" != "admin@$NAME" ]; then
  echo "no cluster $NAME: run 'mise run dev:talos' first" >&2
  exit 1
fi
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Helm 3 from mise when it is not on the PATH. The stand-in runs as root, which the API server
# warns about at each install: those warnings are left out.
if command -v helm >/dev/null && helm version >/dev/null 2>&1; then
  helm() { command helm "$@" 2> >(grep -v 'would violate PodSecurity' >&2); }
else
  helm() { mise exec helm@3 -- helm "$@" 2> >(grep -v 'would violate PodSecurity' >&2); }
fi

# The chart of helm/app as the chart $1 at version $2 of application $3; a fourth argument is
# the component a chart adds to its selector.
chart() {
  local name=$1 version=$2 app=$3 component=${4:-}
  rm -rf "${work:?}/$name"
  cp -r "$dir/helm/app" "$work/$name"
  sed -i -e "s/^name: .*/name: $name/" -e "s/^description: .*/description: $name, as the demo homelab runs it/" "$work/$name/Chart.yaml"
  [ -z "$component" ] || printf 'annotations:\n  component: %s\n' "$component" >>"$work/$name/Chart.yaml"
  helm package "$work/$name" --version "$version" --app-version "$app" -d "$work" >/dev/null
  echo "$work/$name-$version.tgz"
}

has() { helm -n "$1" status "$2" >/dev/null 2>&1; }

if ! has home homepage; then
  helm -n home install homepage "$(chart homepage 2.0.1 v1.2.0)" -f "$values/homepage-1.yaml" >/dev/null
  helm -n home upgrade homepage "$(chart homepage 2.1.0 v1.3.2)" -f "$values/homepage-2.yaml" >/dev/null
  helm -n home upgrade homepage "$(chart homepage 2.1.1 v1.4.0)" -f "$values/homepage-3.yaml" >/dev/null
  helm -n home rollback homepage 2 >/dev/null
fi

if ! has monitoring uptime-kuma; then
  helm -n monitoring install uptime-kuma "$(chart uptime-kuma 2.21.2 1.23.16)" -f "$values/uptime-kuma-1.yaml" >/dev/null
  if helm -n monitoring upgrade uptime-kuma "$(chart uptime-kuma 3.0.0 2.0.2 server)" -f "$values/uptime-kuma-2.yaml" >/dev/null 2>&1; then
    echo "the upgrade of uptime-kuma was meant to fail" >&2
    exit 1
  fi
fi

if ! has gateway cloudflared; then
  helm -n gateway install cloudflared "$(chart cloudflared 1.8.0 2025.11.1)" -f "$values/cloudflared-1.yaml" >/dev/null
  helm -n gateway upgrade cloudflared "$(chart cloudflared 1.8.1 2025.11.1)" -f "$values/cloudflared-2.yaml" >/dev/null
fi

helm list -A --filter 'homepage|uptime-kuma|cloudflared'
