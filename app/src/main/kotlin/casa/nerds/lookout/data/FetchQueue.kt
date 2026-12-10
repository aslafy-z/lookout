package casa.nerds.lookout.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

/** Who waits for a read: a person who pulled, a screen on show, or nobody in particular. */
enum class Priority {
  USER,
  VISIBLE,
  BACKGROUND,
}

/**
 * The turns of the list calls of every cluster: each cluster has a [FetchQueue] of its own, so an
 * API server that holds its calls without an answer holds its own cluster's turns only.
 */
class FetchQueues(private val slots: Int = 3) {
  private val queues = ConcurrentHashMap<String, FetchQueue>()

  /** The queue of the cluster [key]: the same one for every read of it. */
  fun of(key: String): FetchQueue = queues.computeIfAbsent(key) { FetchQueue(slots) }

  /** Drops the queue of the cluster [key], once its reads are closed. */
  fun forget(key: String) {
    queues.remove(key)
  }
}

/**
 * Lets at most [slots] list calls of one cluster run at once, so a slow link is not split
 * between a dozen reads. Waiting calls start by priority, then in arrival order; a waiting call
 * can be promoted when a person asks for what it reads.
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
