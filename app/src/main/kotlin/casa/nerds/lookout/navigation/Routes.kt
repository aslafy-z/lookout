package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmObject
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ResourceTypes

private const val ARGO = "argoproj.io"
private const val CEPH = "ceph.rook.io"

/** The Rook kinds with a page of their own: block pools, filesystems and object stores. */
private val CEPH_POOL_KINDS = setOf("CephBlockPool", "CephFilesystem", "CephObjectStore")

/** What generates Argo CD applications: the list of apps is where its effect shows. An AppProject has a page of its own. */
private val ARGO_LIST_KINDS = setOf("ApplicationSet")

/** The Alertmanager objects of the Prometheus and VictoriaMetrics operators, each with its group. */
private val ALERTMANAGERS = mapOf("Alertmanager" to "monitoring.coreos.com", "VMAlertmanager" to "operator.victoriametrics.com")

/** The machine page a Node opens on: a Node and its machine are one page. */
fun machineScreen(key: ObjectKey): MachineKey? = if (key.kind == "Node" && key.group.isNullOrEmpty()) MachineKey(null, key.name) else null

/**
 * The page of an object a Helm manifest names, when the cluster or Lookout knows its kind: from
 * [catalog], else among the built-in kinds. A namespaced object the manifest gives no namespace
 * is in [releaseNamespace], where Helm installed it.
 */
fun helmObjectKey(obj: HelmObject, releaseNamespace: String, catalog: ApiCatalog?): ObjectKey? {
  val known = catalog?.find(obj.kind, obj.group) ?: ResourceTypes.forKind(obj.kind)?.takeIf { it.group == obj.group }?.let { ApiKind(it, obj.kind.lowercase(), emptyList()) } ?: return null
  return ObjectKey(obj.kind, if (known.type.namespaced) obj.namespace ?: releaseNamespace else null, obj.name, obj.group.takeIf { !known.builtIn && it.isNotEmpty() })
}

/**
 * The integration screen an object has, when Lookout has one: an Argo CD Application opens the
 * app detail, a CephCluster the Ceph screen on it, a Ceph pool, filesystem or object store its
 * page, an Alertmanager its alerts, a Helm release its page, whichever way it
 * was reached (Search, Events, a link). A null group (an event names kinds without their group)
 * counts as the integration's, except for a Helm release: it is no API kind, so no event names
 * one and only Lookout's own group for it tells it from a custom kind called Release.
 */
fun integrationScreen(key: ObjectKey): NavKey? =
  when {
    key.kind == "Application" && key.group in setOf(null, ARGO) && key.namespace != null -> ArgoAppKey(key.namespace, key.name)
    key.kind in ARGO_LIST_KINDS && key.group in setOf(null, ARGO) -> ArgoAppsKey
    key.kind == "CephCluster" && key.group in setOf(null, CEPH) -> key.namespace?.let(::CephClusterKey) ?: CephKey
    key.kind in CEPH_POOL_KINDS && key.group in setOf(null, CEPH) -> key.namespace?.let { CephPoolKey(key.kind, it, key.name) } ?: CephKey
    key.kind in ALERTMANAGERS && key.group in setOf(null, ALERTMANAGERS[key.kind]) -> AlertsKey
    key.kind == Helm.KIND && key.group == Helm.GROUP -> key.namespace?.let { HelmReleaseKey(it, key.name) } ?: HelmReleasesKey
    else -> null
  }
