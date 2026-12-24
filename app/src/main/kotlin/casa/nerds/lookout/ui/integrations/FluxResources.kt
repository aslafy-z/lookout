package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.FluxPages
import casa.nerds.lookout.integrations.ManagedIndex
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.objectKeyOf
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.machines.rememberClusterData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** The Resources tab of a Flux Kustomization: its inventory, each object with what Search's index holds of it. */
object FluxResources : ModuleResources {
  override fun has(group: String, kind: String, obj: JsonObject): Boolean = group == FluxPages.KUSTOMIZE && kind == "Kustomization"

  override val withOwned = false

  @Composable
  override fun resources(key: ObjectKey, uid: String, obj: JsonObject, owned: Managed?): Managed? {
    val data = rememberClusterData() ?: return null
    val index = rememberManagedIndex(data)
    val catalog = data.catalog.collectOnPage().value.value
    val managed by produceState<Managed?>(null, obj, index, catalog) { value = withContext(Dispatchers.Default) { ManagedIndex.flux(obj, { group, kind, namespace, name -> objectKeyOf(group, kind, namespace, name, catalog) }, index) } }
    return managed
  }

  @Composable override fun reads(key: ObjectKey, uid: String, obj: JsonObject): List<Resource<*>> = rememberClusterData()?.let { listOf(it.pods, it.metadata) }.orEmpty()
}
