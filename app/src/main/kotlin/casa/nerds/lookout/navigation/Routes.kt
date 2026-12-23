package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmObject
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ResourceTypes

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
 * The integration screen an object has in place of the object page, when Lookout has one: a Helm
 * release its page, whichever way it was reached (Search, Events, a link). Only Lookout's own
 * group for a release tells it from a custom kind called Release: it is no API kind, so no event
 * names one. The kinds of Argo CD and Rook Ceph open on the object page, which draws their
 * designed Overview at a version it knows.
 */
fun integrationScreen(key: ObjectKey): NavKey? =
  if (key.kind == Helm.KIND && key.group == Helm.GROUP) key.namespace?.let { HelmReleaseKey(it, key.name) } ?: HelmReleasesKey else null

/**
 * Whether the page of [key] reads a Secret as it opens: a core Secret, and a Helm release, whose
 * page reads the Secret that stores it, however it was reached. Such a page waits for a tap.
 */
fun readsSecret(key: NavKey): Boolean =
  key is HelmReleaseKey || key is ObjectKey && ((key.kind == "Secret" && key.group.isNullOrEmpty()) || integrationScreen(key) is HelmReleaseKey)

