package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.ui.logs.lastLogLine
import casa.nerds.lookout.data.unread
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.ui.components.pageScope
import casa.nerds.lookout.navigation.Owners
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.OwnerKind
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Ceph
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Change
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.CronRuns
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.ScaleUpEvents
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.Shown
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NowList
import casa.nerds.lookout.kube.ReplicaCount
import casa.nerds.lookout.kube.Snoozes
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.WorkloadWarning
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.talos.Etcd
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.FleetSubject
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.SavedOwner
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.ui.integrations.Views
import java.time.Duration
import java.time.Instant
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.data.recoveries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface NowUiState {
  /** The stored clusters are still being read. */
  data object Starting : NowUiState

  data object NoCluster : NowUiState

  /**
   * What is known so far: each part fills in as its call answers, and a poll keeps showing the
   * previous values until the new ones land.
   */
  data class Ready(
    val cluster: String,
    val server: String?,
    /** From pods and nodes; null until both answered once. */
    val core: List<AttentionItem>? = null,
    val gitOps: List<AttentionItem> = emptyList(),
    val storage: List<AttentionItem> = emptyList(),
    /** Last log line of the first failing pod, so the card shows the error at once. */
    val firstFailureLog: String? = null,
    /** The workload [firstFailureLog] was read for. */
    val firstFailureOf: WorkloadRef? = null,
    val summary: NowSummary = NowSummary(),
    /** Why pods or nodes could not be read on the last poll. */
    val problem: ReadFailure? = null,
    /** Set while the screen shows a snapshot saved by an earlier run: when it was taken. */
    val savedAt: Long? = null,
    /** When the nodes and pods were last read and worked out in this run; null before. */
    val readAt: Long? = null,
    /** The parts still as the snapshot saved them: no read of this run told them yet. */
    val saved: Set<NowPart> = emptySet(),
    /** The parts a read of this run told, of an integration still in use. */
    val told: Set<NowPart> = emptySet(),
    /** What is shown from before this visit and still to be read again. */
    val checking: NowChecking = NowChecking(),
    /** Whether Argo CD and Rook Ceph are in use, and where etcd opens when it can be read: each has a tile. */
    val argo: Boolean = false,
    val ceph: Boolean = false,
    val etcd: EtcdKey? = null,
    /** With a talosconfig paired and the nodes unread, whether the Talos API still answers: Machines and etcd still open. */
    val talosAnswers: Boolean = false,
    val certificates: List<AttentionItem> = emptyList(),
    val databases: List<AttentionItem> = emptyList(),
    /** Workloads with a container killed for memory below the target of their VerticalPodAutoscaler. */
    val vpas: List<AttentionItem> = emptyList(),
    /** Scrape objects of the Prometheus and VictoriaMetrics operators with targets down or a selector that picks nothing. */
    val scrapes: List<AttentionItem> = emptyList(),
    /** Admission webhook configurations with webhooks whose Service has no ready endpoint. */
    val webhooks: List<AttentionItem> = emptyList(),
    /** When each webhook configuration listed or waiting was first read down, by `kind|name`, as the read at [webhooksAt] left it. */
    val webhooksSince: Map<String, Long> = emptyMap(),
    val webhooksAt: Long? = null,
    /** Alert rules that are not evaluated, which makes a count of zero alerts meaningless. */
    val alertRules: List<AttentionItem> = emptyList(),
    /** Claims that wait for a volume nothing will bring. */
    val claims: List<AttentionItem> = emptyList(),
    /** Claims whose volume is nearly full, as the kubelets measure them. */
    val volumes: List<AttentionItem> = emptyList(),
    val flux: List<AttentionItem> = emptyList(),
    /** Velero's schedules, backups, storage locations and restores that need a person. */
    val velero: List<AttentionItem> = emptyList(),
    /** Kopiur's schedules, snapshots, repositories, restores and maintenances that need a person. */
    val kopiur: List<AttentionItem> = emptyList(),
    /** What each integration module tells that needs a person. */
    val modules: Map<IntegrationKind, List<AttentionItem>> = emptyMap(),
    /** Karpenter's NodePools that launch nothing and NodeClaims stuck before they are ready, and Cluster Autoscaler's trouble. */
    val karpenter: List<AttentionItem> = emptyList(),
    val autoscaler: List<AttentionItem> = emptyList(),
    /**
     * Whether Karpenter is in use, and the namespace of Cluster Autoscaler's status when it is in
     * use and publishes one: each has a tile.
     */
    val karpenterOn: Boolean = false,
    val autoscalerAt: String? = null,
    /** Whether Helm is in use, which has a tile, and its releases that failed or stopped half way. */
    val helmOn: Boolean = false,
    /** The integrations in use were found for this state: until then a snapshot's tiles may stand in ([withSavedTiles]). */
    val integrationsFound: Boolean = false,
    val helm: List<AttentionItem> = emptyList(),
    /** Talos machines with a service that is not healthy, and etcd when it raises an alarm or has no margin left. */
    val talos: List<AttentionItem> = emptyList(),
    val etcdTrouble: List<AttentionItem> = emptyList(),
    /** Talos machines with a clock out of sync or out of the running stage for long, and versions that differ outside an upgrade. */
    val fleet: List<AttentionItem> = emptyList(),
    /** The critical alerts firing, one item per alert name, before the ones about a listed object are told on its item. */
    val alerts: List<AttentionItem> = emptyList(),
    /** The alerts told on the item of the object they name, by the item's key. */
    val alertsOn: Map<String, List<String>> = emptyMap(),
    /** The stored cluster's key: what is kept per cluster on the device goes by it. */
    val key: String = "",
    /** The kubeconfig's client certificate in its last days or over, from the stored kubeconfig, not from a read. */
    val kubeconfigCertificate: List<AttentionItem> = emptyList(),
    /** [items] as Now lists them, snoozed ones aside and similar ones grouped; null until [items] is known. */
    val list: NowList? = null,
    /** What is close to needing a person without being an item yet, each part from the read that finds its items. */
    val kubeconfigAhead: ComingUp.KubeconfigCertificate? = null,
    val certificatesAhead: List<ComingUp.Certificate> = emptyList(),
    val volumesAhead: List<ComingUp.Volume> = emptyList(),
    /**
     * The runs planned within the hour, by the source that found them: [CRON_JOBS] here, and one
     * key per integration that schedules something (its next backups), set with [withRuns].
     */
    val runsAhead: Map<String, List<ComingUp.Run>> = emptyMap(),
    /** What Argo CD and Helm changed lately, from the lists their tiles count. */
    val argoSyncs: List<Change.ArgoSync> = emptyList(),
    /** The Argo CD app of each workload an app manages: a failing workload's item opens it. */
    val owners: Map<WorkloadRef, Owner> = emptyMap(),
    /** The owners a snapshot kept, of its failing workloads: until Argo CD's apps are read again ([withSavedOwners]). */
    val savedOwners: Map<WorkloadRef, Owner> = emptyMap(),
    val helmRevisions: List<Change.HelmRevision> = emptyList(),
    /** The Argo CD apps with something under way and no trouble: listed after every item, in no count. Never saved: it is told live. */
    val argoUnderWay: List<AttentionItem.ArgoUnderWay> = emptyList(),
  ) : NowUiState {
    /** The lines of "Coming up" and of "Changed lately", which Now shows once nothing needs a person. */
    val comingUp: Shown<ComingUp>
      get() = QuietNow.comingUp(kubeconfigAhead, certificatesAhead, volumesAhead, runsAhead.values.flatten(), Instant.now())

    /** This state with the planned runs of [source] replaced by [runs]; a source that has none any more passes an empty list. */
    fun withRuns(source: String, runs: List<ComingUp.Run>): Ready = copy(runsAhead = if (runs.isEmpty()) runsAhead - source else runsAhead + (source to runs))

    companion object {
      /** The source of the CronJobs' next runs in [runsAhead]. */
      const val CRON_JOBS = "cronjobs"
    }

    val lately: Shown<Change>
      get() = QuietNow.lately(comingUp.shown.size, argoSyncs, helmRevisions)

    /** While the latest read of the nodes or pods failed: when what is shown was read. It is not now. */
    val notReadSince: Long?
      get() = if (problem != null && core != null) savedAt ?: readAt else null

    val items: List<AttentionItem>?
      get() = core?.let { Attention.listed(it, alerts, alertRules, etcdTrouble, talos, fleet, autoscaler, karpenter, storage, databases, gitOps, flux, Helm.withoutFluxTwins(helm, flux), certificates, claims, volumes, vpas, scrapes, webhooks, kubeconfigCertificate, velero, kopiur, modules.values.flatten()) }
  }
}

