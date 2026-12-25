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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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

  /** Every read held whose last read failed on the way is read again: now where a screen shows it, else by the next one that does; no page waits for it. */
  fun retryFailed() = retry { it.passes }

  /** Every read held that failed for its credentials, or on the way to the server, is read again the same way: they were just replaced. */
  fun retryRefused() = retry { it.connection || it == FailureKind.FORBIDDEN }

  private fun retry(which: (FailureKind) -> Boolean) = synchronized(resources) { resources.toList() }.filter { r -> r.last.value.error?.kind?.let(which) == true }.forEach { it.stale(Priority.VISIBLE) }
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
  /** [value] is what an earlier read held ([Resource.hold]), shown until a read of this one answers: on disk since a cold start, say. */
  val held: Boolean = false,
)

/** Where a read keeps its last value across a restart of the app: a cold start opens on it ([Resource.hold]). */
interface Saved<T> {
  /** The value last written, dated by its read; null when none was. */
  suspend fun read(): Loaded<T>?

  /** Which keeping the next write belongs to, taken when its read ends: a write of a keeping forgotten since is dropped. */
  fun epoch(): Int = 0

  suspend fun write(value: T, readAt: Long, epoch: Int)
}

/** Whether the read answered since [since], and has not failed after that: the value a failed read keeps is no answer. */
fun Loaded<*>.answeredSince(since: Long): Boolean = value != null && error == null && fetchedAt >= since

/** Whether nothing was ever read because the credentials may not read it ([FailureKind.FORBIDDEN]). */
val Loaded<*>.refused: Boolean
  get() = value == null && error?.kind == FailureKind.FORBIDDEN

/**
 * Whether the value is of an earlier time and its read is still to answer at [now]: held from an
 * earlier run, or read more than [window] ms ago. A read that failed has answered: the failure is told.
 */
fun Loaded<*>.behind(now: Long, window: Long): Boolean = error == null && !live && (held || now - fetchedAt > window)

/** Whether the latest read failed and no read of this run answered: nothing, or only what an earlier one held ([Loaded.held]). */
val Loaded<*>.unread: Boolean
  get() = (value == null || held) && error != null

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
 *
 * [waiting] says why a page would wait for the read on its way ([Wait]): one a person asked for
 * ([Priority.USER]), one that follows a change ([stale] or [expect] with [Wait.WRITE]), or a poll
 * that replaces a value older than [poll]. A first read, a routine poll and a read after a failed
 * one are none of these: the page shows its spinner or its failure.
 */
