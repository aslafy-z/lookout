#!/usr/bin/env bash
# Loads crossplane.yaml into the kind cluster named by $KUBECONFIG. The parts of a composite name
# it by uid (@uid:shop@), so the composites, the first document set, are applied before them.
set -euo pipefail
dir=$(dirname "$0")

. "$dir/lib.sh"

file=$(mktemp)
trap 'rm -f "$file"' EXIT
dated "$dir/crossplane.yaml" >"$file"
sed '/^# PARTS$/,$d' "$file" | kubectl apply -f -
for name in shop blog; do
  uid=$(kubectl -n platform get websites.platform.example.com "$name" -o 'jsonpath={.metadata.uid}')
  sed -i "s/@uid:$name@/$uid/g" "$file"
done
sed '1,/^# PARTS$/d' "$file" | kubectl apply -f -
# What the Kubernetes provider applied carries no owner, only its name as the writer of the fields.
for name in shop blog; do
  kubectl -n platform create configmap "$name-settings" --from-literal=domain="$name.example.com" --dry-run=client -o yaml |
    kubectl apply --server-side --force-conflicts --field-manager="provider-kubernetes/$name-settings" -f -
done
