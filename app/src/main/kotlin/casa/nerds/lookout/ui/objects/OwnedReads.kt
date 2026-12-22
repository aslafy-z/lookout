package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import casa.nerds.lookout.data.Clients
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.Owned
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * What the object of [key], of a custom kind, owns in its namespace ([Owned]), for its Resources
 * tab: one read of the namespace shared by the pages of its objects, every 5 minutes while one
 * shows, and with a claim among them the fill of the cluster's volumes, the read Now shares. Null for a built-in kind, a cluster-wide object, while it is read, or when it owns none.
 */
@Composable
fun rememberOwned(key: ObjectKey, uid: String): Managed? {
  val namespace = key.namespace
  if (namespace == null || uid.isEmpty() || !Owned.reads(key.kind, key.group)) return null
  val objects = rememberRead("owned|$namespace", ClusterData.SLOW_POLL) { ownedIndex(namespace) }?.collectOnPage()?.value?.value
  val owned by produceState<Managed?>(null, objects, uid) { value = objects?.let { withContext(Dispatchers.Default) { Owned.of(uid, it) } } }
  val use = if (owned?.let(Owned::hasClaim) == true) rememberVolumeUse()?.collectOnPage()?.value?.value else null
  return remember(owned, use) { owned?.let { o -> use?.let { Owned.filled(o, it) } ?: o } }
}

/** The objects of [namespace] of the kinds an operator makes, the pods whole; a kind the credentials may not list there is left out. */
private suspend fun Clients.ownedIndex(namespace: String): List<IndexedObject> {
  val kube = kube()
  val results =
    coroutineScope {
      Owned.CHILDREN.mapNotNull(ResourceTypes::forKind).map { type ->
        async {
          try {
            Result.success(if (type.kind == "Pod") kube.listPods(namespace).items.map(Owned::pod) else kube.listMetadata(type, namespace))
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Result.failure(e)
          }
        }
      }.awaitAll()
    }
  // Every list failing is a failure of the read, not an object that owns nothing.
  if (results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
  return results.flatMap { it.getOrDefault(emptyList()) }
}
