package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.ResourceTypes

/** The machine page a Node opens on: a Node and its machine are one page. */
fun machineScreen(key: ObjectKey): MachineKey? = if (key.kind == "Node" && key.group.isNullOrEmpty()) MachineKey(null, key.name) else null

/**
 * The page of the object of [kind] of [group] named [name] in [namespace] (left out for a kind
 * that is not namespaced), when the cluster or Lookout knows its kind: from [catalog], else among
 * the built-in kinds.
 */
fun objectKeyOf(group: String, kind: String, namespace: String?, name: String, catalog: ApiCatalog?): ObjectKey? {
  val known = catalog?.find(kind, group) ?: ResourceTypes.forKind(kind)?.takeIf { it.group == group }?.let { ApiKind(it, kind.lowercase(), emptyList()) } ?: return null
  return ObjectKey(kind, if (known.type.namespaced) namespace else null, name, group.takeIf { !known.builtIn && it.isNotEmpty() })
}

/** The integration screen an object has in place of the object page, when Lookout has one ([IntegrationModules.screenOf]), whichever way it was reached. */
fun integrationScreen(key: ObjectKey): IntegrationScreen? = IntegrationModules.screenOf(key)

/**
 * Whether the page of [key] reads a Secret as it opens: a core Secret, an Ingress or a Gateway (those of its
 * certificates), or a screen of an integration that reads one, however it was reached. Such a page waits for a tap.
 */
fun readsSecret(key: NavKey): Boolean =
  when (key) {
    is IntegrationScreen -> key.readsSecret
    is ObjectKey -> key.builtIn == "Secret" || key.builtIn == "Ingress" || key.kind == "Gateway" && key.group == GatewayPages.GROUP || integrationScreen(key)?.readsSecret == true
    else -> false
  }