/**
 * The tiles of a state from the readings it holds (a snapshot's), until what decides them is read
 * again: the integrations in use, and etcd's control plane, found once the nodes are read. A tile
 * stands from the first frame instead of coming in later and pushing the list down at a cold
 * start or a switch. Cluster Autoscaler's tile needs its namespace, which no snapshot keeps;
 * etcd's opens on any control plane until its member list is read again.
 */
internal fun NowUiState.Ready.withSavedTiles(): NowUiState.Ready {
  val etcdTile = etcd ?: summary.etcdMembers?.let { EtcdKey(null) }
  if (integrationsFound) return copy(etcd = etcdTile)
  return copy(
    argo = argo || summary.apps != null,
    ceph = ceph || summary.cephHealth != null,
    etcd = etcdTile,
    helmOn = helmOn || summary.helmReleases != null,
    karpenterOn = karpenterOn || summary.nodePools != null,
  )
}

/**
 * The owners a snapshot kept stand in until Argo CD's apps are read again, unless Argo CD is found
 * gone: the owner line of a failing workload's card is there from the first frame instead of
 * coming in later and pushing the list down.
 */
internal fun NowUiState.Ready.withSavedOwners(): NowUiState.Ready =
  if (NowPart.GIT_OPS in saved && !(integrationsFound && !argo) && savedOwners.isNotEmpty()) copy(owners = savedOwners + owners) else this

/**
 * The Argo CD apps of the failing workloads listed, which a snapshot keeps: those shown, so a save
 * before Argo CD answers again keeps the ones the last snapshot had.
 */
internal fun NowUiState.Ready.ownersToSave(): List<SavedOwner> {
  val failing = core.orEmpty().filterIsInstance<AttentionItem.FailingWorkload>().map { it.workload }
  val shown = withSavedOwners().owners
  return failing.mapNotNull { w -> shown[w]?.takeIf { it.kind == OwnerKind.ARGO_APP }?.let { o -> (o.target as? ObjectKey)?.let { SavedOwner(w, it) } } }
}

/** Turns the selected cluster's shared lists into what needs a person. */
@OptIn(ExperimentalCoroutinesApi::class)
class NowViewModel(private val app: LookoutApplication, page: PageReads?) : ViewModel(pageScope(page)) {

  private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

  /** What the screen last showed, for the moment it is shown again. */
  private var last: NowUiState.Ready? = null

  /** The [ClusterData.generation] [last] was read in: after a cleared cache (another identity, say) it is not shown again. */
  private var lastGeneration = 0

  fun refresh() {
    refreshRequests.trySend(Unit)
  }

