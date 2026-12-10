package casa.nerds.lookout.data

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

/**
 * Items gathered for up to [ms] after the first of each batch, so a burst updates the screen once.
 * An item that is a whole burst by itself ([whole]) ends its batch at once.
 */
fun <T> Flow<T>.batched(ms: Long, whole: (T) -> Boolean = { false }): Flow<List<T>> = channelFlow {
  val batch = mutableListOf<T>()
  val flushes = ArrayList<Job>()
  fun take(): List<T> = synchronized(batch) { batch.toList().also { batch.clear() } }
  collect { item ->
    // A batch starts with its first item, though the flush of the one before still waits to send it.
    val first = synchronized(batch) { batch.isEmpty().also { batch += item } }
    if (whole(item)) {
      // With what gathered before it; the flush of that batch then finds nothing, or what came after.
      send(take())
    } else if (first) {
      flushes.removeAll { !it.isActive }
      flushes +=
        launch {
          delay(ms)
          take().takeIf { it.isNotEmpty() }?.let { send(it) }
        }
    }
  }
  // The flushes on their way first: what they took goes out before what is left.
  flushes.forEach { it.join() }
  take().takeIf { it.isNotEmpty() }?.let { send(it) }
}

/**
 * This flow, failing with [late] when its first item has not come [ms] after it was collected:
 * a stream that connects and then says nothing is told apart from one with nothing to say yet.
 */
fun <T> Flow<T>.startingWithin(ms: Long, late: () -> Exception): Flow<T> = channelFlow {
  var started = false
  val watchdog =
    launch {
      delay(ms)
      if (!started) throw late()
    }
  collect { item ->
    started = true
    watchdog.cancel()
    send(item)
  }
  watchdog.cancel()
}
