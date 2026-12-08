#!/usr/bin/env bash
# Loads the network policy fixtures (netpol.yaml) into the kind cluster named by $KUBECONFIG:
# the CRDs of Cilium and Calico at pinned upstream releases, without running either, then the
# objects. Only for a throwaway local cluster: it creates CRDs and namespaces. The real Cilium
# CRDs take the place of the schemaless stand-ins dev:fixtures loads.
# Calico's projectcalico.org/v3 needs its API server, which this does not install: the Calico
# fixtures are crd.projectcalico.org/v1, whose objects have the same shape.
set -euo pipefail
dir=$(dirname "$0")

CILIUM=v1.20.5
CALICO=v3.33.1

cilium=https://raw.githubusercontent.com/cilium/cilium/$CILIUM/pkg/k8s/apis/cilium.io/client/crds/v2
for crd in ciliumnetworkpolicies ciliumclusterwidenetworkpolicies; do
  curl -fsSL "$cilium/$crd.yaml" | kubectl apply --server-side --force-conflicts -f -
done
# Calico ships all its CRDs in one manifest; the two policy kinds are enough here.
curl -fsSL "https://raw.githubusercontent.com/projectcalico/calico/$CALICO/manifests/crds.yaml" |
  python3 -c '
import sys, yaml
docs = [d for d in yaml.safe_load_all(sys.stdin) if d and d["metadata"]["name"] in ("networkpolicies.crd.projectcalico.org", "globalnetworkpolicies.crd.projectcalico.org")]
yaml.safe_dump_all(docs, sys.stdout)
' | kubectl apply --server-side --force-conflicts -f -
kubectl wait --for=condition=Established crd ciliumnetworkpolicies.cilium.io ciliumclusterwidenetworkpolicies.cilium.io networkpolicies.crd.projectcalico.org globalnetworkpolicies.crd.projectcalico.org --timeout=60s
kubectl apply -f "$dir/netpol.yaml"
