package casa.nerds.lookout.data

import java.util.concurrent.ConcurrentHashMap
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

  /** When each thing [find] did not find made the value be read again. */
  private val missed = ConcurrentHashMap<String, Long>()

  suspend fun get(): T = within(keptFor)

  /**
   * What [look] finds in the value. Where it finds nothing and the value is older than
   * [MISSED_AFTER], the value is read again and looked in once more: [name] may have come since.
   * One still missing asks for no other such read for [MISSED_AGAIN].
   */
  suspend fun <R : Any> find(name: String, look: (T) -> R?): R? {
    look(get())?.let { return it }
    val now = clock()
    if (now - resource.last.value.fetchedAt < MISSED_AFTER || missed[name]?.let { now - it < MISSED_AGAIN } == true) return null
    missed[name] = now
    return look(within(MISSED_AFTER))
  }

  private suspend fun within(age: Long): T = fresh(age) ?: reading.withLock { fresh(age) ?: again() }

  private fun fresh(age: Long): T? = resource.last.value.let { last -> last.value?.takeIf { clock() - last.fetchedAt < age || clock() < retryAt } }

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
    const val MISSED_AFTER = 60_000L
    const val MISSED_AGAIN = 10 * 60_000L
  }
}
