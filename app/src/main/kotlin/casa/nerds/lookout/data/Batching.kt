package casa.nerds.lookout.data

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

/** Items gathered for up to [ms] after the first of each batch, so a burst updates the screen once. */
fun <T> Flow<T>.batched(ms: Long): Flow<List<T>> = channelFlow {
  val batch = mutableListOf<T>()
  var flushing: Job? = null
  collect { item ->
    synchronized(batch) { batch += item }
    if (flushing?.isActive != true) {
      flushing =
        launch {
          delay(ms)
          val out = synchronized(batch) { batch.toList().also { batch.clear() } }
          send(out)
        }
    }
  }
  flushing?.join()
  val rest = synchronized(batch) { batch.toList() }
  if (rest.isNotEmpty()) send(rest)
}
