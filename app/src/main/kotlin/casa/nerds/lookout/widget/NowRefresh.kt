package casa.nerds.lookout.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailedException
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.now.NowRefusals
import casa.nerds.lookout.ui.oidc.needsSignIn
import java.time.Instant
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The background read of the clusters the widgets report on, for them alone: the lists Now
 * reads (nodes, pods as table lines, the few troubled pods whole, Jobs, claims, warning events,
 * and the integrations Now lists items of), each once, with no watch, no log and no metric.
 * Talos, etcd and the volumes the kubelets measure are not asked, as they cost a call per
 * machine, nor the alerting rules: the snapshot keeps what Now last read of them, so the widget
 * counts what Now counts. The admission webhooks are read, and wait out their grace from one
 * read to the next as Now's do; so is each [ClusterWatch].
 */
object NowRefresh {
  /** A cluster whose nodes and pods have not answered by then counts as unreachable; the other lists still on their way are left out. */
  private const val READ_TIMEOUT = 60_000L

  /** Reads every cluster a widget reports on, whose wait after failures is over and that the app has not just read, all at once, drawing the widgets as each read ends. */
  suspend fun run(app: LookoutApplication) {
    app.clusters.awaitLoaded()
    val settings = WidgetSettings(app)
    val statuses = ReadStatuses(app)
    val ids = NowWidgets.ids(app)
    val clusters = RefreshSchedule.clusters(ids.map { settings.clusters(it) }, app.clusters.clusters.value, app.clusters.selected.value)
    val interval = settings.interval.millis.takeIf { it > 0 } ?: RefreshInterval.DEFAULT.millis
    val now = System.currentTimeMillis()
    // A snapshot is opened only for a cluster that failed, which the app may have read since, or when it was just written.
    val savedAt =
      clusters.associate { c ->
        val opened = statuses[c.key]?.trouble != null || RefreshSchedule.recent(app.nowSnapshots.writtenAt(c.key), now, interval)
        c.key to if (opened) app.nowSnapshots.read(c.key)?.savedAt else null
      }
    val standing = clusters.associate { it.key to RefreshSchedule.standing(statuses[it.key], savedAt[it.key]) }
    val due = clusters.filter { !RefreshSchedule.recent(savedAt[it.key], now, interval) && RefreshSchedule.due(standing[it.key], now, interval) }
    if (due.isEmpty()) NowWidgets.draw(app)
    else readEach(due, _reading, { read(app, it) }, { cluster, trouble -> if (app.clusters.clusters.value.any { it.key == cluster.key }) statuses[cluster.key] = RefreshSchedule.after(standing[cluster.key], System.currentTimeMillis(), trouble) }) { NowWidgets.draw(app) }
  }

  private val _reading = MutableStateFlow(emptySet<String>())

  /** The keys of the clusters a run is reading now: the widget says they are being checked. */
  val reading: StateFlow<Set<String>> = _reading.asStateFlow()

