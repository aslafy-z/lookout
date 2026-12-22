# What the fixtures and the demo (dev/demo) share: the stand-in CRDs and the relative dates.
# Sourced, not run.

# One minimal CRD (no schema) per line of the table: group, version, kind, plural, scope, and
# "status" for the kinds whose real CRD has a status subresource that Lookout writes through.
# An argument is a pattern (grep -E) of the lines to leave out.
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
  done < <(grep -Ev "${1:-^$}" <<'EOF'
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
gateway.networking.k8s.io v1 GRPCRoute grpcroutes Namespaced
gateway.networking.k8s.io v1 TLSRoute tlsroutes Namespaced
gateway.networking.k8s.io v1 TCPRoute tcproutes Namespaced
gateway.networking.k8s.io v1 UDPRoute udproutes Namespaced
gateway.networking.k8s.io v1 ReferenceGrant referencegrants Namespaced
cilium.io v2 CiliumNetworkPolicy ciliumnetworkpolicies Namespaced
cilium.io v2 CiliumClusterwideNetworkPolicy ciliumclusterwidenetworkpolicies Cluster
kustomize.toolkit.fluxcd.io v1 Kustomization kustomizations Namespaced
helm.toolkit.fluxcd.io v2 HelmRelease helmreleases Namespaced
source.toolkit.fluxcd.io v1 GitRepository gitrepositories Namespaced
source.toolkit.fluxcd.io v1 HelmRepository helmrepositories Namespaced
velero.io v1 Backup backups Namespaced
velero.io v1 Restore restores Namespaced
velero.io v1 Schedule schedules Namespaced
velero.io v1 BackupStorageLocation backupstoragelocations Namespaced
velero.io v1 VolumeSnapshotLocation volumesnapshotlocations Namespaced
velero.io v1 PodVolumeBackup podvolumebackups Namespaced
velero.io v1 PodVolumeRestore podvolumerestores Namespaced
velero.io v1 DeleteBackupRequest deletebackuprequests Namespaced
velero.io v1 BackupRepository backuprepositories Namespaced
velero.io v2alpha1 DataUpload datauploads Namespaced
velero.io v2alpha1 DataDownload datadownloads Namespaced
kopiur.home-operations.com v1alpha1 Repository repositories Namespaced
kopiur.home-operations.com v1alpha1 ClusterRepository clusterrepositories Cluster
kopiur.home-operations.com v1alpha1 SnapshotPolicy snapshotpolicies Namespaced
kopiur.home-operations.com v1alpha1 SnapshotSchedule snapshotschedules Namespaced
kopiur.home-operations.com v1alpha1 Snapshot snapshots Namespaced
kopiur.home-operations.com v1alpha1 Restore restores Namespaced
kopiur.home-operations.com v1alpha1 Maintenance maintenances Namespaced
kopiur.home-operations.com v1alpha1 RepositoryReplication repositoryreplications Namespaced
kopiur.home-operations.com v1alpha1 SnapshotReplication snapshotreplications Namespaced
apiextensions.crossplane.io v2 CompositeResourceDefinition compositeresourcedefinitions Cluster
apiextensions.crossplane.io v1 Composition compositions Cluster
apiextensions.crossplane.io v1 CompositionRevision compositionrevisions Cluster
pkg.crossplane.io v1 Provider providers Cluster
pkg.crossplane.io v1 ProviderRevision providerrevisions Cluster
pkg.crossplane.io v1 Function functions Cluster
kubernetes.m.crossplane.io v1alpha1 Object objects Namespaced
s3.aws.m.upbound.io v1beta1 Bucket buckets Namespaced
platform.example.com v1 Website websites Namespaced
karpenter.sh v1 NodePool nodepools Cluster status
karpenter.sh v1 NodeClaim nodeclaims Cluster status
karpenter.k8s.aws v1 EC2NodeClass ec2nodeclasses Cluster status
autoscaling.x-k8s.io v1 ProvisioningRequest provisioningrequests Namespaced status
autoscaling.k8s.io v1 VerticalPodAutoscaler verticalpodautoscalers Namespaced status
autoscaling.k8s.io v1 VerticalPodAutoscalerCheckpoint verticalpodautoscalercheckpoints Namespaced
EOF
  )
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
  if [ ${#expr[@]} -eq 0 ]; then cat "$file"; else sed "${expr[@]}" "$file"; fi
}