  /** The selected cluster's state as its calls answer, before its items are arranged into cards. */
  private val gathered: Flow<NowUiState> =
    app.clusters.selected
      .flatMapLatest { cluster -> if (cluster == null) flowOf(null to 0) else app.data(cluster).generation.map { cluster to it } }
      .flatMapLatest { (cluster, generation) ->
        if (cluster == null) flow { app.clusters.awaitLoaded(); emit(NowUiState.NoCluster) }
        else
          channelFlow {
            // The last state of this cluster shows at once while the shared lists fill it again.
            val shown = last?.takeIf { it.cluster == cluster.context && it.server == cluster.server && lastGeneration == generation }
            // Nothing in memory (a cold start): the snapshot saved on disk, while it reads again.
            val saved = if (shown == null) app.nowSnapshots.read(cluster.key) else null
            var current =
              shown
                ?: saved?.let { NowUiState.Ready(cluster.context, cluster.server, it.core, it.gitOps, it.storage, it.firstFailureLog, it.firstFailureOf, it.summary, savedAt = it.savedAt, certificates = it.certificates, databases = it.databases, vpas = it.vpas, scrapes = it.scrapes, webhooks = it.webhooks, webhooksSince = it.webhooksSince, webhooksAt = it.webhooksAt, volumes = it.volumes, alertRules = it.alertRules, claims = it.claims, flux = it.flux, talos = it.talos, etcdTrouble = it.etcd, alerts = it.alerts, fleet = it.fleet, helm = it.helm, karpenter = it.karpenter, autoscaler = it.autoscaler, velero = it.velero, kopiur = it.kopiur, modules = it.modules, savedOwners = it.owners.associate { o -> o.workload to Owner(OwnerKind.ARGO_APP, o.app.name, o.app) }, key = cluster.key, saved = NowPart.entries.toSet()) }
                ?: NowUiState.Ready(cluster.context, cluster.server, key = cluster.key)
            val asOf = current.savedAt ?: current.readAt
            val fromDisk = current.savedAt != null
            current = current.copy(checking = NowChecking(), kubeconfigCertificate = Attention.kubeconfigCertificate(cluster.certificate, System.currentTimeMillis() / 1000), kubeconfigAhead = QuietNow.kubeconfigCertificate(cluster.certificate, Instant.now()))
            // Every part runs on the main thread between its suspensions, so updates never race.
            var saving: Job? = null
            fun update(change: (NowUiState.Ready) -> NowUiState.Ready) {
              current = change(current)
              last = current
              lastGeneration = generation
              trySend(current)
              // Saved a moment after the last change, as soon as there is something worth opening on, with
              // the time the nodes and pods were read: a change after a failed read is not newer data.
              val fresh = current.takeIf { it.core != null && it.savedAt == null } ?: return
              saving?.cancel()
              saving =
                launch {
                  delay(SAVE_DELAY)
                  // Read before a cleared cache (another Act as identity): not saved after the forget.
                  if (app.data(cluster).generation.value != generation) return@launch
                  app.nowSnapshots.write(cluster.key, NowSnapshot(fresh.core, fresh.gitOps, fresh.storage, fresh.firstFailureLog, fresh.summary, fresh.readAt ?: System.currentTimeMillis(), fresh.certificates, fresh.databases, fresh.claims, fresh.flux, fresh.talos, fresh.etcdTrouble, fresh.alerts, fresh.fleet, fresh.helm, firstFailureOf = fresh.firstFailureOf, karpenter = fresh.karpenter, autoscaler = fresh.autoscaler, vpas = fresh.vpas, scrapes = fresh.scrapes, webhooks = fresh.webhooks, webhooksSince = fresh.webhooksSince, webhooksAt = fresh.webhooksAt, velero = fresh.velero, kopiur = fresh.kopiur, modules = fresh.modules, volumes = fresh.volumes, alertRules = fresh.alertRules, owners = fresh.ownersToSave()))
                }
            }
            send(current)
            val data = app.data(cluster)
            follow(data, { current }, ::update)
            if (asOf != null) launch { NowChecks(data, app.integrations).since(asOf, fromDisk).collect { c -> update { it.copy(checking = c) } } }
            var followed = emptyList<Resource<*>>()
            var etcd = emptyList<Resource<*>>()
            integrations(data, { followed = it }, ::update)
            launch {
              // A cluster back from a failure: what failed with it is read again now, not at its next poll.
              combine(data.nodes.state, data.pods.state) { n, p -> NowRefusals.problem(n, p) != null }.recoveries().collect {
                data.refresh(*(listOf(data.volumeUse, data.pendingClaims, data.shortWorkloads, data.cronJobs, data.jobRuns, data.alertRules, data.admission) + followed + etcd).filter { it.last.value.error != null }.toTypedArray(), priority = Priority.VISIBLE)
              }
            }
            launch { followEtcd(data, { etcd = it }, ::update) }
            launch { followTalosServices(data, ::update) }
            launch { followTalosAnswers(data, ::update) }
            launch { followFleetHealth(data, ::update) }
            // The shared lists poll themselves while shown; a pull reads them all ahead of the rest.
            while (true) {
              refreshRequests.receive()
              coroutineScope {
                launch { data.refresh(data.nodes, data.pods, data.jobRuns, data.cronJobs, data.pendingClaims, data.shortWorkloads, data.alertRules, data.admission, *(followed + etcd).toTypedArray()) }
                launch { data.events.refresh() }
              }
            }
          }
      }

  /** [gathered] with its items arranged: the snoozed ones aside, the others as cards. Snoozes that ended are dropped from the store. */
  val state: StateFlow<NowUiState> =
    combine(gathered, app.snoozes.all) { s, snoozes -> s to snoozes }
      .conflate()
      .map { (s, snoozes) ->
        val items = (s as? NowUiState.Ready)?.items ?: return@map s
        val mine = snoozes[s.key].orEmpty()
        val now = System.currentTimeMillis()
        val (live, list, alertsOn) =
          withContext(Dispatchers.Default) {
            val folded = Attention.foldAlerts(items)
            val live = Snoozes.live(mine, folded.items, now, folded.alerts)
            Triple(live, Snoozes.arrange(folded.items, live, now, s.argoUnderWay), folded.alerts)
          }
        // Only the ones that ended go: a snooze made while this ran is not in [live] either.
        if (live.size != mine.size) app.snoozes.remove(s.key, mine.keys - live.keys)
        s.copy(list = list, alertsOn = alertsOn)
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NowUiState.Starting)

