package casa.nerds.lookout.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The value of [resource] for a read that needs it while it holds a turn of the queue, where
 * asking [resource] for a read, which waits for a turn of its own, could wait for ever. A value
 * read less than [keptFor] ms ago serves; an older one, or none, is read again by [read] without
 * a turn, once for all who ask meanwhile, and put in [resource] for the screens. A failure gives
 * the older value and is not tried again for [RETRY]; without one it is thrown.
 */
class SharedRead<T : Any>(private val resource: Resource<T>, private val keptFor: Long, private val clock: () -> Long = System::currentTimeMillis, private val read: suspend () -> T) {
  private val reading = Mutex()
  @Volatile private var retryAt = 0L

  suspend fun get(): T = fresh() ?: reading.withLock { fresh() ?: again() }

  private fun fresh(): T? = resource.last.value.let { last -> last.value?.takeIf { clock() - last.fetchedAt < keptFor || clock() < retryAt } }

  private suspend fun again(): T =
    try {
      read().also(resource::early)
    } catch (e: Exception) {
      if (e is CancellationException && !currentCoroutineContext().isActive) throw e
      val older = resource.last.value.value ?: throw e
      retryAt = clock() + RETRY
      older
    }

  companion object {
    const val RETRY = 30_000L
  }
}
