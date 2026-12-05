package casa.nerds.lookout.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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
)

/**
 * One list of a cluster, read once for every screen that shows it. It is read again every
 * [poll] ms while a screen collects [state], and not at all while none does; a screen that opens
 * on a value younger than [poll] shows it without a read. While no screen collects it, it runs
 * no coroutine: it is its last value and nothing else.
 */
class Resource<T>(
  private val scope: CoroutineScope,
  private val queue: FetchQueue,
  private val poll: Long = POLL,
  private val clock: () -> Long = System::currentTimeMillis,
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
            _state.value = Loaded(value, clock())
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
            while (true) {
              if (clock() - triedAt >= poll) refresh(Priority.VISIBLE).await()
              delay((poll - (clock() - triedAt)).coerceAtLeast(MIN_GAP))
            }
          }
      }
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
    private const val MIN_GAP = 1_000L
  }
}
