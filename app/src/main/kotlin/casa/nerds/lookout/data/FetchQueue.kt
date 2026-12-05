package casa.nerds.lookout.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/** Who waits for a read: a person who pulled, a screen on show, or nobody in particular. */
enum class Priority {
  USER,
  VISIBLE,
  BACKGROUND,
}

/**
 * Lets at most [slots] list calls run at once, so a slow link is not split between a dozen
 * reads. Waiting calls start by priority, then in arrival order; a waiting call can be promoted
 * when a person asks for what it reads.
 */
class FetchQueue(private val slots: Int = 3) {
  private val lock = Any()
  private var running = 0
  private var arrivals = 0L
  private val waiting = mutableListOf<Ticket>()

  inner class Ticket internal constructor(priority: Priority, internal val seq: Long) {
    @Volatile
    var priority: Priority = priority
      private set

    internal val go = CompletableDeferred<Unit>()

    fun promote(to: Priority) = synchronized(lock) { if (to < priority) priority = to }
  }

  fun ticket(priority: Priority): Ticket = synchronized(lock) { Ticket(priority, arrivals++) }

  suspend fun <T> run(ticket: Ticket, block: suspend () -> T): T {
    synchronized(lock) {
      if (running < slots) {
        running++
        ticket.go.complete(Unit)
      } else {
        waiting += ticket
      }
    }
    try {
      ticket.go.await()
    } catch (e: CancellationException) {
      // Granted a slot just as it was cancelled: hand the slot on.
      synchronized(lock) { if (!waiting.remove(ticket)) release() }
      throw e
    }
    try {
      return block()
    } finally {
      synchronized(lock) { release() }
    }
  }

  /** Called with [lock] held. */
  private fun release() {
    val next = waiting.minWithOrNull(compareBy<Ticket> { it.priority }.thenBy { it.seq })
    if (next == null) {
      running--
    } else {
      waiting.remove(next)
      next.go.complete(Unit)
    }
  }
}
