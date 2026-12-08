package casa.nerds.lookout.data

import java.util.Collections
import java.util.WeakHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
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

/**
 * The reads made in a scope, held weakly: a scope that carries one (a cluster's) can have all of
 * its reads forget their values, without keeping alive the reads nobody holds any more.
 */
class ResourceRegistry : AbstractCoroutineContextElement(ResourceRegistry) {
  companion object Key : CoroutineContext.Key<ResourceRegistry>

  private val resources = Collections.newSetFromMap(WeakHashMap<Resource<*>, Boolean>())

  fun add(resource: Resource<*>) = synchronized(resources) { resources += resource }

  /** Every read still held, each forgetting its value. */
  fun clearAll() = synchronized(resources) { resources.toList() }.forEach { it.clear() }
}

/** The last value read, when it was read, and how the latest read went. */
data class Loaded<T>(
  val value: T? = null,
  /** Wall clock of the last successful read; 0 before the first. */
  val fetchedAt: Long = 0,
  /** Why the latest read failed, put in its kind; [value] stays the last good one. */
  val error: ReadFailure? = null,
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

  /** [state] without keeping the read polled: how the last read went, for a page that asks for none. */
  val last: StateFlow<Loaded<T>> = _state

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

  init {
    scope.coroutineContext[ResourceRegistry]?.add(this)
  }

  /**
   * Forgets the last value and error, as if never read. A screen collecting [state] gets a new
   * read at once; otherwise the next screen to collect it reads it.
   */
  fun clear() {
    val read =
      synchronized(this) {
        inFlight?.cancel()
        inFlight = null
        triedAt = 0L
        _state.value = Loaded()
        watchers > 0
      }
    if (read) refresh(Priority.USER)
  }

  /**
   * The cluster changed under this read: its value stays shown, and it is read again now at
   * [priority] while a screen collects [state], else by the next screen that does.
   */
  fun stale(priority: Priority = Priority.VISIBLE) {
    val shown =
      synchronized(this) {
        triedAt = 0L
        watchers > 0
      }
    if (shown) refresh(priority)
  }

  /** Whether a screen collects [state] now. */
  val shown: Boolean
    get() = idleSince == null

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
            val failure = scope.coroutineContext[ReadDiagnosis]?.of(e) ?: ReadFailure.of(e)
            _state.update { it.copy(error = failure, refreshing = false) }
          }
        }
        .also { inFlight = it }
    }

  /**
   * Shows [value], a first answer of the read on its way, before that read ends: a read with a
   * fast part and a slow one shows the fast one at once, and its result replaces it.
   */
  fun early(value: T) = _state.update { it.copy(value = value, fetchedAt = clock(), error = null) }

  /**
   * The value for a page that reads it once and does not keep it polled: the last one while it
   * is younger than the poll, else read again first at [priority]. A failed read gives the last
   * value, null when there was none. Called outside a turn of the queue: the read takes its own.
   */
  suspend fun current(priority: Priority = Priority.USER): T? {
    val last = _state.value
    if (last.value != null && clock() - last.fetchedAt < poll) return last.value
    refresh(priority).await()
    return _state.value.value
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
