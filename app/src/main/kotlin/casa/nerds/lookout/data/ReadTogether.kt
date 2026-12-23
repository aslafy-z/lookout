package casa.nerds.lookout.data

import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Runs [reads] together and gives how each ended, in their order. One that fails within
 * [patience] ms in a way [again] says a second try may get past is asked once more. When some
 * still run after [patience], [show] gets what ended so far, the others as unanswered, then
 * again as each of them ends: one read that hangs does not hold the others back.
 */
internal suspend fun <T> readTogether(reads: List<suspend () -> T>, patience: Long, clock: () -> Long, again: (Throwable) -> Boolean, show: (List<Result<T>>) -> Unit): List<Result<T>> = coroutineScope {
  val ended = arrayOfNulls<Result<T>>(reads.size)
  var late = false
  // Called by one coroutine at a time, under the lock of [ended].
  fun tell() {
    if (late && ended.any { it != null } && ended.any { it == null }) show(ended.map { it ?: Result.failure(SocketTimeoutException("no answer yet")) })
  }
  val hurry = launch {
    delay(patience)
    synchronized(ended) {
      late = true
      tell()
    }
  }
  val all =
    reads.mapIndexed { i, read ->
      async {
        val start = clock()
        val first = caught(read)
        val result = if (first.exceptionOrNull()?.let(again) == true && clock() - start < patience) caught(read) else first
        synchronized(ended) {
          ended[i] = result
          tell()
        }
        result
      }
    }
  all.map { it.await() }.also { hurry.cancel() }
}

private suspend fun <T> caught(read: suspend () -> T): Result<T> =
  try {
    Result.success(read())
  } catch (e: Exception) {
    if (e is CancellationException) currentCoroutineContext().ensureActive()
    Result.failure(e)
  }