  /** Sets [items] aside for [duration], or until their trouble or severity changes when it is null; a new critical alert on one brings it back either way. */
  fun snooze(items: List<AttentionItem>, duration: Duration?) {
    val shown = state.value as? NowUiState.Ready ?: return
    app.snoozes.add(shown.key, Snoozes.of(items, System.currentTimeMillis(), duration, shown.alertsOn))
  }

  fun unsnooze(item: AttentionItem) {
    val cluster = (state.value as? NowUiState.Ready)?.key ?: return
    app.snoozes.remove(cluster, setOf(item.id.key))
  }

  /**
   * Nodes, pods and the CronJobs of Jobs as the shared lists hold them: each part shows as it
   * lands, and what needs a person is worked out off the main thread once all three are in. The
   * workloads short of pods join when their counts land.
   */
  private fun CoroutineScope.follow(data: ClusterData, current: () -> NowUiState.Ready, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    var pods: List<KubePod>? = null
    var nodes: List<KubeNode>? = null
    var jobs: JobHistory? = null
    var warnings: Map<Pair<String, String>, String> = emptyMap()
    var replicas: List<ReplicaCount> = emptyList()
    var workloadWarnings: Map<WorkloadRef, WorkloadWarning> = emptyMap()
    var scaleUps: Map<Pair<String, String>, String> = emptyMap()
    // The nodes or pods failed while parts of the snapshot still showed.
    var failedMeanwhile = false
    suspend fun reassess() {
      val p = pods ?: return
      val n = nodes ?: return
      val j = jobs ?: return
      val items = withContext(Dispatchers.Default) { Attention.items(p, n, Instant.now(), j.cronJobs, warnings, replicas, workloadWarnings, scaleUps, j.over, j.failed) }
      update { it.assessed(items, System.currentTimeMillis(), failedMeanwhile) }
      failedMeanwhile = false
    }
    launch {
      combine(data.nodes.state, data.pods.state) { n, p -> NowRefusals.problem(n, p) }.distinctUntilChanged().collect { e ->
        if (e != null && current().saved.isNotEmpty()) failedMeanwhile = true
        update { it.copy(problem = e) }
      }
    }
    launch {
      // Warnings of the last hour, refolded as the watch brings more.
      data.events.state.mapNotNull { it.events }.distinctUntilChanged { a, b -> a === b }.collectLatest { events ->
        val count = withContext(Dispatchers.Default) { EventFold.warningsSince(events, Instant.now().minus(Duration.ofHours(1))).size }
        update { it.copy(summary = it.summary.copy(warningsLastHour = count)) }
        // A pod that does not start says why only in its events: the last warning goes on its card.
        // So does a StatefulSet, a DaemonSet or a ReplicaSet of its own that cannot create its pods.
        // A pod no node can take says what a node autoscaler did about it.
        val (last, lastOfWorkloads) = withContext(Dispatchers.Default) { EventFold.lastPodWarnings(events) to EventFold.lastWorkloadWarnings(events) }
        val autoscaled = withContext(Dispatchers.Default) { ScaleUpEvents.lastOfPods(events) }
        if (last != warnings || lastOfWorkloads != workloadWarnings || autoscaled != scaleUps) {
          warnings = last
          workloadWarnings = lastOfWorkloads
          scaleUps = autoscaled
          reassess()
        }
      }
    }
    launch {
      data.shortWorkloads.state.mapNotNull { it.value }.distinctUntilChanged().collect { counts ->
        replicas = counts
        reassess()
      }
    }
    launch { data.pendingClaims.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { claims -> update { it.copy(claims = claims).read(NowPart.CLAIMS) } } }
    launch {
      // The list is read seldom; which runs fall within the hour is worked out again as time passes.
      data.cronJobs.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collectLatest { jobs ->
        while (true) {
          val runs = withContext(Dispatchers.Default) { CronRuns.ahead(jobs, Instant.now()) }
          if (current().runsAhead[NowUiState.Ready.CRON_JOBS].orEmpty() != runs) update { it.withRuns(NowUiState.Ready.CRON_JOBS, runs) }
          delay(RECHECK)
        }
      }
    }
    // A call per machine, read every few minutes while shown and not on a pull; a refusal lists nothing.
    launch { data.volumeUse.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { use -> update { it.copy(volumes = Attention.volumes(use), volumesAhead = QuietNow.volumes(use)).read(NowPart.VOLUMES) } } }
    // Read as often as the workloads: a webhook that fails closed and loses its endpoints stalls every rollout it checks.
    launch {
      data.admission.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { read ->
        val down = Admission.attention(read)
        update {
          val now = System.currentTimeMillis()
          val lasting = Admission.lasting(down, it.webhooksSince, it.webhooksAt, now)
          it.copy(webhooks = lasting.items, webhooksSince = lasting.since, webhooksAt = now).read(NowPart.WEBHOOKS)
        }
      }
    }
    launch {
      // Before the first answer nothing is known; a failed read keeps the last answer.
      data.alertRules.state.filter { it.fetchedAt > 0 }.map { it.value }.distinctUntilChanged().collect { rules -> update { it.copy(alertRules = listOfNotNull(rules)).read(NowPart.ALERT_RULES) } }
    }
    launch {
      // Where Jobs cannot be listed, a failed run shows as its Job.
      data.jobRuns.state.mapNotNull { it.value ?: JobHistory().takeIf { _ -> it.error != null } }.distinctUntilChanged().collect { j ->
        jobs = j
        pods?.let { p -> update { it.copy(summary = it.summary.withPods(p, j.over)) } }
        reassess()
      }
    }
    launch {
      // Nodes the credentials may not list are none for the items, and their tile says so instead of a count.
      // Now opens on its own snapshot: lists held on disk for Machines and Search are not read until this run read them.
      data.nodes.state.filter { !it.held }.mapNotNull { l -> NowRefusals.listed(l)?.let { it to NowRefusals.refused(l) } }.distinctUntilChanged { a, b -> a.first === b.first && a.second == b.second }.collect { (n, refused) ->
        nodes = n
        update { it.copy(summary = it.summary.copy(nodesReady = n.count { node -> node.isReady }.takeUnless { refused }, nodes = n.size.takeUnless { refused }).refusing(NowTile.NODES, refused)) }
        reassess()
      }
    }
    launch { data.pods.state.map { NowRefusals.refused(it) }.distinctUntilChanged().collect { r -> update { it.copy(summary = it.summary.refusing(NowTile.PODS, r)) } } }
    launch { data.events.state.map { NowRefusals.refused(it.events, it.problem) }.distinctUntilChanged().collect { r -> update { it.copy(summary = it.summary.refusing(NowTile.WARNINGS, r)) } } }
    val coreReads = listOf(data.nodes, data.pods, data.jobRuns, data.shortWorkloads, data.pendingClaims, data.cronJobs)
    launch {
      // A list refused across the cluster is learned when it is first read: what the access said before every list Now
      // reads answered could call a limited cluster quiet, so an empty Now says it is checking until the access is read after them.
      combine(coreReads.map { r -> r.state.map { it.value != null || it.error != null } } + data.events.state.map { it.answered }) { it.all { a -> a } }.first { it }
      val after = System.currentTimeMillis()
      data.access.stale(Priority.BACKGROUND)
      // While the nodes or the pods fail (offline, say), what the access tells is not taken: the saved headline stays.
      combine(data.access.state.filter { it.fetchedAt >= after }, data.nodes.state, data.pods.state) { a, n, p -> a.value?.takeIf { NowRefusals.problem(n, p) == null }?.let(NowRefusals::limited) }
        .filterNotNull()
        .distinctUntilChanged()
        .collect { l -> update { it.copy(summary = it.summary.copy(limited = l)) } }
    }
    launch {
      // The access is looked at again after each read.
      val reads = coreReads.map { r -> r.state.map { it.fetchedAt to it.error } } + data.events.state.map { Triple(it.connected, it.asOf, it.problem) }
      combine(reads) { it.toList() }
        .distinctUntilChanged()
        .collect { data.refresh(data.access, priority = Priority.BACKGROUND) }
    }
    launch {
      // Pods the credentials may not list in any namespace are none: the other lists are still looked at, and the tile says so.
      data.pods.state.filter { !it.held }.mapNotNull { NowRefusals.listed(it) }.distinctUntilChanged { a, b -> a === b }.collectLatest { lines ->
        val before = pods.orEmpty()
        val light = withContext(Dispatchers.Default) { Attention.withTimesOf(lines.map { it.asPod() }, before) }
        pods = light
        update { it.copy(summary = it.summary.withPods(light, jobs?.over.orEmpty())) }
        reassess()
        // The few pods that need a person are read whole: container names, the scheduler's message,
        // and for a running pod not ready, since when (the table line carries no time).
        val troubled = Attention.troubled(light, jobs?.over.orEmpty())
        if (troubled.isEmpty()) return@collectLatest
        val whole = coroutineScope { troubled.map { t -> async { runCatching { data.call { it.getPod(t.metadata.namespace.orEmpty(), t.metadata.name) } }.getOrNull() } }.awaitAll() }.filterNotNull().associateBy { it.metadata.name to it.metadata.namespace }
        pods = Attention.withDetails(light, whole)
        reassess()
        val firstFailing = current().core?.filterIsInstance<AttentionItem.FailingWorkload>()?.firstOrNull()?.pods?.firstOrNull() ?: return@collectLatest
        // The container and run its Logs opens on, so the line shown is the first one read there.
        val target = PodLogs.target(firstFailing, preferPrevious = true)
        val log = runCatching { data.call { it.lastLogLine(firstFailing.metadata.namespace.orEmpty(), firstFailing.metadata.name, target.container, target.previous) } }.getOrNull()
        update { it.copy(firstFailureLog = log, firstFailureOf = it.core?.filterIsInstance<AttentionItem.FailingWorkload>()?.firstOrNull { f -> f.pods.any { p -> p.metadata.name == firstFailing.metadata.name && p.metadata.namespace == firstFailing.metadata.namespace } }?.workload) }
      }
    }
  }

