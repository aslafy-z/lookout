package casa.nerds.lookout.data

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
 * between a dozen reads. Waiting calls start by priority, then in the order their tickets were
 * taken; a waiting call can be promoted when a person asks for what it reads.
 */
class FetchQueue(private val slots: Int = 3) {
  private val lock = Any()
  private var running = 0
  private var arrivals = 0L
  private val waiting = mutableListOf<Ticket>()

  /** A place in the line, then a turn once [go] is told, until it is given up. */
  inner class Ticket internal constructor(priority: Priority, internal val seq: Long) {
    @Volatile
    var priority: Priority = priority
      private set

    internal val go = CompletableDeferred<Unit>()

    /** Under the lock: whether its place, or its turn, was given up. */
    internal var left = false

    fun promote(to: Priority) = synchronized(lock) { if (to < priority) priority = to }
  }

  /**
   * A place in the line from now on, or a turn while one is free: of several reads asked for one
   * after the other, the first asked starts first, whichever of their coroutines runs first.
   * [run] gives it up; a read that may never run does by [leave].
   */
  fun ticket(priority: Priority): Ticket =
    synchronized(lock) {
      Ticket(priority, arrivals++).also {
        if (running < slots) {
          running++
          it.go.complete(Unit)
        } else {
          waiting += it
        }
      }
    }

  suspend fun <T> run(ticket: Ticket, block: suspend () -> T): T =
    try {
      ticket.go.await()
      block()
    } finally {
      leave(ticket)
    }

  /** Gives up the place of [ticket], or its turn, which goes to the next in line; nothing once it was given up. */
  fun leave(ticket: Ticket) {
    val next =
      synchronized(lock) {
        if (ticket.left) null
        else {
          ticket.left = true
          if (waiting.remove(ticket)) null else next()
        }
      }
    // Out of the lock: a read that waits on the main thread may go on in this very call.
    next?.go?.complete(Unit)
  }

  /** The ticket a turn given up goes to, still to be told; null when none waits. Called with [lock] held. */
  private fun next(): Ticket? {
    val next = waiting.minWithOrNull(compareBy<Ticket> { it.priority }.thenBy { it.seq })
    if (next == null) running-- else waiting.remove(next)
    return next
  }
}
