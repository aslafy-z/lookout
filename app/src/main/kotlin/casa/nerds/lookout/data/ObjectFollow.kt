package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeApiException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * An object as [watch] tells it (a [ClusterData.workloadWatch], started again when the API
 * server closes it or it fails), made into a [T] by [read], for as long as [going] holds on the
 * last one: that one is the last told. [going] is asked again every [tick] ms between two
 * events, so what ends with time alone (a refresh that waits too long) ends the follow too. It
 * ends at once, on a null, when the object is gone or the cluster does not let it be watched.
 */
fun <T : Any> followObject(watch: () -> Flow<WorkloadLive>, read: (JsonObject) -> T?, going: (T) -> Boolean, tick: Long = FOLLOW_TICK, retry: Long = FOLLOW_RETRY): Flow<T?> = channelFlow<T?> {
  var last: T? = null
  val over = CompletableDeferred<Unit>()
  launch {
    while (true) {
      delay(tick)
      val told = last
      if (told != null && !going(told)) break
    }
    over.complete(Unit)
  }
  launch {
    var wait = retry
    try {
      while (true) {
        try {
          watch().collect { live ->
            val obj = live.obj ?: throw Ended(gone = true)
            val told = read(obj) ?: return@collect
            last = told
            send(told)
            if (!going(told)) throw Ended(gone = false)
          }
          wait = retry
        } catch (e: Ended) {
          if (e.gone) send(null)
          break
        } catch (e: Exception) {
          currentCoroutineContext().ensureActive()
          if (e is KubeApiException && e.code in NOT_WATCHABLE) {
            send(null)
            break
          }
          delay(wait)
          wait = (wait * 2).coerceAtMost(FOLLOW_RETRY_MAX)
        }
      }
    } finally {
      over.complete(Unit)
    }
  }
  over.await()
  coroutineContext.cancelChildren()
}

/** The follow ends: the object is [gone], or it settled. */
private class Ended(val gone: Boolean) : Exception()

/** How often a follow asks whether its object still moves while the watch says nothing. */
const val FOLLOW_TICK = 1_000L

private const val FOLLOW_RETRY = 1_000L

private const val FOLLOW_RETRY_MAX = 30_000L