  /**
   * Argo CD, Rook Ceph, Alertmanager, cert-manager, CloudNativePG, the Vertical Pod Autoscaler, Flux, Karpenter, Cluster Autoscaler, Helm, the monitoring operators, Velero, Kopiur and the integration modules while found and turned on,
   * each from its shared list. What one of them showed goes when it is turned off. [followed] is
   * told the lists in use, for a pull to read again.
   */
  private fun CoroutineScope.integrations(data: ClusterData, followed: (List<Resource<*>>) -> Unit, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    // Without integrations the rest of Now still shows.
    launch { val _ = runCatching { data.call(Priority.BACKGROUND) { app.integrations.of(data.key, it) } } }
    launch {
      combine(app.integrations.found, app.integrations.disabled) { found, disabled -> found?.filter { it.id !in disabled && !it.unread } }
        .filterNotNull()
        .distinctUntilChanged()
        .collectLatest { active ->
          val inUse = active.map { it.kind }.toSet()
          val autoscalerAt = active.firstOrNull { it.kind == IntegrationKind.CLUSTER_AUTOSCALER }?.namespace
          val alerts = IntegrationKind.ALERTMANAGER in inUse
          val argo = IntegrationKind.ARGO_CD in inUse
          val ceph = IntegrationKind.ROOK_CEPH in inUse
          val certificates = IntegrationKind.CERT_MANAGER in inUse
          val databases = IntegrationKind.CLOUDNATIVE_PG in inUse
          val vpas = IntegrationKind.VERTICAL_POD_AUTOSCALER in inUse
          val flux = IntegrationKind.FLUX in inUse
          val velero = IntegrationKind.VELERO in inUse
          val kopiur = IntegrationKind.KOPIUR in inUse
          val modules = IntegrationModules.all.filter { it.kind in inUse }
          val karpenter = IntegrationKind.KARPENTER in inUse
          val autoscaler = IntegrationKind.CLUSTER_AUTOSCALER in inUse
          val scrapes = IntegrationKind.PROMETHEUS_OPERATOR in inUse || IntegrationKind.VM_OPERATOR in inUse
          val helm = IntegrationKind.HELM in inUse
          val reads = data.integrationReads.filterKeys { it in inUse }.values.distinct()
          followed(reads)
          update {
            val m = it.summary
            it.copy(
              summary =
                m.copy(
                  firingAlerts = m.firingAlerts.takeIf { alerts },
                  criticalAlerts = if (alerts) m.criticalAlerts else 0,
                  appsSynced = m.appsSynced.takeIf { argo },
                  apps = m.apps.takeIf { argo },
                  appsWarn = m.appsWarn && argo,
                  cephHealth = m.cephHealth.takeIf { ceph },
                  cephFill = m.cephFill.takeIf { ceph },
                  helmDeployed = m.helmDeployed.takeIf { helm },
                  helmReleases = m.helmReleases.takeIf { helm },
                  helmWarn = m.helmWarn && helm,
                  nodePoolsOk = m.nodePoolsOk.takeIf { karpenter },
                  nodePools = m.nodePools.takeIf { karpenter },
                  autoscalerState = m.autoscalerState.takeIf { autoscaler },
                  autoscalerGroups = m.autoscalerGroups.takeIf { autoscaler },
                  autoscalerGroupsOk = m.autoscalerGroupsOk.takeIf { autoscaler },
                  refused = m.refused - setOfNotNull(NowTile.APPS.takeUnless { argo }, NowTile.CEPH.takeUnless { ceph }, NowTile.INTEGRATIONS.takeIf { reads.isEmpty() }),
                ),
              told =
                it.told -
                  setOfNotNull(
                    NowPart.GIT_OPS.takeUnless { argo },
                    NowPart.STORAGE.takeUnless { ceph },
                    NowPart.CERTIFICATES.takeUnless { certificates },
                    NowPart.DATABASES.takeUnless { databases },
                    NowPart.FLUX.takeUnless { flux },
                    NowPart.VELERO.takeUnless { velero },
                    NowPart.KOPIUR.takeUnless { kopiur },
                    NowPart.KARPENTER.takeUnless { karpenter },
                    NowPart.SCRAPES.takeUnless { scrapes },
                  ) - (IntegrationModules.all - modules.toSet()).map(NowPart::of).toSet(),
              gitOps = if (argo) it.gitOps else emptyList(),
              storage = if (ceph) it.storage else emptyList(),
              certificates = if (certificates) it.certificates else emptyList(),
              certificatesAhead = if (certificates) it.certificatesAhead else emptyList(),
              argoSyncs = if (argo) it.argoSyncs else emptyList(),
              argoUnderWay = if (argo) it.argoUnderWay else emptyList(),
              owners = if (argo) it.owners else emptyMap(),
              helmRevisions = if (helm) it.helmRevisions else emptyList(),
              databases = if (databases) it.databases else emptyList(),
              vpas = if (vpas) it.vpas else emptyList(),
              flux = if (flux) it.flux else emptyList(),
              velero = if (velero) it.velero else emptyList(),
              kopiur = if (kopiur) it.kopiur else emptyList(),
              modules = it.modules.filterKeys { k -> k in inUse },
              runsAhead = (if (velero) it.runsAhead else it.runsAhead - VELERO_RUNS).let { r -> if (kopiur) r else r - KOPIUR_RUNS },
              karpenter = if (karpenter) it.karpenter else emptyList(),
              autoscaler = if (autoscaler) it.autoscaler else emptyList(),
              scrapes = if (scrapes) it.scrapes else emptyList(),
              helm = if (helm) it.helm else emptyList(),
              helmOn = helm,
              integrationsFound = true,
              karpenterOn = karpenter,
              autoscalerAt = autoscalerAt.takeIf { autoscaler },
              alerts = if (alerts) it.alerts else emptyList(),
              argo = argo,
              ceph = ceph,
            )
          }
          coroutineScope {
            if (alerts) launch { followAlerts(data, update) }
            if (argo) launch { followArgo(data, update) }
            if (argo) launch { followRefusal(data.argoAppsLive, NowTile.APPS, update) }
            if (ceph) launch { followCeph(data, update) }
            if (ceph) launch { followRefusal(data.cephClusters.state, NowTile.CEPH, update) }
            if (reads.isNotEmpty())
              launch {
                // Refused whole, or read in part: a list of it refused across the cluster (Backups, where Schedules answered).
                val whole = combine(reads.map { r -> r.state.map { NowRefusals.refused(it) } }) { it.any { r -> r } }
                val partly = data.access.state.map { l -> l.value?.let { NowRefusals.partly(it, inUse) } == true }
                combine(whole, partly) { w, p -> w || p }.distinctUntilChanged().collect { r -> update { it.copy(summary = it.summary.refusing(NowTile.INTEGRATIONS, r)) } }
              }
            // The access learns a list refused when it is read: it is looked at again after each read of an integration.
            if (reads.isNotEmpty()) launch { combine(reads.map { r -> r.state.map { it.fetchedAt to it.error } }) { it.toList() }.distinctUntilChanged().collect { data.refresh(data.access, priority = Priority.BACKGROUND) } }
            if (certificates) launch { data.certificates.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { read -> update { it.copy(certificates = read.trouble, certificatesAhead = read.ahead).read(NowPart.CERTIFICATES) } } }
            if (databases) launch { data.databaseTrouble.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { items -> update { it.copy(databases = items).read(NowPart.DATABASES) } } }
            if (vpas) launch { data.vpaTrouble.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { items -> update { it.copy(vpas = items).read(NowPart.VPAS) } } }
            if (flux) launch { data.fluxTrouble.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { items -> update { it.copy(flux = items).read(NowPart.FLUX) } } }
            if (velero) launch { followVelero(data, update) }
            if (kopiur) launch { followKopiur(data, update) }
            for (module in modules) {
              val trouble = data.moduleTrouble.getValue(module.kind)
              launch { trouble.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { items -> update { it.copy(modules = it.modules + (module.kind to items)).read(NowPart.of(module)) } } }
            }
            if (karpenter)
              launch {
                data.karpenterTrouble.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { read ->
                  update { it.copy(karpenter = read.items, summary = it.summary.copy(nodePoolsOk = read.poolsOk, nodePools = read.pools)).read(NowPart.KARPENTER) }
                }
              }
            if (autoscaler)
              launch {
                data.autoscalerTrouble.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { read ->
                  update { it.copy(autoscaler = read.items, summary = it.summary.copy(autoscalerState = read.state, autoscalerGroups = read.groups, autoscalerGroupsOk = read.groupsOk)).read(NowPart.AUTOSCALER) }
                }
              }
            if (scrapes) launch { data.scrapeTrouble.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { items -> update { it.copy(scrapes = items).read(NowPart.SCRAPES) } } }
            if (helm) launch { followHelm(data, update) }
          }
        }
    }
  }

