package casa.nerds.lookout.data

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** What the cluster says of the objects a person pinned. */
object PinReads {
  /**
   * The [pins] that are no longer in the cluster, each asked for by its name: a list held may be
   * older than the object. One the cluster answers for in another way (refused, a kind it does
   * not serve, an error of its own) is not told as gone. A read cut on the way fails. [served]
   * gives the kinds the cluster serves, asked only for a pin of a kind Lookout has no version of.
   */
  suspend fun gone(kube: KubeClient, pins: Collection<ObjectKey>, served: suspend () -> ApiCatalog): Set<ObjectKey> {
    val catalog =
      if (pins.all { it.fixedType() != null }) null
      else
        try {
          served()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          null
        }
    return coroutineScope {
      pins
        .map { pin ->
          async {
            val type = pin.fixedType() ?: catalog?.find(pin.kind, pin.group)?.type
            pin.takeIf { type != null && kube.lacks(type.path(pin.namespace, pin.name)) }
          }
        }
        .awaitAll()
        .filterNotNullTo(HashSet())
    }
  }

  /** The type of a built-in kind, served at the same version by every cluster. */
  private fun ObjectKey.fixedType(): ResourceType? = ResourceTypes.forKind(kind)?.takeIf { (group.isNullOrEmpty() || it.group == group) && KnownVersions.of(it.group, it.kind) == null }

  private suspend fun KubeClient.lacks(path: String): Boolean =
    try {
      metadataOf(path)
      false
    } catch (e: KubeApiException) {
      e.missing
    }
}
