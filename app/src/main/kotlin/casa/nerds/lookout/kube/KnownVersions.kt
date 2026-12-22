package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt

/** The version of a kind in a group Lookout's designed code reads on a cluster ([KnownVersions.pick] on what it serves), or null. */
typealias VersionOf = suspend (group: String, kind: String) -> String?

/** A kind Lookout has designed code for (a page, a screen, a read for Now, a write), with the [versions] that code reads, newest first. */
data class Known(val group: String, val kind: String, val versions: List<String>)

/**
 * The one place that says which versions of an integration's kinds Lookout's designed code
 * knows. A kind is read, written and shown on its designed page or screen only at one of these
 * versions, the newest the cluster serves ([pick]); a cluster that serves it at none of them
 * gets the generic page, and the integration's reads for Now are skipped. A new version of a
 * CRD is added here once its page has been checked against it.
 */
object KnownVersions {
  const val ARGO = "argoproj.io"
  const val CEPH = "ceph.rook.io"

  /** The kinds Velero serves at velero.io/v1. */
  private val VELERO_V1 =
    listOf(
      "Backup", "Restore", "Schedule", "BackupStorageLocation", "VolumeSnapshotLocation", "PodVolumeBackup", "PodVolumeRestore", "DeleteBackupRequest", "DownloadRequest",
      "ServerStatusRequest", "BackupRepository",
    )

  /** The kinds Kopiur serves at kopiur.home-operations.com/v1alpha1, all nine of its CRDs. */
  private val KOPIUR_V1ALPHA1 = listOf("Repository", "ClusterRepository", "SnapshotPolicy", "Snapshot", "SnapshotSchedule", "Restore", "Maintenance", "RepositoryReplication", "SnapshotReplication")