  /**
   * Reads [clusters] all at once, each in [reading] until its read ends, then [save]s how it went
   * and [draw]s the widgets: a cluster that does not answer (up to [READ_TIMEOUT]) holds back no
   * other's row. A cluster another run is reading already is left to it: the periodic job and the
   * read after a widget setup may overlap. A run stopped on the way (Android stops the job when
   * the network goes) draws once more, with none of its clusters marked as being read.
   */
  internal suspend fun readEach(
    clusters: List<StoredCluster>,
    reading: MutableStateFlow<Set<String>>,
    read: suspend (StoredCluster) -> FailureKind?,
    save: (StoredCluster, FailureKind?) -> Unit,
    draw: suspend () -> Unit,
  ) {
    val before = reading.getAndUpdate { it + clusters.map(StoredCluster::key) }
    val mine = clusters.filter { it.key !in before }
    // The marks this run still holds: one it gave up may be another run's by now.
    val held = mine.mapTo(ConcurrentHashMap.newKeySet()) { it.key }
    // A drawing that fails leaves the reads to end: the next drawing shows them.
    suspend fun drawn() =
      try {
        draw()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {}
    try {
      try {
        coroutineScope {
          for (cluster in mine) {
            launch {
              save(cluster, read(cluster))
              held -= cluster.key
              reading.update { it - cluster.key }
              drawn()
            }
          }
        }
      } finally {
        // Also the clusters of reads stopped before they started.
        reading.update { it - held }
      }
    } catch (e: CancellationException) {
      withContext(NonCancellable) { drawn() }
      throw e
    }
  }

  /** Reads [cluster] and saves its Now snapshot; what stopped it, or null when it worked. */
  suspend fun read(app: LookoutApplication, cluster: StoredCluster): FailureKind? {
    val session = runCatching { app.oidcSession(cluster) }.getOrNull()
    // A sign-in needs the person: nothing is sent until they sign in, in the app.
    if (session?.status?.value?.needsSignIn() == true) return FailureKind.SIGN_IN
    return try {
      val data = app.data(cluster)
      val epoch = app.nowSnapshots.epoch(cluster.key)
      val previous = app.nowSnapshots.read(cluster.key)
      val reads = reads(data, app.integrations.knownFor(cluster.key))
      // With the epoch, not saved over a forget made meanwhile: the cluster removed, or its cache cleared (another Act as identity).
      val _ = app.nowSnapshots.write(cluster.key, reads.snapshot(previous, Instant.now()), epoch)
      null
    } catch (e: TimeoutCancellationException) {
      FailureKind.NO_ANSWER
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // The kind Now gives the same failure.
      if (session?.status?.value?.needsSignIn() == true) FailureKind.SIGN_IN else app.data(cluster).failure(e).kind
    }
  }

  /**
   * The lists of [data] the widget tells of, with the integrations [known] of it, as they are
   * after [wait] ms at most. Fails with a [TimeoutCancellationException] without the nodes and
   * the pods; any other list that is late counts as one that failed.
   */
  internal suspend fun reads(data: ClusterData, known: Pair<List<Integration>?, Set<String>>, wait: Long = READ_TIMEOUT): NowReads = coroutineScope {
    val end = TimeSource.Monotonic.markNow() + wait.milliseconds
    suspend fun <T> inTime(read: suspend () -> T): T? = withTimeoutOrNull(-end.elapsedNow()) { read() }
    suspend fun renew(resource: Resource<*>) {
      val _ = inTime { data.refresh(resource, priority = Priority.BACKGROUND) }
    }
    val (found, disabled) = known
    fun on(kind: IntegrationKind) = found.orEmpty().firstOrNull { it.kind == kind && it.id !in disabled && !it.unread }
    val start = System.currentTimeMillis()
    // Asked at once, the nodes and the pods first in the queue: nothing is told of a cluster without them.
    val first = listOf(data.nodes, data.pods).map { it.refresh(Priority.BACKGROUND) }
    val jobRuns = data.jobRuns.refresh(Priority.BACKGROUND)
    val others = listOf(data.pendingClaims, data.shortWorkloads).map { it.refresh(Priority.BACKGROUND) }
    val _ = withTimeout(wait) { first.awaitAll() }
    // Nodes or pods the credentials may not list leave the other lists to look at; their tile says so. The read just made
    // tells: a list read before and refused now (a role taken away) is refused, not the failure of the whole widget read.
    val nodesRefused = refusedNow(data.nodes.state.value)
    val nodes = if (nodesRefused) emptyList<KubeNode>() else data.nodes.fresh(start)
    val podsRefused = refusedNow(data.pods.state.value)
    val lines = if (podsRefused) emptyList() else data.pods.fresh(start).map { it.asPod() }
    // Caught here: a coroutine that fails would end the whole read, and the events are often the slowest list to answer.
    val warnings =
      async {
        try {
          inTime { data.call(Priority.BACKGROUND) { kube -> kube.access.list(Listed.EVENTS) { ns -> kube.warningEvents(ns) } } }?.let { Warnings(it) } ?: Warnings(failed = true)
        } catch (_: ListRefusedException) {
          Warnings(refused = true)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          Warnings(failed = true)
        }
      }
    val _ = inTime { jobRuns.await() }
    val jobs = data.jobRuns.last.value.value ?: JobHistory()
    val whole =
      Attention.troubled(lines, jobs.over).map { t -> async { runCatching { inTime { data.call(Priority.BACKGROUND) { it.getPod(t.metadata.namespace.orEmpty(), t.metadata.name) } } }.getOrNull() } }
    val failed: MutableSet<IntegrationKind> = ConcurrentHashMap.newKeySet()
    val refused = Collections.synchronizedSet(mutableSetOf<NowTile>())
    suspend fun <T> part(kind: IntegrationKind, read: suspend () -> T): T? =
      if (on(kind) == null) null
      else
        try {
          read()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          failed += kind
          if (data.failure(e).kind == FailureKind.FORBIDDEN) refused += NowTile.INTEGRATIONS
          null
        }
    suspend fun <T> listed(kind: IntegrationKind, resource: Resource<T>): T? =
      part(kind) {
        val at = System.currentTimeMillis()
        renew(resource)
        resource.fresh(at)
      }
    // A module of several integrations is read once, under the first one found.
    val modules = IntegrationModules.all.map { m -> async { m.kinds.firstOrNull { on(it) != null }?.let { listed(it, data.moduleTrouble.getValue(m.kind)) }?.let { m.kind to it } } }
    // Not an integration: a failed read keeps what the last snapshot said of the webhooks, and of the lists Now watches below.
    val admission =
      async {
        val at = System.currentTimeMillis()
        renew(data.admission)
        runCatching { data.admission.fresh(at) }.getOrNull()
      }
    val watches =
      data.watches.map { (watch, resource) ->
        async {
          val at = System.currentTimeMillis()
          renew(resource)
          runCatching { resource.fresh(at) }.getOrNull()?.let { watch to it }
        }
      }
    val detailed = whole.awaitAll().filterNotNull().associateBy { it.metadata.name to it.metadata.namespace }
    val warned = warnings.await()
    // Read last: the lists refused across the cluster are known once every read above was made.
    val told = modules.awaitAll().filterNotNull().toMap()
    val access = runCatching { inTime { data.call(Priority.BACKGROUND) { it.access.view() } } }.getOrNull()
    val _ = inTime { others.awaitAll() }
    val inUse = IntegrationKind.entries.filter { on(it) != null }.toSet()
    NowReads(
      nodes = nodes,
      pods = Attention.withDetails(lines, detailed),
      jobs = jobs,
      warnings = warned.events,
      claims = data.pendingClaims.state.value.value.orEmpty(),
      replicas = data.shortWorkloads.state.value.value.orEmpty(),
      firing = told.values.firstNotNullOfOrNull { it.firing },
      admission = admission.await(),
      watches = watches.awaitAll().filterNotNull().toMap(),
      modules = told.mapValues { it.value.trouble },
      tiles = told.mapNotNull { (kind, read) -> read.tile?.let { kind to it } }.toMap(),
      failed = failed,
      unread =
        setOfNotNull(
          CoreList.WARNINGS.takeIf { warned.failed },
          CoreList.CLAIMS.takeIf { neverRead(data.pendingClaims) },
          CoreList.CRON_JOBS.takeIf { neverRead(data.jobRuns) },
          CoreList.WORKLOADS.takeIf { neverRead(data.shortWorkloads) },
        ),
      refused =
        refused +
          setOfNotNull(NowTile.NODES.takeIf { nodesRefused }, NowTile.PODS.takeIf { podsRefused }, NowTile.WARNINGS.takeIf { warned.refused }, NowTile.INTEGRATIONS.takeIf { access != null && NowRefusals.partly(access, inUse) }),
      limited = access?.let(NowRefusals::limited),
      within = access?.let(NowRefusals::within).orEmpty(),
    )
  }

  /** The warning events, or why there are none: the credentials may not read them in any namespace, or the read failed. */
  private class Warnings(val events: List<KubeEvent> = emptyList(), val refused: Boolean = false, val failed: Boolean = false)

  /** Whether nothing is known of a list because its read failed or is late; one refused is empty for good. */
  private fun neverRead(resource: Resource<*>): Boolean = resource.last.value.let { it.value == null && it.error?.kind != FailureKind.FORBIDDEN }

  /** Whether the latest read of a list was refused, whatever an earlier one read. */
  private fun refusedNow(loaded: Loaded<*>): Boolean = loaded.error?.kind == FailureKind.FORBIDDEN

  /** The value read at [start] or after, or the failure of that read, which may still be on its way. */
  private fun <T> Resource<T>.fresh(start: Long): T {
    val loaded = state.value
    return loaded.value?.takeIf { loaded.fetchedAt >= start } ?: throw loaded.error?.let(::ReadFailedException) ?: IllegalStateException("not read")
  }
}

/** Runs [NowRefresh] on the schedule the widgets ask for, while the network is up and the battery is not low. */
class NowRefreshJob : JobService() {
  private val runs = JobRuns()

