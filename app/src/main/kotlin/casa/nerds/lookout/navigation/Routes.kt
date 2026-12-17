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

/** The machine page a Node opens on: a Node and its machine are one page. */
fun machineScreen(key: ObjectKey): MachineKey? = if (key.kind == "Node" && key.group.isNullOrEmpty()) MachineKey(null, key.name) else null

/**
 * The page of an object a Helm manifest names, when the cluster or Lookout knows its kind: from
 * [catalog], else among the built-in kinds. A namespaced object the manifest gives no namespace
 * is in [releaseNamespace], where Helm installed it.
 */
fun helmObjectKey(obj: HelmObject, releaseNamespace: String, catalog: ApiCatalog?): ObjectKey? = objectKeyOf(obj.group, obj.kind, obj.namespace ?: releaseNamespace, obj.name, catalog)

/**
 * The page of the object of [kind] of [group] named [name] in [namespace] (left out for a kind
 * that is not namespaced), when the cluster or Lookout knows its kind: from [catalog], else among
 * the built-in kinds.
 */
fun objectKeyOf(group: String, kind: String, namespace: String?, name: String, catalog: ApiCatalog?): ObjectKey? {
  val known = catalog?.find(kind, group) ?: ResourceTypes.forKind(kind)?.takeIf { it.group == group }?.let { ApiKind(it, kind.lowercase(), emptyList()) } ?: return null
  return ObjectKey(kind, if (known.type.namespaced) namespace else null, name, group.takeIf { !known.builtIn && it.isNotEmpty() })
}

/**
 * The integration screen an object has in place of the object page, when Lookout has one: an
 * ApplicationSet opens the list of Argo CD apps, a Helm release its page, whichever way it was reached (Search, Events, a link). A null group (an event names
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
    key.kind == Helm.KIND && key.group == Helm.GROUP -> key.namespace?.let { HelmReleaseKey(it, key.name) } ?: HelmReleasesKey
    else -> null
  }

/**
 * Whether the page of [key] reads a Secret as it opens: a core Secret, and a Helm release, whose
 * page reads the Secret that stores it, however it was reached. Such a page waits for a tap.
 */
fun readsSecret(key: NavKey): Boolean =
  key is HelmReleaseKey || key is ObjectKey && ((key.kind == "Secret" && key.group.isNullOrEmpty()) || integrationScreen(key) is HelmReleaseKey)

