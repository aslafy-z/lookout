package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.WatchEvent
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.Kept
import casa.nerds.lookout.text.Words
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/** What is known of a cluster's events. */
data class EventsFeedState(
  /** Null until any event is known, from memory, disk or the API server. */
  val events: List<KubeEvent>? = null,
  /** The watch is running: [events] are current. */
  val connected: Boolean = false,
  /** Why the watch stopped, put in its kind. */
  val problem: ReadFailure? = null,
  /** [events] come from an earlier list and may miss what happened since. */
  val stale: Boolean = false,
  /** When the stale events were read (epoch milliseconds). */
  val asOf: Long? = null,
  /** Since when [events] are not followed because of [problem]: when the watch stopped, or the list was read (epoch milliseconds). */
  val since: Long? = null,
  /** The last refresh that finished, with a list or a failure; see [EventsFeed.refresh]. */
  val generation: Int = 0,
  /** Watch events the app could not read and passed over, since the process started. */
  val skipped: Int = 0,
) {
  /** Whether a list told something: it answered (the watch runs, or what it read is kept from before) or failed. */
  val answered: Boolean
    get() = connected || asOf != null || problem != null

  /** Whether [events] are of an earlier time and the cluster is still to answer at [now], as [Loaded.behind] has it for a read. */
  fun behind(now: Long): Boolean = events != null && !connected && problem == null && asOf?.let { now - it > Resource.BEHIND } == true
}