  /** Velero's items, and its next backups within the hour, worked out again as time passes between two reads. */
  private suspend fun followVelero(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.velero.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collectLatest { read ->
      update { it.copy(velero = read.trouble).read(NowPart.VELERO) }
      while (true) {
        val runs = withContext(Dispatchers.Default) { VeleroPages.runsAhead(read.schedules, Instant.now()) }
        update { if (it.runsAhead[VELERO_RUNS].orEmpty() != runs) it.withRuns(VELERO_RUNS, runs) else it }
        delay(RECHECK)
      }
    }
  }

  /** Kopiur's items, and its next snapshots within the hour, worked out again as time passes between two reads. */
  private suspend fun followKopiur(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.kopiur.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collectLatest { read ->
      update { it.copy(kopiur = read.trouble).read(NowPart.KOPIUR) }
      while (true) {
        val runs = withContext(Dispatchers.Default) { KopiurPages.runsAhead(read.schedules, Instant.now()) }
        update { if (it.runsAhead[KOPIUR_RUNS].orEmpty() != runs) it.withRuns(KOPIUR_RUNS, runs) else it }
        delay(RECHECK)
      }
    }
  }

  private suspend fun followAlerts(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    // Not read yet says nothing: the count shown (from memory or the saved snapshot) stays until
    // Alertmanager answers, or fails with no count ever read.
    data.alerts.state
      .filter { it.value != null || it.error != null }
      .distinctUntilChanged { a, b -> a.value === b.value && (a.value != null || a.error == b.error) }
      .collect { l ->
        val firing = l.value?.second?.count { it.counted }
        val red = l.value?.second.orEmpty().count { it.critical }
        // A read that failed keeps the alerts last listed, as it keeps the count.
        val critical = l.value?.second?.let { withContext(Dispatchers.Default) { Attention.alerts(it) } }
        update { s -> s.copy(summary = s.summary.copy(firingAlerts = firing, criticalAlerts = red), alerts = critical ?: s.alerts).let { if (critical != null) it.read(NowPart.ALERTS) else it } }
      }
  }

