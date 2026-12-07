#!/usr/bin/env bash
# Loads the fixtures into the kind cluster named by $KUBECONFIG and fires a test alert.
# Only for a throwaway local cluster: it creates CRDs and objects.
set -euo pipefail
dir=$(dirname "$0")

# One minimal CRD (no schema) per line of the table: group, version, kind, plural, scope, and
# "status" for the kinds whose real CRD has a status subresource that Lookout writes through.
crds() {
  while read -r group version kind plural scope status; do
    [ -n "$group" ] || continue
    local subresources=""
    [ -z "$status" ] || subresources="subresources: {status: {}}"
    cat <<EOF
---
apiVersion: apiextensions.k8s.io/v1
kind: CustomResourceDefinition
metadata:
  name: $plural.$group
  # The API server asks this of every CRD in a *.k8s.io group.
  annotations: {api-approved.kubernetes.io: "unapproved, a schemaless stand-in for local development"}
spec:
  group: $group
  scope: $scope
  names: {kind: $kind, plural: $plural, singular: $(echo "$kind" | tr '[:upper:]' '[:lower:]')}
  versions:
  - name: $version
    served: true
    storage: true
    schema: {openAPIV3Schema: {type: object, x-kubernetes-preserve-unknown-fields: true}}
    $subresources
EOF
  done <<'EOF'
ceph.rook.io v1 CephFilesystem cephfilesystems Namespaced
ceph.rook.io v1 CephObjectStore cephobjectstores Namespaced
argoproj.io v1alpha1 ApplicationSet applicationsets Namespaced
argoproj.io v1alpha1 AppProject appprojects Namespaced
monitoring.coreos.com v1 Alertmanager alertmanagers Namespaced
monitoring.coreos.com v1 PrometheusRule prometheusrules Namespaced
operator.victoriametrics.com v1beta1 VMAlertmanager vmalertmanagers Namespaced
operator.victoriametrics.com v1beta1 VMSingle vmsingles Namespaced
operator.victoriametrics.com v1beta1 VMCluster vmclusters Namespaced
operator.victoriametrics.com v1beta1 VMAgent vmagents Namespaced
operator.victoriametrics.com v1beta1 VMAlert vmalerts Namespaced
operator.victoriametrics.com v1beta1 VMRule vmrules Namespaced
cert-manager.io v1 Certificate certificates Namespaced status
cert-manager.io v1 CertificateRequest certificaterequests Namespaced
cert-manager.io v1 Issuer issuers Namespaced
cert-manager.io v1 ClusterIssuer clusterissuers Cluster
postgresql.cnpg.io v1 Cluster clusters Namespaced status
postgresql.cnpg.io v1 Backup backups Namespaced
gateway.networking.k8s.io v1 GatewayClass gatewayclasses Cluster
gateway.networking.k8s.io v1 Gateway gateways Namespaced
gateway.networking.k8s.io v1 HTTPRoute httproutes Namespaced
kustomize.toolkit.fluxcd.io v1 Kustomization kustomizations Namespaced
helm.toolkit.fluxcd.io v2 HelmRelease helmreleases Namespaced
source.toolkit.fluxcd.io v1 GitRepository gitrepositories Namespaced
source.toolkit.fluxcd.io v1 HelmRepository helmrepositories Namespaced
EOF
}

# The fixtures name their dates relative to now (@-2d@, @+3d@, @-10h@, @+62d@), so a certificate
# is always three days from its end and a backup always ten hours old.
dated() {
  local file=$1 expr=() token
  for token in $(grep -o '@[+-][0-9]*[dhm]@' "$file" | sort -u); do
    local n=${token:1:-2} unit
    case ${token: -2:1} in
      d) unit=days ;;
      h) unit=hours ;;
      m) unit=minutes ;;
    esac
    expr+=(-e "s/$token/$(date -u -d "$n $unit" +%FT%TZ)/g")
  done
  sed "${expr[@]}" "$file"
}

kubectl apply -f "$dir/crds.yaml"
crds | kubectl apply -f -
kubectl wait --for=condition=Established crd --all --timeout=60s
kubectl apply -f "$dir/objects.yaml"
kubectl apply -f "$dir/ceph.yaml"
dated "$dir/integrations.yaml" | kubectl apply -f -
# Certificates and CloudNativePG clusters keep their status behind the status subresource.
dated "$dir/integrations-status.yaml" | kubectl apply -f -
dated "$dir/integrations-status.yaml" | kubectl apply --server-side --force-conflicts --field-manager=lookout-fixtures --subresource=status -f -
# The Helm fixtures need the helm CLI; the rest loads without it.
if command -v helm >/dev/null; then "$dir/helm.sh"; else echo "helm not found: skipping the Helm fixtures" >&2; fi
kubectl apply -f "$dir/metrics.yaml"
kubectl apply -f "$dir/shell.yaml"
kubectl apply -f "$dir/logs.yaml"
kubectl apply -f "$dir/rollout.yaml"
kubectl -n monitoring rollout status deploy/alertmanager --timeout=180s
kubectl -n monitoring rollout status deploy/vmsingle-lookout --timeout=180s
kubectl -n shell rollout status deploy/busybox --timeout=180s
kubectl -n logging rollout status deploy/vlsingle-lookout --timeout=180s
kubectl -n logging rollout status ds/vlagent --timeout=180s
kubectl -n monitoring exec deploy/alertmanager -- amtool alert add KubePodCrashLooping severity=warning namespace=media pod=immich-machine-learning \
  --annotation='summary="Pod media/immich-machine-learning is crash looping"' --alertmanager.url=http://localhost:9093
kubectl -n monitoring exec deploy/alertmanager -- amtool alert add NodeMemoryHighUtilization severity=warning node=lookout-control-plane \
  --annotation='summary="Memory above 90% for 15 minutes"' --alertmanager.url=http://localhost:9093
