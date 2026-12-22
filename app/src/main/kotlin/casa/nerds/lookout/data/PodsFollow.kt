package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodList
import casa.nerds.lookout.kube.WatchEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile

/** [pods] as last told, and whether a watch keeps them [current]. */
class PodsNow(val pods: List<KubePod>, val current: Boolean)

/** How long to wait before a list of [pods] pods is read again: each comes whole, some kB of JSON. */
fun podsPause(pods: Int): Long =
  when {
    pods <= 50 -> 5_000L
    pods <= 200 -> 15_000L
    else -> 30_000L
  }

/**
 * The pods [list] gives, then all of them again at each change the [watch] from that list tells;
 * none when it gives null, their workload gone. A watch that ended, as the API server ends them
 * every few minutes, or failed, is followed by a new list after [podsPause]: credentials that may
 * list pods and not watch them get a list at each pause. A list that fails tells nothing, and is
 * tried again after a pause too.
 */
fun followPods(list: suspend () -> PodList?, watch: (version: String) -> Flow<WatchEvent<KubePod>>): Flow<PodsNow> = flow {
  var size = 0
  while (true) {
    delay(podsPause(size))
    val listed =
      try {
        list() ?: PodList()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        continue
      }
    val pods = listed.items.associateByTo(LinkedHashMap()) { it.metadata.name }
    emit(PodsNow(pods.values.toList(), current = true))
    listed.metadata.resourceVersion?.let { version ->
      watch(version)
        .takeWhile { it !is WatchEvent.Error }
        .catch { }
        .collect { event ->
          when (event) {
            is WatchEvent.Added -> pods[event.obj.metadata.name] = event.obj
            is WatchEvent.Modified -> pods[event.obj.metadata.name] = event.obj
            is WatchEvent.Deleted -> pods.remove(event.obj.metadata.name)
            else -> return@collect
          }
          emit(PodsNow(pods.values.toList(), current = true))
        }
    }
    emit(PodsNow(pods.values.toList(), current = false))
    size = pods.size
  }
}