  /** The Argo CD apps as the list reads them, an app under way as its own watch tells it: its row follows the sync live. */
  private suspend fun followArgo(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.argoAppsLive.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.conflate().collect { apps ->
      val now = Instant.now()
      val (items, line, syncs) = withContext(Dispatchers.Default) { Triple(Attention.argo(apps, now), Views.apps(apps), QuietNow.argoSyncs(apps, now)) }
      val (underWay, owners) = withContext(Dispatchers.Default) { Attention.argoUnderWay(apps, now) to Owners.argoWorkloads(apps) }
      // The tile warns for every app that has an item, and for no other: a sync under way is not one.
      update { it.copy(gitOps = items, argoSyncs = syncs, owners = owners, argoUnderWay = underWay, summary = it.summary.copy(appsSynced = line.synced, apps = line.total, appsWarn = items.isNotEmpty())).read(NowPart.GIT_OPS) }
    }
  }

  private suspend fun followHelm(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.helmReleases.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collectLatest { list ->
      // A pending release turns stuck with time alone, so the list is looked at again between two reads.
      while (true) {
        val now = Instant.now()
        val (items, revisions) = withContext(Dispatchers.Default) { Helm.attention(list.releases, now) to QuietNow.helmRevisions(list.releases, now) }
        update { it.copy(helm = items, helmRevisions = revisions, summary = it.summary.copy(helmDeployed = list.releases.count { r -> r.latest.status == Helm.DEPLOYED }, helmReleases = list.releases.size, helmWarn = items.isNotEmpty())).read(NowPart.HELM) }
        if (list.releases.none { Helm.isPending(it.latest.status) }) break
        delay(RECHECK)
      }
    }
  }

  /** Marks [tile] refused while [state] is a list the credentials may not read. */
  private suspend fun followRefusal(state: Flow<Loaded<*>>, tile: NowTile, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) =
    state.map { NowRefusals.refused(it) }.distinctUntilChanged().collect { r -> update { it.copy(summary = it.summary.refusing(tile, r)) } }

  private suspend fun followCeph(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.cephClusters.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { clusters ->
      val items = Ceph.attention(clusters)
      val line = Views.ceph(clusters)
      update { it.copy(storage = items, summary = it.summary.copy(cephHealth = line?.health, cephFill = line?.fill)).read(NowPart.STORAGE) }
    }
  }