  val all: List<Known> =
    listOf(
      Known(ARGO, "Application", listOf("v1alpha1")),
      Known(ARGO, "ApplicationSet", listOf("v1alpha1")),
      Known(ARGO, "AppProject", listOf("v1alpha1")),
      Known(CEPH, "CephCluster", listOf("v1")),
      Known(CEPH, "CephBlockPool", listOf("v1")),
      Known(CEPH, "CephFilesystem", listOf("v1")),
      Known(CEPH, "CephObjectStore", listOf("v1")),
      Known(CrossplanePages.API, "Composition", listOf("v1")),
      Known(CrossplanePages.API, "CompositionRevision", listOf("v1")),
      // v2 only adds the scope of the composites.
      Known(CrossplanePages.API, "CompositeResourceDefinition", listOf("v2", "v1")),
      Known(IntegrationPages.CERT_MANAGER, "Certificate", listOf("v1")),
      Known(IntegrationPages.CERT_MANAGER, "Issuer", listOf("v1")),
      Known(IntegrationPages.CERT_MANAGER, "ClusterIssuer", listOf("v1")),
      Known(IntegrationPages.CERT_MANAGER, "CertificateRequest", listOf("v1")),
      Known(IntegrationPages.CNPG, "Cluster", listOf("v1")),
      Known(IntegrationPages.CNPG, "Backup", listOf("v1")),
      // v1 is v1beta1 promoted without a change of shape.
      Known(IntegrationPages.GATEWAY, "Gateway", listOf("v1", "v1beta1")),
      Known(IntegrationPages.GATEWAY, "GatewayClass", listOf("v1", "v1beta1")),
      Known(IntegrationPages.GATEWAY, "HTTPRoute", listOf("v1", "v1beta1")),
      // As the experimental channel v1.7.0 serves them: its v1alpha2 and v1alpha3 routes have the fields of v1.
      Known(IntegrationPages.GATEWAY, "GRPCRoute", listOf("v1")),
      Known(IntegrationPages.GATEWAY, "TLSRoute", listOf("v1", "v1alpha3", "v1alpha2")),
      Known(IntegrationPages.GATEWAY, "TCPRoute", listOf("v1", "v1alpha2")),
      Known(IntegrationPages.GATEWAY, "UDPRoute", listOf("v1", "v1alpha2")),
      Known(IntegrationPages.GATEWAY, "ReferenceGrant", listOf("v1", "v1beta1")),
      Known(EndpointSlices.GROUP, "EndpointSlice", listOf("v1")),
      // v1beta1 nests a device's fields under `basic`; v1beta2 has the shape of v1 where Dra reads it.
      Known(Dra.GROUP, Dra.CLAIM, listOf("v1", "v1beta2")),
      Known(Dra.GROUP, Dra.SLICE, listOf("v1", "v1beta2")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMSingle", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMCluster", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMAgent", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMAlert", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMRule", listOf("v1beta1")),
      Known(IntegrationPages.PROMETHEUS, "PrometheusRule", listOf("v1")),
      // The Prometheus operator v0.95 and the VictoriaMetrics operator v0.75, checked on kind.
      Known(IntegrationPages.PROMETHEUS, "ServiceMonitor", listOf("v1")),
      Known(IntegrationPages.PROMETHEUS, "PodMonitor", listOf("v1")),
      Known(IntegrationPages.PROMETHEUS, "Probe", listOf("v1")),
      Known(IntegrationPages.PROMETHEUS, "ScrapeConfig", listOf("v1alpha1")),
      Known(IntegrationPages.PROMETHEUS, "Prometheus", listOf("v1")),
      Known(IntegrationPages.PROMETHEUS, "PrometheusAgent", listOf("v1alpha1")),
      Known(IntegrationPages.PROMETHEUS, "Alertmanager", listOf("v1")),
      Known(IntegrationPages.PROMETHEUS, "ThanosRuler", listOf("v1")),
      Known(IntegrationPages.PROMETHEUS, "AlertmanagerConfig", listOf("v1alpha1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMServiceScrape", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMPodScrape", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMNodeScrape", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMProbe", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMScrapeConfig", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMAlertmanager", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMAlertmanagerConfig", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMAuth", listOf("v1beta1")),
      Known(IntegrationPages.VICTORIA_METRICS, "VMUser", listOf("v1beta1")),
      Known(IntegrationPages.FLUX_KUSTOMIZE, "Kustomization", listOf("v1")),
      // v2beta1 has no history: the page reads the last applied revision instead.
      Known(IntegrationPages.FLUX_HELM, "HelmRelease", listOf("v2", "v2beta2", "v2beta1")),
      // The sources of both keep the shape of their conditions from v1beta2 to v1.
      Known(IntegrationPages.FLUX_SOURCE, "GitRepository", listOf("v1", "v1beta2")),
      Known(IntegrationPages.FLUX_SOURCE, "OCIRepository", listOf("v1", "v1beta2")),
      Known(IntegrationPages.FLUX_SOURCE, "Bucket", listOf("v1", "v1beta2")),
      Known(IntegrationPages.FLUX_SOURCE, "HelmRepository", listOf("v1", "v1beta2")),
      Known(IntegrationPages.FLUX_SOURCE, "HelmChart", listOf("v1", "v1beta2")),
      Known(Karpenter.GROUP, "NodePool", listOf("v1")),
      Known(Karpenter.GROUP, "NodeClaim", listOf("v1")),
      Known(Karpenter.AWS, "EC2NodeClass", listOf("v1")),
      Known(Karpenter.AZURE, "AKSNodeClass", listOf("v1beta1")),
      Known(IntegrationPages.AUTOSCALING, "ProvisioningRequest", listOf("v1")),
      Known(IntegrationPages.AUTOSCALING, "CapacityBuffer", listOf("v1beta1")),
      Known(Vpas.GROUP, Vpas.KIND, listOf("v1")),
      Known(NetworkPolicies.KUBERNETES, "NetworkPolicy", listOf("v1")),
      Known(NetworkPolicies.CILIUM, "CiliumNetworkPolicy", listOf("v2")),
      Known(NetworkPolicies.CILIUM, "CiliumClusterwideNetworkPolicy", listOf("v2")),
      // The Calico API server serves projectcalico.org; without it, the same shapes are its CRDs'.
      Known(NetworkPolicies.CALICO, "NetworkPolicy", listOf("v3")),
      Known(NetworkPolicies.CALICO, "GlobalNetworkPolicy", listOf("v3")),
      Known(NetworkPolicies.CALICO_CRD, "NetworkPolicy", listOf("v1")),
      Known(NetworkPolicies.CALICO_CRD, "GlobalNetworkPolicy", listOf("v1")),
      // The admission objects keep their shape from beta to v1.
      Known(Admission.GROUP, "MutatingWebhookConfiguration", listOf("v1")),
      Known(Admission.GROUP, "ValidatingWebhookConfiguration", listOf("v1")),
      Known(Admission.GROUP, "ValidatingAdmissionPolicy", listOf("v1", "v1beta1")),
      Known(Admission.GROUP, "ValidatingAdmissionPolicyBinding", listOf("v1", "v1beta1")),
      Known(Admission.GROUP, "MutatingAdmissionPolicy", listOf("v1", "v1beta1", "v1alpha1")),
      Known(Admission.GROUP, "MutatingAdmissionPolicyBinding", listOf("v1", "v1beta1", "v1alpha1")),
    ) +
      CrossplanePages.PACKAGE_KINDS.map { Known(CrossplanePages.PACKAGES, it, listOf("v1")) } +
      VELERO_V1.map { Known(VeleroPages.GROUP, it, listOf("v1")) } +
      listOf("DataUpload", "DataDownload").map { Known(VeleroPages.GROUP, it, listOf("v2alpha1")) } +
      KOPIUR_V1ALPHA1.map { Known(KopiurPages.GROUP, it, listOf("v1alpha1")) }

  private val byKind = all.associateBy { it.group to it.kind }

  /** What Lookout knows of [kind] in [group]; null when it has no designed code for it. */
  fun of(group: String, kind: String): Known? = byKind[group to kind]

  /** The newest version of [kind] in [group] Lookout knows among the [served] ones; null when it knows none of them, or has no designed code for the kind. */
  fun pick(group: String, kind: String, served: Collection<String>): String? = of(group, kind)?.versions?.firstOrNull { it in served }

  /** How an object page reads an object: at [type]; with its designed page and actions only when [designed]; [note] says why it is generic. */
  data class PageRead(val type: ResourceType, val designed: Boolean, val note: Txt?)

  /**
   * How an object page reads an object of [served], the kind as the catalog serves it: at the
   * version its designed page knows, or, where the cluster serves none of them, as served on the
   * generic page, with a line that says so. A kind without designed code is read as served.
   */
  suspend fun pageRead(served: ResourceType, versionOf: VersionOf): PageRead {
    if (of(served.group, served.kind) == null) return PageRead(served, designed = true, note = null)
    val version = versionOf(served.group, served.kind) ?: return PageRead(served, designed = false, note = txt(R.string.object_version_unknown, served.kind, served.version))
    return PageRead(served.copy(version = version), designed = true, note = null)
  }

  /** [version], as [versionOf][VersionOf] gave it for [kind], for a read or a write that cannot go without; refused in words when it is null. */
  fun needed(kind: String, version: String?): String = version ?: throw TxtException(txt(R.string.error_kind_version_unknown, kind))

  /**
   * Whether the cluster serves a kind of [groups] at a version Lookout knows, from the versions
   * each group serves ([served]): by group, as discovery reads them. A group whose versions are
   * not known counts as served.
   */
  fun servesAny(groups: Collection<String>, served: Map<String, List<String>>): Boolean =
    groups.any { g -> served[g]?.let { versions -> all.any { it.group == g && it.versions.any(versions::contains) } } ?: true }
}
