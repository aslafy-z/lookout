package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import casa.nerds.lookout.data.Clients
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.Owned
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.machines.rememberClusterData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** The rows of a Resources tab, null while they are read or when there is none, and the [reads] they come from, which a pull asks again. */
class OwnedRows(val rows: Managed?, val reads: List<Resource<*>>)

/**
 * What the object of [key], of a custom kind, owns in its namespace ([Owned]), for its Resources
 * tab: the pods from the cluster's own list, as current as on Now; the other kinds from one read
 * of the namespace shared by the pages of its objects, every 5 minutes while one shows; and with
 * a claim among them the fill of the cluster's volumes, the read Now shares. Null for a built-in
 * kind or a cluster-wide object; no rows while it is read, or when it owns none.
 */
@Composable
fun rememberOwned(key: ObjectKey, uid: String): OwnedRows? {
  val namespace = key.namespace
  if (namespace == null || uid.isEmpty() || !Owned.reads(key.kind, key.group)) return null
  val podList = rememberClusterData()?.pods ?: return null
  val otherKinds = rememberRead("owned|$namespace", ClusterData.SLOW_POLL) { ownedIndex(namespace) } ?: return null
  val pods = podList.collectOnPage().value
  val others = otherKinds.collectOnPage().value.value
  val owned by produceState<Managed?>(null, pods.value, pods.error, others, uid) { value = withContext(Dispatchers.Default) { Owned.objects(namespace, pods, others)?.let { Owned.of(uid, it) } } }
  val use = if (owned?.let(Owned::hasClaim) == true) rememberVolumeUse()?.collectOnPage()?.value?.value else null
  return remember(owned, use, podList, otherKinds) { OwnedRows(owned?.let { o -> use?.let { Owned.filled(o, it) } ?: o }, listOf(podList, otherKinds)) }
}

/** The objects of [namespace] of the kinds an operator makes, pods aside; a kind the credentials may not list there is left out. */
private suspend fun Clients.ownedIndex(namespace: String): List<IndexedObject> {
  val kube = kube()
  val results =
    coroutineScope {
      Owned.CHILDREN.mapNotNull(ResourceTypes::forKind).map { type ->
        async {
          try {
            Result.success(kube.listMetadata(type, namespace))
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