  /**
   * etcd's member count and what is wrong with it, with a talosconfig paired and a control plane
   * among the nodes, or the talosconfig's endpoint when the nodes cannot be read: the member list
   * the Machines tab shows too, and the alarms, both asked of that one control plane. [followed]
   * is told those reads, for a pull to make them again.
   */
  private suspend fun followEtcd(data: ClusterData, followed: (List<Resource<*>>) -> Unit, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.talosPaired.collectLatest { paired ->
      val key = if (paired) data.nodes.state.first { it.value != null || it.error != null }.let { Views.etcdKey(true, it.value, unread = it.error != null) } else null
      update { it.copy(etcd = key, summary = if (key == null) it.summary.copy(etcdMembers = null, etcdNoLeader = false) else it.summary, etcdTrouble = if (key == null) emptyList() else it.etcdTrouble) }
      if (key == null) return@collectLatest followed(emptyList())
      val members = data.etcdMembers(key.node)
      val alarms = data.etcdAlarms(key.node)
      followed(listOf(members, alarms))
      coroutineScope {
        launch {
          members.state.mapNotNull { it.value }.distinctUntilChanged { a, b -> a === b }.collect { read ->
            val tile = Etcd.tile(read)
            update { it.copy(summary = it.summary.copy(etcdMembers = tile.members, etcdNoLeader = tile.noLeader)).read(NowPart.ETCD) }
          }
        }
        launch {
          // Nodes not read (refused, or failing) leave the control planes unknown (null): the members etcd lists stand for them.
          val controlPlanes = data.nodes.state.filter { it.value != null || it.error != null }.map { l -> l.value?.count { it.isControlPlane } }.distinctUntilChanged()
          // What an earlier run showed stays until the members answer, or fail.
          combine(members.state.filter { it.value != null || it.error != null }, alarms.state, controlPlanes) { m, a, cps ->
              val listed = m.value?.takeIf { it.listed }?.views?.map { it.member }
              Attention.etcd(listed, a.value.orEmpty(), cps ?: listed?.size ?: 0, key.node)
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .collect { items -> update { it.copy(etcdTrouble = items).read(NowPart.ETCD) } }
        }
      }
    }
  }

  /**
   * Whether the Talos API answers while the nodes cannot be read, with a talosconfig paired:
   * the read Machines lists them from then, shared with it.
   */
  private suspend fun followTalosAnswers(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.talosPaired.collectLatest { paired ->
      if (!paired) return@collectLatest update { it.copy(talosAnswers = false) }
      data.nodes.state
        .map { it.unread }
        .distinctUntilChanged()
        .collectLatest { unread ->
          if (!unread) return@collectLatest update { it.copy(talosAnswers = false) }
          data.talosRoster.state.map { it.value != null && it.error == null }.distinctUntilChanged().collect { answers -> update { it.copy(talosAnswers = answers) } }
        }
    }
  }

  /**
   * The Talos machines with a service that is not healthy, with a talosconfig paired: the read
   * per machine that the Machines tab makes, shared with it and made again every few minutes
   * while shown. A pull does not make them again: they cost a call per machine.
   */
  private suspend fun followTalosServices(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.talosPaired.collectLatest { paired ->
      if (!paired) return@collectLatest update { it.copy(talos = emptyList()) }
      data.nodes.state
        .mapNotNull { l -> l.value?.filter { it.runsTalos && it.address != null }?.map { it.metadata.name to it.address } }
        .distinctUntilChanged()
        .collectLatest { machines ->
          if (machines.isEmpty()) return@collectLatest update { it.copy(talos = emptyList()) }
          combine(machines.map { (name, address) -> data.talosNode(address).state.map { Triple(name, address, it) } }) { it.toList() }
            // What an earlier run showed stays until every machine answered, or failed.
            .filter { all -> all.none { it.third.value == null && it.third.error == null } }
            .map { all -> Attention.talosServices(all.map { (name, address, read) -> Triple(name, address, read.value?.unhealthyServices.orEmpty()) }) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .collect { items -> update { it.copy(talos = items).read(NowPart.TALOS) } }
        }
    }
  }

  /**
   * What the health of the Talos fleet asks of a person, with a talosconfig paired: each
   * machine's version (the read the Machines tab makes) and what it reports of its stage, its
   * clock and a staged upgrade (three resources per machine), both shared with that tab and read
   * again every few minutes while shown. A pull does not make them again.
   */
  private suspend fun followFleetHealth(data: ClusterData, update: ((NowUiState.Ready) -> NowUiState.Ready) -> Unit) {
    data.talosPaired.collectLatest { paired ->
      if (!paired) return@collectLatest update { it.copy(fleet = emptyList()) }
      data.nodes.state
        .mapNotNull { l -> l.value?.filter { it.runsTalos && it.address != null }?.map { Triple(it.metadata.name, it.address, it.status.nodeInfo.kubeletVersion) } }
        .distinctUntilChanged()
        .collectLatest { machines ->
          if (machines.isEmpty()) return@collectLatest update { it.copy(fleet = emptyList()) }
          combine(
              machines.map { (name, address, kubelet) ->
                combine(data.talosNode(address).state, data.talosHealth(address).state) { node, health ->
                  // Null until both reads of the machine answered, or failed.
                  if ((node.value == null && node.error == null) || (health.value == null && health.error == null)) null
                  else FleetSubject(name, address, node.value?.version, kubelet, health.value)
                }
              }
            ) { it.toList() }
            // What an earlier run showed stays until every machine answered, or failed.
            .filter { all -> all.none { it == null } }
            .map { all -> FleetHealth.attention(all.filterNotNull(), Instant.now()) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .collect { items -> update { it.copy(fleet = items).read(NowPart.FLEET) } }
        }
    }
  }

  private companion object {
    const val SAVE_DELAY = 1_000L

    /** The source of Velero's next backups in [NowUiState.Ready.runsAhead]. */
    const val VELERO_RUNS = "velero"

    /** The source of Kopiur's next snapshots in [NowUiState.Ready.runsAhead]. */
    const val KOPIUR_RUNS = "kopiur"

    /** How often what time alone changes is looked at again between two reads: a pending Helm release against its grace, the runs within the hour. */
    const val RECHECK = 60_000L
  }
}