  override fun onStartJob(params: JobParameters): Boolean {
    val app = application as LookoutApplication
    runs.start(app.appScope, params.jobId, { NowRefresh.run(app) }) { jobFinished(params, false) }
    return true
  }

  override fun onStopJob(params: JobParameters): Boolean {
    runs.stop(params.jobId)
    return false
  }

  companion object {
    private const val PERIODIC = 2
    private const val ONCE = 3

    /**
     * Schedules the periodic read the widgets on the home screen ask for, or cancels it when
     * none is left or the refresh is off. A schedule that already matches is kept, so its next
     * run does not move.
     */
    fun sync(context: Context) {
      val settings = WidgetSettings(context)
      val scheduler = context.getSystemService(JobScheduler::class.java)
      val job = RefreshSchedule.job(NowWidgets.ids(context).size, settings.interval, settings.unmeteredOnly) ?: return scheduler.cancel(PERIODIC)
      val pending = scheduler.getPendingJob(PERIODIC)
      val unmetered = pending?.requiredNetwork?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
      if (pending != null && pending.intervalMillis == job.intervalMs && unmetered == job.unmeteredOnly) return
      scheduler.schedule(
        JobInfo.Builder(PERIODIC, ComponentName(context, NowRefreshJob::class.java))
          // A run may come a third of an interval early, which lets Android batch it with others.
          .setPeriodic(job.intervalMs, job.intervalMs / 3)
          .setRequiredNetworkType(if (job.unmeteredOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
          .setRequiresBatteryNotLow(true)
          .setPersisted(true)
          .build()
      )
    }

    /** One read soon, on the same conditions: after a widget is placed or set up. */
    fun soon(context: Context) {
      val settings = WidgetSettings(context)
      if (settings.interval == RefreshInterval.OFF) return
      context
        .getSystemService(JobScheduler::class.java)
        .schedule(
          JobInfo.Builder(ONCE, ComponentName(context, NowRefreshJob::class.java))
            .setRequiredNetworkType(if (settings.unmeteredOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
            .setRequiresBatteryNotLow(true)
            .build()
        )
    }
  }
}

/** The run of each job id, so that stopping one job cancels its own run and no other. */
internal class JobRuns {
  private val runs = ConcurrentHashMap<Int, Job>()

  /** Starts [block] as the run of job [id]; [finished] is called when it ends, stopped or not. */
  fun start(scope: CoroutineScope, id: Int, block: suspend () -> Unit, finished: () -> Unit) {
    val run =
      scope.launch(start = CoroutineStart.LAZY) {
        try {
          block()
        } finally {
          // A run that ends after its job started again leaves the new run's entry.
          runs.remove(id, coroutineContext.job)
          finished()
        }
      }
    runs[id] = run
    run.start()
  }

  /** Cancels the run of job [id]. */
  fun stop(id: Int) {
    runs.remove(id)?.cancel()
  }
}