/**
 * The events of one cluster for every screen that shows them: those kept on disk at once, then a
 * list, then a watch that runs while a screen collects [state]. Credentials that may not read
 * the events of the whole cluster get one list and one watch per namespace they may read, and those
 * that may list and not watch get a list every [relist]. Watch events are batched, so a busy cluster
 * does not redraw screens on every one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EventsFeed(
  scope: CoroutineScope,
  private val queue: FetchQueue,
  private val clusterKey: String,
  private val snapshots: Kept<EventsSnapshot>,
  private val retries: () -> StreamRetry = { StreamRetry() },
  private val relist: Long = Resource.POLL,
  private val client: suspend () -> KubeClient,
) : Awaited {
  private val diagnosis = scope.coroutineContext[ReadDiagnosis]

  // Kept across restarts of the watch, so a screen opened again shows them at once.
  private val events = LinkedHashMap<String, KubeEvent>()
  private var listedAt: Long? = null

  /** Since when the events are not followed, kept across restarts of the watch (a Retry, a screen opened again). */
  private var lostAt: Long? = null
  private var skipped = 0
  private val restarts = MutableStateFlow(0)

  @Volatile private var nextPriority = Priority.VISIBLE

  /** Set by [clear]; the next follow starts from nothing instead of what it kept. */
  @Volatile private var cleared = false

  /** Forgets the events kept in memory; the feed lists again when a screen follows it. */
  fun clear() {
    cleared = true
    synchronized(restarts) { restarts.value = restarts.value + 1 }
  }

  private val shared =
    restarts
      .flatMapLatest { generation -> follow(generation) }
      // One thread for the map and its writers, off the main thread.
      .flowOn(Dispatchers.Default.limitedParallelism(1))
      // Once nobody follows, the last state goes: the next one starts from the events kept, or from nothing after a clear.
      .shareIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER, replayExpirationMillis = 0), replay = 1)

  /** The events as they are known, counted among the reads of the page that collects them. */
  val state: Flow<EventsFeedState> = shared.onPage(this)

  private val _waiting = MutableStateFlow<Wait?>(null)

  /** [Wait.PERSON] while a list a person asked for is on its way. */
  override val waiting: StateFlow<Wait?> = _waiting.asStateFlow()

  /** The lists a person asked for that are on their way. */
  private var asked = 0

  /** Lists again ahead of background reads, and returns once that list answered or failed. */
  suspend fun refresh(priority: Priority = Priority.USER) {
    val person = priority == Priority.USER
    if (person) synchronized(restarts) { _waiting.value = Wait.PERSON.also { asked++ } }
    try {
      nextPriority = priority
      val target = synchronized(restarts) { (restarts.value + 1).also { restarts.value = it } }
      shared.first { it.generation >= target }
    } finally {
      if (person) synchronized(restarts) { if (--asked == 0) _waiting.value = null }
    }
  }

  private fun follow(generation: Int) = channelFlow {
    if (cleared) {
      cleared = false
      events.clear()
      listedAt = null
      lostAt = null
      skipped = 0
    }
    if (events.isEmpty()) {
      snapshots.read(clusterKey)?.let { saved ->
        saved.events.forEach { events[it.metadata.uid] = it }
        listedAt = saved.savedAt
      }
    }
    var current = EventsFeedState(events.values.toList().takeIf { events.isNotEmpty() }, stale = true, asOf = listedAt, generation = generation - 1, skipped = skipped)
    send(current)

    var saving: Job? = null
    var batching: Job? = null
    fun publish(done: Boolean = false) {
      lostAt = null
      current = current.copy(events = events.values.toList(), connected = true, problem = null, since = null, stale = false, asOf = null, generation = if (done) generation else current.generation, skipped = skipped)
      trySend(current)
      // One write per SAVE_DELAY, of what is known by then: a busy cluster publishes without a pause to wait for.
      if (saving?.isActive != true) {
        saving =
          launch {
            delay(SAVE_DELAY)
            snapshots.keep(clusterKey, EventsSnapshot(newest(events.values), listedAt ?: System.currentTimeMillis()))
          }
      }
    }

    // The resource version each list was read at, by its namespace (null for the whole cluster); null when a list is due.
    var versions: MutableMap<String?, String?>? = null
    val retry = retries()
    // Counts the tries: a watch that answered just before it failed says nothing of the next one.
    var attempt = 0
    while (true) {
      try {
        val listing = versions == null
        val known =
          versions
            ?: run {
              val kube = client()
              val lists = queue.run(queue.ticket(nextPriority)) { kube.access.perScope(Listed.EVENTS) { kube.listEvents(it) } }
              nextPriority = Priority.VISIBLE
              events.clear()
              lists.values.forEach { list -> list.items.forEach { events[it.metadata.uid] = it } }
              listedAt = System.currentTimeMillis()
              lists.mapValuesTo(mutableMapOf()) { it.value.metadata.resourceVersion }.also { versions = it }
            }
        // Current as of the list just made; without one, only once every watch is open again.
        if (listing) publish(done = true)
        val kube = client()
        val toOpen = AtomicInteger(known.size)
        val mine = ++attempt
        val answered = {
          if (toOpen.decrementAndGet() == 0) {
            launch {
              if (mine != attempt) return@launch
              retry.opened()
              if (!current.connected) publish(done = true)
            }
          }
          Unit
        }
        // A watch the server closed ends them all, so every one starts again from where it was.
        known.map { (namespace, version) -> kube.watchEvents(version, namespace, answered).map { namespace to it }.onCompletion { e -> if (e == null) throw WatchClosed() } }.merge().collect { (namespace, event) ->
          when (event) {
            is WatchEvent.Added -> events[event.obj.metadata.uid] = event.obj
            is WatchEvent.Modified -> events[event.obj.metadata.uid] = event.obj
            is WatchEvent.Deleted -> events.remove(event.obj.metadata.uid)
            is WatchEvent.Bookmark -> Unit
            is WatchEvent.Skipped -> skipped++
            is WatchEvent.Error -> throw KubeApiException(event.code, Words.say(event.message))
          }
          known[namespace] =
            when (event) {
              is WatchEvent.Added -> event.obj.metadata.resourceVersion
              is WatchEvent.Modified -> event.obj.metadata.resourceVersion
              is WatchEvent.Deleted -> event.obj.metadata.resourceVersion
              is WatchEvent.Bookmark -> event.resourceVersion
              is WatchEvent.Skipped -> event.resourceVersion
              is WatchEvent.Error -> null
            } ?: known[namespace]
          if (batching?.isActive != true) batching = launch { delay(BATCH) ; publish() }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: WatchClosed) {
        // What the watch said before it ended is still to be shown: the batch goes on.
        attempt++
        retry.again(failed = false)
      } catch (e: Exception) {
        attempt++
        if (e is KubeApiException && e.code == 403 && versions != null) {
          // The list was given and the watch is refused: what was listed stands until the next list.
          versions = null
          delay(if (events.size > SNAPSHOT_EVENTS) relist * BUSY else relist)
          continue
        }
        batching?.cancel()
        if (e is KubeApiException && e.code == 410) versions = null
        current =
          current.copy(
            events = events.values.toList().takeIf { events.isNotEmpty() },
            connected = false,
            problem = diagnosis?.of(e) ?: ReadFailure.of(e),
            since = lostSince(lostAt, current.connected, listedAt, System.currentTimeMillis()).also { lostAt = it },
            stale = versions == null,
            asOf = listedAt,
            generation = generation,
            skipped = skipped,
          )
        send(current)
        retry.again(failed = true)
      }
    }
  }

  /** A watch ended as the API server ends them, without a failure. */
  private class WatchClosed : Exception()

  companion object {
    private const val STOP_AFTER = 5_000L

    private const val SAVE_DELAY = 5_000L
    private const val BATCH = 300L

    /** How many times more seldom a cluster of many events is listed again. */
    private const val BUSY = 4

    /** How many events the snapshot keeps: enough for a cold start, which a list answer replaces soon after. */
    const val SNAPSHOT_EVENTS = 1_000

    /**
     * The newest [SNAPSHOT_EVENTS] of [events] by when they last happened. A busy cluster holds
     * thousands, and every write encodes and encrypts all it is given.
     */
    fun newest(events: Collection<KubeEvent>): List<KubeEvent> =
      if (events.size <= SNAPSHOT_EVENTS) events.toList() else events.sortedByDescending { it.lastSeen ?: java.time.Instant.MIN }.take(SNAPSHOT_EVENTS)
  }
}

/**
 * Since when events stop being followed, after a failure: the time it was first lost ([lost]),
 * kept through the tries that follow; else now if the watch was [connected] until now; else
 * the time of the last list.
 */
internal fun lostSince(lost: Long?, connected: Boolean, listedAt: Long?, now: Long): Long? = lost ?: if (connected) now else listedAt
