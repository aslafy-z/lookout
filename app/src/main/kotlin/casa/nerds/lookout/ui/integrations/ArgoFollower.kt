package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.data.WorkloadLive
import casa.nerds.lookout.data.followObject
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoFollow
import casa.nerds.lookout.integrations.ArgoOpStage
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.ArgoRefreshState
import casa.nerds.lookout.integrations.ArgoWrites
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.WriteAction
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject

/** An Argo CD app as its watch told it last: its designed Overview and the actions its state allows. */
class ArgoLive(val designed: DesignedObject.Application, val actions: List<WriteAction>)

/**
 * What the page of an Argo CD app follows of it: a refresh asked from the page until Argo CD has
 * done it (and, when it found an app with auto-sync OutOfSync, until the sync that follows
 * starts, for [ArgoProgress.AUTO_SYNC_WAIT] at most), an operation while it is asked or
 * runs, started from the page or by auto-sync, then the app until it says how that left it: until
 * it is compared again ([ArgoProgress.COMPARE_WAIT] at most), and while it is Progressing.
 * While one is in flight and the page collects [live], the app is watched ([watch], from
 * `ClusterData`), and [reread] reads the rest of the page again: `true` when it may wait for the
 * next read due, `false` for a read now. Once nothing is in flight the page is read once more and
 * goes back to its normal poll. Where the cluster does not let the app be watched, the page is
 * read every [gap] ms instead while something is in flight.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArgoFollower(scope: CoroutineScope, private val watch: () -> Flow<WorkloadLive>?, private val reread: suspend (soon: Boolean) -> Unit, private val gap: Long, private val clock: () -> Instant = Instant::now) {

  private val _follow = MutableStateFlow(ArgoFollow())

  /** The refresh asked here and the operation the page saw run. */
  val follow: StateFlow<ArgoFollow> = _follow.asStateFlow()

  private val watching = MutableStateFlow(false)

  /** Whether something of the app is in flight and followed; false once the page is back to its normal poll. */
  val following: StateFlow<Boolean> = watching.asStateFlow()

  /** The app as last read or watched. */
  @Volatile private var latest: ArgoApp? = null

  /** The app as it was when the refresh was asked: until another is read, nothing tells how the refresh goes. */
  @Volatile private var askedOn: ArgoApp? = null

  /** A sync or a rollback was asked from the page, and its operation has not been seen yet. */
  private var syncAsked = false

  /** The start of the operation on the app when a new one was asked: the next start that differs is the new one's. */
  private var before: String? = null

  /** A new operation was asked and has not been seen start yet. */
  private var waiting = false

  /** When the page first saw the refresh asked here done, on the phone's clock: the wait for an auto-sync counts from it. */
  @Volatile private var refreshDone: Instant? = null

  /** When the page first saw the operation it follows succeed, on the phone's clock: the wait for the health it leaves counts from it. */
  @Volatile private var synced: Instant? = null

  /** The app as its watch tells it while something is in flight and the page shows; null otherwise, and the page shows what it read. */
  val live: StateFlow<ArgoLive?> =
    watching
      .flatMapLatest { on -> if (!on) flowOf(null) else followed() }
      .stateIn(scope, SharingStarted.WhileSubscribed(), null)

  private fun followed(): Flow<ArgoLive?> = flow {
    while (true) {
      val source = watch()
      var refused = source == null
      if (source != null) {
        followObject({ source }, ::readLive, { inFlight(it.designed.app) })
          .flowOn(Dispatchers.Default)
          .collect { told ->
            if (told == null) refused = true
            else {
              saw(told.designed.app)
              emit(told)
              reread(true)
            }
          }
      }
      if (refused) {
        while (latest?.let(::inFlight) == true) {
          delay(gap)
          reread(false)
        }
      }
      reread(false)
      if (latest?.let(::inFlight) != true) break
    }
    emit(null)
    watching.value = false
  }

  private fun readLive(obj: JsonObject): ArgoLive? {
    val app = runCatching { KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), obj) }.getOrNull() ?: return null
    val actions = ArgoWrites.actions(obj)
    return ArgoLive(DesignedObject.Application(app, Argo.view(app)), actions)
  }

  private fun inFlight(app: ArgoApp): Boolean {
    val now = clock()
    val ask = _follow.value.refresh
    if (ask != null && app == askedOn) return Duration.between(ask.at, now) < ArgoProgress.REFRESH_WAIT
    if (ask != null && refreshDone == null && ArgoProgress.refresh(app, ask, now) is ArgoRefreshState.Done) refreshDone = now
    if (synced == null && _follow.value.followed?.let { ArgoProgress.succeeded(app, it) } == true) synced = now
    return ArgoProgress.inFlight(app, ask, now, refreshDone, synced)
  }

  /** The page read or watched [app]: notes the operation it runs, and watches it while something is in flight. */
  fun saw(app: ArgoApp) {
    latest = app
    val op = app.status.operationState
    val stage = ArgoProgress.sync(app)?.stage
    if (stage == ArgoOpStage.ASKED && !waiting) {
      waiting = true
      before = op?.startedAt
    }
    val started = op?.startedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    // An operation seen running is followed; so is the first one that starts after one was seen asked, even when it ended between two reads.
    val new = waiting && stage != ArgoOpStage.ASKED && op?.startedAt != before
    if (started != null && (new || stage == ArgoOpStage.RUNNING || stage == ArgoOpStage.TERMINATING) && started != _follow.value.followed) {
      _follow.value = _follow.value.copy(followed = started, askedHere = syncAsked, healthySince = null)
      synced = null
      syncAsked = false
      waiting = false
    }
    _follow.value = ArgoProgress.noted(app, _follow.value, clock())
    if (inFlight(app)) watching.value = true
  }

  /** The app left the cluster: nothing of it is in flight any more, and no read is made for it. */
  fun ended() {
    latest = null
    askedOn = null
    refreshDone = null
    synced = null
    syncAsked = false
    waiting = false
    _follow.value = ArgoFollow()
  }

  /** [action] was sent from the page: whether it is one to follow. */
  fun sent(action: WriteAction): Boolean {
    when (action) {
      is ArgoWrites.Refresh -> refreshAsked(action.hard)
      is ArgoWrites.Sync, is ArgoWrites.Rollback -> syncAsked()
      else -> return false
    }
    return true
  }

  /** A refresh, [hard] or not, was sent from the page: it is followed from the app as last read, and told over an operation that ended before it. */
  fun refreshAsked(hard: Boolean) {
    val app = latest ?: return
    refreshDone = null
    synced = null
    askedOn = app
    _follow.value = ArgoFollow(refresh = ArgoProgress.ask(app, hard, clock()))
    watching.value = true
  }

  /** A sync or a rollback was sent from the page: the operation that starts next is its own. */
  fun syncAsked() {
    syncAsked = true
    waiting = true
    before = latest?.status?.operationState?.startedAt
    watching.value = true
  }
}