class Resource<T>(
  private val scope: CoroutineScope,
  private val queue: FetchQueue,
  poll: Long = POLL,
  private val clock: () -> Long = System::currentTimeMillis,
  private val live: Flow<T>? = null,
  private val retryLive: (Exception) -> Boolean = { true },
  /** Where the last value is kept across a restart of the app, read before the first poll and written at most every [SAVE_EVERY] ms. */
  private val saved: Saved<T>? = null,
  /** The poll as of each use, for a read whose poll changes while it lives; [poll] by default. */
  private val pollOf: () -> Long = { poll },
  /** Whether it asks every machine of the cluster: a pull of a page that shows it leaves it to its poll. */
  private val everyMachine: Boolean = false,
  private val fetch: suspend () -> T,
) : Awaited {
  private val _state = MutableStateFlow(Loaded<T>())
  val state: StateFlow<Loaded<T>> = Watched()

  /** [state] without keeping the read polled: how the last read went, for a page that asks for none. */
  val last: StateFlow<Loaded<T>> = _state

  /**
   * Whether what a page keeps of this read waits for it to answer ([Loaded.behind]): nothing was
   * read in this run, or not for [BEHIND] ms and a poll. Told without keeping the read polled.
   */
  val behind: Flow<Boolean> = _state.map { it.behind(clock(), maxOf(pollOf(), BEHIND) + OVERDUE_SLACK) }.distinctUntilChanged()

  private var watchers = 0
  private var polling: Job? = null

  /** When the last screen stopped collecting [state], or when this was made; null while one collects. */
  @Volatile
  var idleSince: Long? = clock()
    private set

  private var inFlight: Deferred<Unit>? = null
  private var ticket: FetchQueue.Ticket? = null

  @Volatile private var triedAt = 0L

  /** Whether [saved] was read, and when and what it was last written; [generation] moves on [clear], so a write on its way is dropped. */
  @Volatile private var savedRead = false
  @Volatile private var savedAt = 0L
  @Volatile private var savedValue: T? = null
  @Volatile private var generation = 0

  @Volatile private var streaming = false

  /** When a stream last told the value, while it ran: a quiet stream keeps it current. */
  @Volatile private var liveAt = 0L

  private val _waiting = MutableStateFlow<Wait?>(null)
  override val waiting: StateFlow<Wait?> = _waiting.asStateFlow()

  /** Why a page waits for the read on its way, and which read that is (each new one counts up). */
  private var readWait: Wait? = null
  private var reads = 0

  /** A wait for a read that starts at [pendingAt] or later: a change sent before the read that shows it. */
  private var pending: Wait? = null
  private var pendingAt = 0L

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
        generation++
        savedAt = 0L
        savedValue = null
        readWait = null
        pending = null
        publishWait()
        watchers > 0
      }
    if (read) refresh(Priority.USER)
  }

  /**
   * The cluster changed under this read: its value stays shown, and it is read again now at
   * [priority] while a screen collects [state], else by the next screen that does. A read
   * already on its way may have left before the change: it is read once more after that one.
   * With [why], a page waits for a read that starts from now on ([expect]).
   */
  fun stale(priority: Priority = Priority.VISIBLE, why: Wait? = null) {
    val (shown, behind) =
      synchronized(this) {
        triedAt = 0L
        if (why != null) expectLocked(why)
        (watchers > 0) to (inFlight?.isActive == true)
      }
    if (!shown) return
    val read = refresh(priority)
    if (behind) scope.launch {
      read.join()
      refresh(priority)
    }
  }

  /**
   * A page waits for [why] until a read that starts from now on has answered or failed: the
   * moment between a change and the read [stale] makes of it a moment later.
   */
  fun expect(why: Wait) = synchronized(this) { expectLocked(why) }

  private fun expectLocked(why: Wait) {
    pending = stronger(pending, why)
    pendingAt = clock()
    publishWait()
  }

  private fun publishWait() {
    _waiting.value = stronger(readWait, pending)
  }

  /** [Wait.OVERDUE] when the value shown at [now] is older than the poll, and was read without a failure since. */
  private fun overdue(now: Long): Wait? {
    val last = _state.value
    val current = maxOf(last.fetchedAt, liveAt)
    return Wait.OVERDUE.takeIf { last.value != null && last.error == null && current > 0 && now - current >= pollOf() + OVERDUE_SLACK }
  }

  /** The read [read], started at [startedAt], is over; [told] when it answered or failed rather than being cancelled. */
  private fun settled(read: Int, startedAt: Long, told: Boolean) =
    synchronized(this) {
      if (read == reads) readWait = null
      if (told && pending != null && startedAt >= pendingAt) pending = null
      publishWait()
    }

  /**
   * What is read every [ClusterData.CATALOG_POLL] or less often (the kinds served, a schema, a
   * window of the past) and what asks [everyMachine] are left as they are, unless the last read failed.
   */
  override fun pulled() {
    if ((pollOf() < ClusterData.CATALOG_POLL && !everyMachine) || _state.value.error != null) refresh(Priority.USER)
  }

  /** Whether a screen collects [state] now. */
  val shown: Boolean
    get() = idleSince == null

  /**
   * Reads again unless a read is already on its way, in which case that one is raised to
   * [priority]. The result completes once [state] holds the outcome. [why] says why a page waits
   * for it; [Priority.USER] alone says a person asked.
   */
  fun refresh(priority: Priority, why: Wait? = null): Deferred<Unit> =
    synchronized(this) {
      val asked = why ?: Wait.PERSON.takeIf { priority == Priority.USER }
      inFlight?.takeIf { it.isActive }?.let {
        ticket?.promote(priority)
        readWait = stronger(readWait, asked)
        publishWait()
        return it
      }
      val t = queue.ticket(priority)
      ticket = t
      val startedAt = clock()
      val read = ++reads
      readWait = stronger(asked, overdue(startedAt))
      publishWait()
      val gen = generation
      _state.update { it.copy(refreshing = true) }
      scope
        .async {
          var told = false
          try {
            triedAt = clock()
            val value = queue.run(t) { fetch() }
            val at = clock()
            unlessCleared(gen) {
              // What the stream told since the read left is newer than what the read found.
              val streamed = _state.value.takeIf { streaming && it.live && it.fetchedAt > startedAt }
              _state.value = streamed?.copy(error = null, refreshing = false) ?: Loaded(value, at, live = streaming)
              if (streamed == null) keep(value, at)
              told = true
            }
          } catch (e: Exception) {
            // A timeout or a cancelled call inside the read is a failed read; only the read itself being cancelled ends it.
            if (e is CancellationException && !isActive) {
              unlessCleared(gen) { _state.update { it.copy(refreshing = false) } }
              throw e
            }
            val failure = scope.coroutineContext[ReadDiagnosis]?.of(e) ?: ReadFailure.of(e)
            unlessCleared(gen) {
              _state.update { it.copy(error = failure, refreshing = false) }
              told = true
            }
          } finally {
            settled(read, startedAt, told)
          }
        }
        .also {
          inFlight = it
          // The scope may be cancelled before the read has run at all.
          it.invokeOnCompletion { queue.leave(t) }
        }
    }

  /** Does [set] for a read that left at [gen], unless a [clear] came since: what it found is of what was forgotten (another identity, say). */
  private inline fun unlessCleared(gen: Int, set: () -> Unit) = synchronized(this) { if (gen == generation) set() }

  /**
   * A person chose to see this read (a chart's window, say): it is read now at [Priority.USER],
   * and the page waits for it, unless its value is younger than the poll and read without a
   * failure. A read already on its way is raised to that priority and waited for.
   */
  fun ask() {
    val last = _state.value
    if (last.value != null && last.error == null && clock() - maxOf(last.fetchedAt, liveAt) < pollOf()) return
    refresh(Priority.USER)
  }

  /**
   * Shows [value], a first answer of the read on its way, before that read ends: a read with a
   * fast part and a slow one shows the fast one at once, and its result replaces it.
   */
  fun early(value: T) = _state.update { it.copy(value = value, fetchedAt = clock(), error = null, held = false) }

  /**
   * Opens on [last], what an earlier read of the same thing gave, dated by when it was read: a
   * page opened again shows it while it reads, and keeps it when that read fails. Nothing
   * changes once a value is here.
   */
  fun hold(last: Loaded<T>) = _state.update { if (it.value == null && last.value != null) it.copy(value = last.value, fetchedAt = last.fetchedAt, held = true) else it }

  /**
   * Writes [value], read at [at], to [saved] unless it was written less than [SAVE_EVERY] ms ago,
   * or less than [SAVE_SAME_EVERY] ms ago when it has not changed. A write whose read a [clear]
   * came after is dropped.
   */
  private fun keep(value: T, at: Long) {
    val to = saved ?: return
    if (savedAt != 0L && (at - savedAt < SAVE_EVERY || (value == savedValue && at - savedAt < SAVE_SAME_EVERY))) return
    savedAt = at
    savedValue = value
    val gen = generation
    val epoch = to.epoch()
    scope.launch { if (gen == generation) to.write(value, at, epoch) }
  }

  /**
   * The value for a page that reads it once and does not keep it polled: the last one while it
   * is younger than the poll, else read again first at [priority]. A failed read gives the last
   * value, null when there was none. Called outside a turn of the queue: the read takes its own.
   */
  suspend fun current(priority: Priority = Priority.USER): T? {
    val last = _state.value
    if (last.value != null && clock() - last.fetchedAt < pollOf()) return last.value
    refresh(priority).await()
    return _state.value.value
  }

  /** [_state], counting who collects it: the first collector starts the polling, the last one to leave stops it. */
  @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
  private inner class Watched : StateFlow<Loaded<T>> by _state {
    override suspend fun collect(collector: FlowCollector<Loaded<T>>): Nothing {
      // The page that collects it, if any, counts it among its reads (PageReads).
      val page = currentCoroutineContext()[PageReads]
      page?.add(this@Resource)
      enter()
      try {
        _state.collect(collector)
      } finally {
        leave()
        page?.remove(this@Resource)
      }
    }
  }

  private fun enter() =
    synchronized(this) {
      idleSince = null
      if (watchers++ == 0) {
        polling =
          scope.launch {
            // A cold start opens on what was kept on disk while the first read goes out.
            if (saved != null && !savedRead) {
              savedRead = true
              saved.read()?.let(::hold)
            }
            var stream = live
            while (true) {
              if (stream != null && !follow(stream)) stream = null
              val retryAt = clock() + LIVE_RETRY
              while (stream == null || clock() < retryAt) {
                if (dueIn() <= 0) refresh(Priority.VISIBLE).await()
                // Never one long wait: a read made meanwhile (a pull) that the way failed is due again sooner.
                delay(dueIn().coerceIn(MIN_GAP, POLL))
              }
            }
          }
      }
    }

  /**
   * How long until the next poll is due. A read the way or the server failed ([FailureKind.passes])
   * is tried again within [POLL] whatever its own poll, so a page reads again soon after the
   * network comes back, as its notice says.
   */
  private fun dueIn(): Long {
    val poll = pollOf()
    val every = if (_state.value.error?.kind?.passes == true) minOf(poll, POLL) else poll
    return every - (clock() - triedAt)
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
      val ran = streaming
      if (ran) liveAt = clock()
      // The poll that takes over reads at once: a failure from before the stream ended is not what the page has now.
      if (ran) triedAt = 0L
      streaming = false
      // A stream that ran kept the value current until it ended: that is when it was last read.
      _state.update { it.copy(live = false, fetchedAt = if (ran) maxOf(it.fetchedAt, liveAt) else it.fetchedAt) }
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

    /** How much older than its poll a value is before a page shows that it is being read again. */
    const val OVERDUE_SLACK = 5_000L

    /** The least age at which a value kept from before is shown as being checked. */
    const val BEHIND = 2 * 60_000L

    /** How often a read writes its value to where it is kept ([Saved]): what a cold start shows is at most this much older than the last read. */
    const val SAVE_EVERY = 2 * 60_000L

    /** How often a value that has not changed is written again, so what a cold start shows is dated near its last read. */
    const val SAVE_SAME_EVERY = 10 * 60_000L
  }
}
