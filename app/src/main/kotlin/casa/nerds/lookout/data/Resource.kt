package casa.nerds.lookout.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The last value read, when it was read, and how the latest read went. */
data class Loaded<T>(
  val value: T? = null,
  /** Wall clock of the last successful read; 0 before the first. */
  val fetchedAt: Long = 0,
  /** Why the latest read failed; [value] stays the last good one. */
  val error: String? = null,
  val refreshing: Boolean = false,
  /** [value] is kept current by a stream: it changes when the cluster does, without a poll. */
  val live: Boolean = false,
)

/**
 * One list of a cluster, read once for every screen that shows it. It is read again every
 * [poll] ms while a screen collects [state], and not at all while none does; a screen that opens
 * on a value younger than [poll] shows it without a read. While no screen collects it, it runs
 * no coroutine: it is its last value and nothing else.
 *
 * With [live], a stream of whole values (a watch, already folded and batched), the stream is
 * collected while a screen collects [state] and the polling waits. When the stream fails or
 * ends, the polling takes over, and the stream is tried again every [LIVE_RETRY] ms unless
 * [retryLive] says the failure will not go away (a server without the call).
 */
class Resource<T>(
  private val scope: CoroutineScope,
  private val queue: FetchQueue,
  private val poll: Long = POLL,
  private val clock: () -> Long = System::currentTimeMillis,
  private val live: Flow<T>? = null,
  private val retryLive: (Exception) -> Boolean = { true },
  private val fetch: suspend () -> T,
) {
  private val _state = MutableStateFlow(Loaded<T>())
  val state: StateFlow<Loaded<T>> = Watched()

  private var watchers = 0
  private var polling: Job? = null

  /** When the last screen stopped collecting [state], or when this was made; null while one collects. */
  @Volatile
  var idleSince: Long? = clock()
    private set

  private var inFlight: Deferred<Unit>? = null
  private var ticket: FetchQueue.Ticket? = null

  @Volatile private var triedAt = 0L

  @Volatile private var streaming = false

  /**
   * Reads again unless a read is already on its way, in which case that one is raised to
   * [priority]. The result completes once [state] holds the outcome.
   */
  fun refresh(priority: Priority): Deferred<Unit> =
    synchronized(this) {
      inFlight?.takeIf { it.isActive }?.let {
        ticket?.promote(priority)
        return it
      }
      val t = queue.ticket(priority)
      ticket = t
      _state.update { it.copy(refreshing = true) }
      scope
        .async {
          try {
            triedAt = clock()
            val value = queue.run(t) { fetch() }
            _state.value = Loaded(value, clock(), live = streaming)
          } catch (e: Exception) {
            // A timeout or a cancelled call inside the read is a failed read; only the read itself being cancelled ends it.
            if (e is CancellationException && !isActive) {
              _state.update { it.copy(refreshing = false) }
              throw e
            }
            _state.update { it.copy(error = e.message ?: e::class.simpleName, refreshing = false) }
          }
        }
        .also { inFlight = it }
    }

  /** [_state], counting who collects it: the first collector starts the polling, the last one to leave stops it. */
  @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
  private inner class Watched : StateFlow<Loaded<T>> by _state {
    override suspend fun collect(collector: FlowCollector<Loaded<T>>): Nothing {
      enter()
      try {
        _state.collect(collector)
      } finally {
        leave()
      }
    }
  }

  private fun enter() =
    synchronized(this) {
      idleSince = null
      if (watchers++ == 0) {
        polling =
          scope.launch {
            var stream = live
            while (true) {
              if (stream != null && !follow(stream)) stream = null
              val retryAt = clock() + LIVE_RETRY
              while (stream == null || clock() < retryAt) {
                if (clock() - triedAt >= poll) refresh(Priority.VISIBLE).await()
                delay((poll - (clock() - triedAt)).coerceAtLeast(MIN_GAP))
              }
            }
          }
      }
    }

  /** Collects [stream] into [_state] until it fails or ends. Whether it is worth trying again. */
  private suspend fun follow(stream: Flow<T>): Boolean =
    try {
      stream.collect { value ->
        streaming = true
        _state.value = Loaded(value, clock(), live = true)
      }
      true
    } catch (e: Exception) {
      // As in a read: a timeout inside the stream is a failed stream, a cancelled collector ends it.
      if (e is CancellationException && !currentCoroutineContext().isActive) throw e
      retryLive(e)
    } finally {
      streaming = false
      _state.update { it.copy(live = false) }
    }

  private fun leave() =
    synchronized(this) {
      if (--watchers == 0) {
        polling?.cancel()
        polling = null
        idleSince = clock()
      }
    }

  companion object {
    const val POLL = 30_000L

    /** How long the polling stands in for a stream that failed before the stream is tried again. */
    const val LIVE_RETRY = 60_000L
    private const val MIN_GAP = 1_000L
  }
}
