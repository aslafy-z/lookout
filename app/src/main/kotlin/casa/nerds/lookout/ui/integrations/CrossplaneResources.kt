package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Clients
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.Crossplane
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.objectKeyOf
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.machines.rememberClusterData
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * The Resources tab of a Crossplane composite: each part it names read for its state, then what
 * those parts made in turn (the pods of a Deployment the composition makes), which the composite
 * owns too. A composite made of nothing yet lists what it owns.
 */
object CrossplaneResources : ModuleResources {
  override fun has(group: String, kind: String, obj: JsonObject): Boolean = Crossplane.isComposite(obj)

  override val withOwned = true

  @Composable
  override fun resources(key: ObjectKey, uid: String, obj: JsonObject, owned: Managed?): Managed? {
    val data = rememberClusterData() ?: return null
    val refs = remember(obj) { Crossplane.parts(obj) }
    if (refs.isEmpty()) return owned
    val catalog = data.catalog.collectOnPage().value.value
    val parts = rememberParts(data, refs, key, uid)?.collectOnPage()?.value?.value
    val made by
      produceState<Managed?>(null, parts, catalog) {
        value = parts?.let { withContext(Dispatchers.Default) { Crossplane.managed(it, { ref -> objectKeyOf(ref.group.orEmpty(), ref.kind, ref.namespace, ref.name, catalog) }, Instant.now()) } }
      }
    return remember(made, owned) {
      made?.let { m ->
        val named = m.rows.mapTo(HashSet()) { it.id }
        m.copy(rows = Managed.sorted(m.rows + owned?.rows.orEmpty().filter { it.id !in named }))
      }
    }
  }

  @Composable
  override fun reads(key: ObjectKey, uid: String, obj: JsonObject): List<Resource<*>> {
    val data = rememberClusterData() ?: return emptyList()
    val refs = remember(obj) { Crossplane.parts(obj) }
    return if (refs.isEmpty()) emptyList() else listOfNotNull(rememberParts(data, refs, key, uid))
  }

  @Composable private fun rememberParts(data: ClusterData, refs: List<Ref>, key: ObjectKey, uid: String): Resource<List<Crossplane.Part>>? = rememberRead("composite|$uid|${refs.hashCode()}") { parts(data, refs, key.namespace) }
}

/** Each of [refs] read whole, one of a kind in a namespace in that of the composite, [namespace], unless it names another. */
private suspend fun Clients.parts(data: ClusterData, refs: List<Ref>, namespace: String?): List<Crossplane.Part> {
  val kube = kube()
  return coroutineScope {
    refs.map { ref ->
      async {
        try {
          val type = data.kindOf(ref.kind, ref.group.orEmpty())?.type ?: return@async Crossplane.Part(ref, null, txt(R.string.crossplane_kind_unknown))
          val at = ref.copy(namespace = if (type.namespaced) ref.namespace ?: namespace else null)
          try {
            Crossplane.Part(at, kube.raw(type.path(at.namespace, at.name)))
          } catch (e: KubeApiException) {
            if (e.code == 404) Crossplane.Part(at, null) else throw e
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Crossplane.Part(ref, null, ReadFailure.of(e).sentence)
        }
      }
    }.awaitAll()
  }
}
