package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey

private const val ARGO = "argoproj.io"
private const val CEPH = "ceph.rook.io"

/** The Rook kinds with a page of their own: block pools, filesystems and object stores. */
private val CEPH_POOL_KINDS = setOf("CephBlockPool", "CephFilesystem", "CephObjectStore")

/** What generates or scopes Argo CD applications: the list of apps is where their effect shows. */
private val ARGO_LIST_KINDS = setOf("ApplicationSet", "AppProject")

/** The Alertmanager objects of the Prometheus and VictoriaMetrics operators, each with its group. */
private val ALERTMANAGERS = mapOf("Alertmanager" to "monitoring.coreos.com", "VMAlertmanager" to "operator.victoriametrics.com")

/** The machine page a Node opens on: a Node and its machine are one page. */
fun machineScreen(key: ObjectKey): MachineKey? = if (key.kind == "Node" && key.group.isNullOrEmpty()) MachineKey(null, key.name) else null

/**
 * The integration screen an object has, when Lookout has one: an Argo CD Application opens the
 * app detail, a CephCluster the Ceph screen on it, a Ceph pool, filesystem or object store its
 * page, an Alertmanager its alerts, whichever way it
 * was reached (Search, Events, a link). A null group (an event names kinds without their group)
 * counts as the integration's.
 */
fun integrationScreen(key: ObjectKey): NavKey? =
  when {
    key.kind == "Application" && key.group in setOf(null, ARGO) && key.namespace != null -> ArgoAppKey(key.namespace, key.name)
    key.kind in ARGO_LIST_KINDS && key.group in setOf(null, ARGO) -> ArgoAppsKey
    key.kind == "CephCluster" && key.group in setOf(null, CEPH) -> key.namespace?.let(::CephClusterKey) ?: CephKey
    key.kind in CEPH_POOL_KINDS && key.group in setOf(null, CEPH) -> key.namespace?.let { CephPoolKey(key.kind, it, key.name) } ?: CephKey
    key.kind in ALERTMANAGERS && key.group in setOf(null, ALERTMANAGERS[key.kind]) -> AlertsKey
    else -> null
  }
