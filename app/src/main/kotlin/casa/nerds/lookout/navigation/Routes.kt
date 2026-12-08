package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmObject
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.ResourceTypes

private const val ARGO = KnownVersions.ARGO

/** Whether [catalog] serves the integration kind [key] names, of its group when it names none, only at versions Lookout does not know. */
private fun unknownVersion(key: ObjectKey, catalog: ApiCatalog): Boolean {
  val group = key.group ?: ARGO.takeIf { KnownVersions.of(it, key.kind) != null } ?: return false
  if (KnownVersions.of(group, key.kind) == null) return false
  return catalog.find(key.kind, group) != null && catalog.version(group, key.kind) == null
}

/**
 * What generates Argo CD applications: the list of apps is where its effect shows. An
 * Application and an AppProject open on the object page, whose Overview Lookout designed.
 */
private val ARGO_LIST_KINDS = setOf("ApplicationSet")

/**
 * The Alertmanager objects that open the alerts, each with its group: the VictoriaMetrics
 * operator's. The Prometheus operator's Alertmanager has a page of its own (replicas, version,
 * the AlertmanagerConfigs it selects).
 */
private val ALERTMANAGERS = mapOf("VMAlertmanager" to "operator.victoriametrics.com")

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
 * The integration screen an object has in place of the object page, when Lookout has one: an
 * ApplicationSet opens the list of Argo CD apps, a VMAlertmanager its alerts (an Alertmanager of the
 * Prometheus operator has a page of its own), a Helm release its
 * page, whichever way it was reached (Search, Events, a link). A null group (an event names
 * kinds without their group) counts as the integration's, except for a Helm release: it is no
 * API kind, so no event names one and only Lookout's own group for it tells it from a custom
 * kind called Release. Where [catalog] says the cluster serves the kind at no version the screen
 * knows ([KnownVersions]), there is none: the object opens on the generic page. An Argo CD
 * Application, a CephCluster and a Ceph pool, filesystem or object store open on the object
 * page, which draws their designed Overview at a version it knows.
 */
fun integrationScreen(key: ObjectKey, catalog: ApiCatalog? = null): NavKey? =
  when {
    catalog != null && unknownVersion(key, catalog) -> null
    key.kind in ARGO_LIST_KINDS && key.group in setOf(null, ARGO) -> ArgoAppsKey
    key.kind in ALERTMANAGERS && key.group in setOf(null, ALERTMANAGERS[key.kind]) -> AlertsKey
    key.kind == Helm.KIND && key.group == Helm.GROUP -> key.namespace?.let { HelmReleaseKey(it, key.name) } ?: HelmReleasesKey
    else -> null
  }
