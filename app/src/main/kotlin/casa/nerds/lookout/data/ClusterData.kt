package casa.nerds.lookout.data

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.DesignedObjects
import casa.nerds.lookout.integrations.EngineFires
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.LiveObjects
import casa.nerds.lookout.integrations.ModuleRead
import casa.nerds.lookout.integrations.IntegrationModule
import casa.nerds.lookout.integrations.ReadPace
import casa.nerds.lookout.integrations.SharedLists
import casa.nerds.lookout.integrations.AlertSilences
import casa.nerds.lookout.integrations.HelmPayloads
import casa.nerds.lookout.integrations.VeleroDownloads
import casa.nerds.lookout.kube.Carried
import casa.nerds.lookout.kube.CarriedList
import casa.nerds.lookout.kube.Carriers
import casa.nerds.lookout.kube.Claim
import casa.nerds.lookout.kube.NamespaceRules
import casa.nerds.lookout.kube.MachineUse
import casa.nerds.lookout.kube.NodeDisks
import casa.nerds.lookout.kube.PodUses
import casa.nerds.lookout.kube.StoredVolumes
import casa.nerds.lookout.navigation.VeleroFileKey
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.LogPaging
import casa.nerds.lookout.integrations.LogStore
import casa.nerds.lookout.integrations.GivenCheck
import casa.nerds.lookout.integrations.GivenService
import casa.nerds.lookout.integrations.LogSubject
import casa.nerds.lookout.integrations.LokiFormKept
import casa.nerds.lookout.integrations.StoredLine
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.AlertDelivery
import casa.nerds.lookout.integrations.AlertRules
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.EndedAlerts
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.integrations.VeleroWrites
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.FormNames
import casa.nerds.lookout.kube.HeldKinds
import casa.nerds.lookout.kube.ImagePods
import casa.nerds.lookout.kube.InstanceList
import casa.nerds.lookout.kube.CustomKinds
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.NamedPort
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClaimList
import casa.nerds.lookout.kube.ClaimReads
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.Drain
import casa.nerds.lookout.kube.DrainRoom
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.HostPorts
import casa.nerds.lookout.kube.ExecAccess
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.NodeMetricsList
import casa.nerds.lookout.kube.kubeadmConfigured
import casa.nerds.lookout.kube.NodeShellPod
import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.kube.NodeAsks
import casa.nerds.lookout.kube.NodeResources
import casa.nerds.lookout.kube.NodeUsages
import casa.nerds.lookout.kube.PodRoom
import casa.nerds.lookout.kube.PodRooms
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.NetworkPolicies
import casa.nerds.lookout.kube.Outside
import casa.nerds.lookout.kube.PartlyDoneException
import casa.nerds.lookout.kube.PathApp
import casa.nerds.lookout.kube.PathReads
import casa.nerds.lookout.kube.PathReport
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.SchemaFields
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.store.savedSchema
import casa.nerds.lookout.store.holdVersions
import casa.nerds.lookout.store.SchemaShelf
import casa.nerds.lookout.kube.OpenApiIndex
import casa.nerds.lookout.kube.KindSchemas
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.SchemaVersion
import casa.nerds.lookout.kube.SchemaSkeleton
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ReplicaCount
import casa.nerds.lookout.kube.ServiceSelector
import casa.nerds.lookout.kube.Replicas
import casa.nerds.lookout.kube.TemplateRefs
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.StoredUsage
import casa.nerds.lookout.kube.VolumeStats
import casa.nerds.lookout.kube.VolumeUse
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.HelmSnapshot
import casa.nerds.lookout.store.Kept
import casa.nerds.lookout.store.HeldLists
import casa.nerds.lookout.store.savedFor
import casa.nerds.lookout.talos.CosiResource
import casa.nerds.lookout.talos.CosiWatchState
import casa.nerds.lookout.talos.EtcdMembers
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.MachineHealth
import casa.nerds.lookout.talos.MachineStats
import casa.nerds.lookout.talos.ProcessSort
import casa.nerds.lookout.talos.ResolvedTalosContext
import casa.nerds.lookout.talos.TalosCatalog
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosRoster
import casa.nerds.lookout.talos.RosterMachine
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.MemberSpec
import casa.nerds.lookout.talos.TalosFileGate
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.talos.TalosLocked
import casa.nerds.lookout.talos.TalosReads
import casa.nerds.lookout.talos.TalosMachine
import casa.nerds.lookout.talos.TalosMount
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosPath
import casa.nerds.lookout.talos.TalosProcess
import casa.nerds.lookout.talos.TalosRefused
import casa.nerds.lookout.talos.TalosSocket
import casa.nerds.lookout.talos.TalosType
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.talos.talosWorded
import casa.nerds.lookout.talos.TalosDownload
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The clients a read may use. Reads never queue further calls from inside themselves. */
interface Clients {
  suspend fun kube(): KubeClient

  /** Fails when no talosconfig is paired with the cluster. */
  suspend fun talos(): TalosClient

  /**
   * The version of [kind] in [group] Lookout's designed code reads on this cluster: the newest
   * of [casa.nerds.lookout.kube.KnownVersions] it serves, or null. Takes no turn of the queue,
   * so a read may ask it.
   */
  suspend fun versionOf(group: String, kind: String): String?
}

/** The resource a read asked for by id, or null when the machine has none under that id. */
data class TalosFound(val resource: CosiResource?)

/** Search's index of every kind but pods, the kinds the credentials may not list, and those whose read failed otherwise. */
@Serializable
data class MetadataIndex(val objects: List<IndexedObject>, val refused: List<String>, val unread: List<String> = emptyList())

/** What [namespace] holds by this index, which is null when it could not be read at all. */
internal fun MetadataIndex?.heldIn(namespace: String): HeldKinds =
  if (this == null) HeldKinds(unread = null)
  else {
    val held = objects.filter { it.namespace == namespace }
    HeldKinds(
      counts = held.groupingBy { it.kind }.eachCount(),
      failing = held.filter { it.problem != null }.groupingBy { it.kind }.eachCount(),
      unread = countable(true, unread).sorted(),
      refused = countable(true, refused).sorted(),
    )
  }

/**
 * Search's index from one metadata list per kind ([results], in the order of [kinds]): a kind
 * whose list was refused ([refusal]) is told as refused, one whose read failed otherwise (a
 * timeout, a 5xx, a 404) as unread. Every kind failing is a failure, unless every one was refused
 * (a role for pods only): then the index holds none and the pods still search.
 */
internal fun metadataIndex(kinds: List<String>, results: List<Result<List<IndexedObject>>>, refusal: (Throwable) -> Boolean): MetadataIndex {
  val failed = kinds.zip(results).mapNotNull { (kind, read) -> read.exceptionOrNull()?.let { kind to it } }
  if (failed.size == kinds.size) failed.firstOrNull { !refusal(it.second) }?.let { throw it.second }
  val (refused, unread) = failed.partition { refusal(it.second) }
  return MetadataIndex(results.flatMap { it.getOrDefault(emptyList()) }, refused.map { it.first }, unread.map { it.first })
}

/**
 * Every read of one cluster goes through here: the lists several screens show, each read once
 * for all of them, and the reads one screen asks for, kept under a key. All of them wait their
 * turn in the [FetchQueue] of this cluster, so what a person asked for comes first.
 */
class ClusterData(
  private val scope: CoroutineScope,
  private val queue: FetchQueue,
  /** The key of the cluster these reads are of (`StoredCluster.key`). */
  val key: String,
  eventSnapshots: Kept<EventsSnapshot>,
  helmSnapshots: Kept<HelmSnapshot>,
  private val integrations: Integrations,
  private val connect: suspend () -> KubeClient,
  private val talosContext: suspend () -> ResolvedTalosContext?,
  readOnly: () -> Boolean,
  /** The shell window of the app, which a confirmed operation opens on a container of this cluster. */
  private val shells: ShellWindow,
  /** The in-app demo cluster: canned answers, no writes, and no types that hold secrets. */
  val demo: Boolean = false,
  /** Whether the demo is on the day of a story, which plays one change (`DemoStory`). */
  demoPlays: () -> Boolean = { false },
  /** Makes the Talos client of a context: over TLS to its endpoint, or the demo's canned machines. */
  private val makeTalos: (ResolvedTalosContext) -> TalosClient = { TalosClient(it) },
  /** The client of the links Velero signs to its storage location, which are no API server's: the phone's own trust, short waits. */
  objectStoreHttp: OkHttpClient = OkHttpClient(),
  /** Where the nodes, the pods, Search's index and the schemas explained are kept for a cold start; none keeps them in memory only. */
  private val heldLists: HeldLists? = null,
  /** Whether the API server can be reached now: the phone's network and the last calls of [connect]'s client ([Reach.interceptor]). */
  val reach: Reach = Reach(MutableStateFlow(true), scope),
  /** Whether a started screen of the app shows this cluster: an API server that does not answer is asked again only then. */
  private val active: StateFlow<Boolean> = MutableStateFlow(false),
  /** Emits at once, then each time the talosconfig paired with the cluster may be another, or none. */
  talosChanges: Flow<Unit> = flowOf(Unit),
) : Clients {
  private val connecting = Mutex()
  private var client: KubeClient? = null
  private var talosClient: Pair<ResolvedTalosContext, TalosClient>? = null

  /** The API server's client, for streams; reads go through [call] or [read], changes through [write]. */
  override suspend fun kube(): KubeClient = connecting.withLock { client ?: connect().also { client = it } }

  private val gate = WriteGate(demo, demoPlays, readOnly)

  /** The files of Velero: what [write] of a [VeleroWrites.Download] reads, kept for the screen that shows them. */
  val velero = VeleroDownloads(gate, objectStoreHttp, { kube() }, { group, kind -> versionOf(group, kind) })

  /**
   * Sends [action], or checks it with a server-side dry run. Refused, dry run included, on a
   * read-only cluster. A change is sent only with [proof]: a fresh [Unlocked] or the
   * [Confirmed] operation it is part of.
   * A failure on the way to the server or of its credentials is told as a read's is
   * ([ReadFailure]); what the API server refuses keeps its words.
   */
  suspend fun write(action: WriteAction, dryRun: Boolean, proof: Proof?): Sent =
    try {
      if (action is VeleroWrites.Download && !dryRun) velero.download(action, proof)
      else gate.write(dryRun, proof) { kube().writes.apply(action, dryRun, ::versionOf) }.also { if (!dryRun) wrote(action) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: PartlyDoneException) {
      wrote(action)
      throw e
    } catch (e: Exception) {
      throw writeFailure(e, failure(e))
    }

  private val staling: MutableSet<Resource<*>> = ConcurrentHashMap.newKeySet()

  /**
   * Makes the shared reads [action] changed stale ([AfterWrite]), a moment later: the API server
   * takes that moment to show a change, and the evictions of a drain come one after the other.
   * The pages that show them wait for that read ([Wait.WRITE]) from the change on.
   */
  private fun wrote(action: WriteAction) {
    val lists =
      AfterWrite.of(action).map {
        when (it) {
          AfterWrite.Shared.NODES -> nodes
          AfterWrite.Shared.PODS -> pods
          AfterWrite.Shared.WORKLOADS -> shortWorkloads
          AfterWrite.Shared.JOBS -> jobRuns
          AfterWrite.Shared.CRON_JOBS -> cronJobs
          AfterWrite.Shared.CLAIMS -> pendingClaims
          AfterWrite.Shared.ADMISSION -> admission
        }
      }
    (lists + listOfNotNull(AfterWrite.module(action)?.let { moduleTrouble[it] }, AfterWrite.watch(action)?.let { watches[it] })).forEach { list ->
      // A page that shows the list waits from now until the read that shows the change.
      list.expect(Wait.WRITE)
      if (staling.add(list))
        scope.launch {
          delay(WRITE_SETTLE)
          staling.remove(list)
          list.stale(why = Wait.WRITE)
        }
    }
  }

  /** Whether what [screen] shows was read lately enough to be shown without a new request. */
  fun holds(screen: NavKey): Boolean = screen is VeleroFileKey && velero.holds(screen.file)

  /**
   * Runs [operation] as one operation confirmed with [proof], a fresh [Unlocked] taken here: its
   * changes, sent with the [Confirmed] it is given, pass while it runs and not after. Refused on
   * a read-only cluster before the proof is taken.
   */
  suspend fun <T> confirmed(proof: Proof?, operation: suspend (Confirmed) -> T): T = gate.confirmed(proof) { operation(it) }

  /**
   * A drain of [node]: its plan from the node, the pods bound to it and the cluster's
   * PodDisruptionBudgets, read ahead of background reads, and its cordon and evictions through
   * [write]. A cluster that does not let the budgets be listed gets a plan without them: the
   * dry run of each eviction still tells which one is held. The nodes and the volumes, which tell
   * where the pods can go, are left out the same way, and so are the pods of the other nodes,
   * which tell those that keep a pod off a node and the workloads that have no copy there, and the
   * Jobs of the pods, which tell what each loses.
   */
  fun drain(node: String): NodeDrain =
    NodeDrain(
      node,
      readPlan = {
        val everywhere = runCatching { pods.current() }.getOrNull().orEmpty()
        call(Priority.USER) { kube ->
          val read = kube.raw(ResourceTypes.forKind("Node")!!.path(null, node))
          val pods = items(kube.raw(podsOn(node)))
          val budgets =
            try {
              items(kube.raw("/apis/policy/v1/poddisruptionbudgets"))
            } catch (e: KubeApiException) {
              emptyList()
            }
          val nodes = runCatching { items(kube.raw("/api/v1/nodes")) }.getOrNull()
          val volumes = if (pods.any(Drain::claims)) runCatching { items(kube.raw("/api/v1/persistentvolumes")) }.getOrNull() else null
          val job = ResourceTypes.forKind("Job")!!
          val jobs = coroutineScope { Drain.jobs(pods).map { (namespace, name) -> async { runCatching { kube.raw(job.path(namespace, name)) }.getOrNull() } }.awaitAll() }.filterNotNull()
          withContext(Dispatchers.Default) { Drain.withJobs(Drain.withOnlyCopies(Drain.plan(node, read, pods, Drain.budgets(budgets), nodes, volumes.orEmpty(), everywhere), everywhere), pods, jobs) }
        }
      },
      readRoom = { plan ->
        call(Priority.VISIBLE) { kube ->
          val pods = DrainRoom.toRead(plan).associateWith { items(kube.raw(podsOn(it))) }
          withContext(Dispatchers.Default) { DrainRoom.short(plan, pods.mapValues { NodeResources.asks(it.value) }) }
        }
      },
      podsThere = { call(Priority.USER) { kube -> items(kube.raw(podsOn(node))).mapNotNull { ((it["metadata"] as? JsonObject)?.get("uid") as? JsonPrimitive)?.contentOrNull }.toSet() } },
      write = ::write,
      confirm = ::confirmed,
    )

  /** What the kubelet of the machine [node] says of it and of its pods, one read for all the screens that show some of it. */
  fun machineUse(node: String): Resource<MachineUse> =
    read("machine|use|$node", SLOW_POLL) {
      val use = PodUses.read(kube(), node)
      val disks = use.disks ?: return@read use
      use.copy(disks = disksRead.updateAndGet { it + NodeDisks.since(mapOf(node to disks), it, Instant.now()) }[node])
    }

  /** What the pods bound to [node] ask for: their whole specs, read seldom. */
  fun nodeAsks(node: String): Resource<NodeAsks> =
    read("node-asks|$node", SLOW_POLL) {
      val pods = items(kube().raw(podsOn(node)))
      withContext(Dispatchers.Default) { NodeResources.asks(pods) }
    }

  /**
   * The machines the closest to have room for the pod [name] of [namespace], one the scheduler finds none for ([PodRooms]);
   * null when it waits for something else, or when too many machines are open to it.
   */
  fun podRoom(namespace: String, name: String): Resource<PodRoom?> =
    read("pod-room|$namespace|$name", SLOW_POLL) {
      val kube = kube()
      val (pod, open) = openTo(kube, namespace, name)
      val asked = PodRooms.toRead(pod, open).associateWith { NodeResources.asks(items(kube.raw(podsOn(it)))) }
      PodRooms.of(pod, open, asked)
    }

  /** The pods that hold the ports of its machine the pod [name] of [namespace] asks for ([HostPorts]); none when too many machines are open to it. */
  fun portHolders(namespace: String, name: String): Resource<List<Entry>> =
    read("port-holders|$namespace|$name", SLOW_POLL) {
      val kube = kube()
      val (pod, open) = openTo(kube, namespace, name)
      fun whole(raw: JsonObject) = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)
      val there = open.keys.takeIf { it.size <= DrainRoom.NODES }.orEmpty().flatMap { items(kube.raw(podsOn(it))) }
      withContext(Dispatchers.Default) { HostPorts.holders(whole(pod), there.map(::whole)) }
    }

  /** The pod [name] of [namespace], and what the machines it may run on have for their pods. */
  private suspend fun openTo(kube: KubeClient, namespace: String, name: String): Pair<JsonObject, Map<String, Map<String, Double>>> {
    val pod = kube.raw("/api/v1/namespaces/${ApiPath.segment(namespace)}/pods/${ApiPath.segment(name)}")
    val nodes = items(kube.raw("/api/v1/nodes"))
    val volumes = if (Drain.claims(pod)) runCatching { items(kube.raw("/api/v1/persistentvolumes")) }.getOrNull() else emptyList()
    return pod to withContext(Dispatchers.Default) { PodRooms.open(pod, nodes, volumes) }
  }

  private fun podsOn(node: String) = "/api/v1/pods?fieldSelector=spec.nodeName%3D${ApiPath.segment(node)}"

  private fun covers(target: ExecTarget) = shells.covers(ShellPlace(key, target))

  private fun opened(target: ExecTarget, confirmed: Confirmed) = shells.open(ShellPlace(key, target), confirmed)

  private val sessions = ExecSessions(gate, ::covers) { kube().exec }

  /**
   * Opens the shell window of [target] with [proof]: its shell runs commands until the window
   * ends. Refused on a read-only cluster before the proof is taken.
   */
  suspend fun unlockShell(target: ExecTarget, proof: Proof?) = gate.confirmed(proof) { opened(target, it) }

  /**
   * Opens a line-mode shell session in [target], each line run as `shell + line`. Its commands
   * skip the queue: a person waits on each one. Refused on a read-only cluster and outside the
   * shell window of [target].
   */
  fun exec(target: ExecTarget, shell: List<String>): ExecSession = sessions.open(target, shell)

  /** Opens [argv] in a terminal of its own in [target], outside the queue as well. Refused on a read-only cluster and outside the shell window of [target]. */
  suspend fun terminal(target: ExecTarget, argv: List<String>): TerminalSession = sessions.terminal(target, argv)

  /** Debug containers, for a shell next to a container whose image has none; adding one passes the same gate as [write] and opens its shell window. */
  val debug = DebugContainers(gate, ::opened) { kube().debug }

  /** Node shell pods, for a shell on a machine itself; creating one passes the same gate as [write] and opens its shell window. */
  val nodeShells = NodeShells(gate, ::opened) { kube().nodeShell }

  /** Port-forwards to pods of this cluster; starting one passes the same gate as [write], every connection made to it the read-only gate. */
  val forwards = ClusterForwards(key, gate, again = { ForwardReads.again(kube(), it) }) { kube().portForward }

  /** Holds each change to a Talos machine to the one its page names. */
  private val talosTarget = TalosTarget { talos().hostname(it) }

  /** Debug containers on Talos machines, for a shell where Kubernetes gives none; pulling passes the same gate as [write] and opens the machine's shell window, running needs it open. */
  val talosDebug = TalosDebugShells(gate, talosTarget, ::covers, ::opened, { talos().pullImage(it.node, it.image) }, { run, image -> talos().debug(run, image) }) { run -> machineChanged(run.node) }

  /** The machines followed after a change sent to them, so what shows them is read again until they settle. */
  private val talosFollows = TalosFollows(scope, { afterTalos(it) }, { talosNode(it) }, { nodeAt(it) })

  /**
   * A service restart, a reboot or etcd leadership handed over on a Talos machine; each passes
   * the same gate as [write], and the machine is followed once it took the call.
   */
  val talosWrites = TalosWrites(gate, talosTarget, { talos().send(it) }) { talosFollows.after(it) }

  /** The machines on their way back from a reboot sent from here ([TalosFollows.rebooting]). */
  val rebooting: StateFlow<Map<String, Long>>
    get() = talosFollows.rebooting

  /** How the machine of [op], which it just took, ends up: once it has settled, or is followed no longer. */
  suspend fun talosEnd(op: TalosOp): Followed? = talosFollows.end(op.node)

  /**
   * What may tell something else once [op] is done: the reads of its machine, etcd's when it
   * touches etcd, and for a reboot the fleet's links and the Kubernetes lists of its node.
   */
  private fun afterTalos(op: TalosOp): List<Resource<*>> =
    reads.matching { TalosAfter.touches(it, op) } + listOfNotNull(talosRoster.takeIf { TalosAfter.touchesEtcd(op) }) + if (op is TalosOp.Reboot) listOf(nodes, pods, nodeUsage) else emptyList()

  /** The Node of the machine at [address], read again now; null when no Node known has that address. */
  private suspend fun nodeAt(address: String?): Loaded<KubeNode>? {
    val name = nodes.last.value.value?.firstOrNull { address != null && it.address == address }?.metadata?.name ?: return null
    nodes.refresh(Priority.VISIBLE).await()
    val read = nodes.last.value
    return Loaded(value = read.value?.firstOrNull { it.metadata.name == name }, error = read.error)
  }

  /** What the machine at [node] runs changed: its reads are stale. */
  private fun machineChanged(node: String?) = reads.matching { TalosAfter.ofMachine(it, node) }.forEach { it.stale() }

  /**
   * etcd's members with what each reports of itself, asked of the machine at [node] and, when it
   * does not answer, of the endpoint: what the quorum guard of a reboot or a restart of etcd
   * counts. Read at once, ahead of the queue: a person waits on it before a change.
   */
  suspend fun etcdNow(node: String?): EtcdMembers =
    talosCall {
      val talos = talos()
      try {
        talos.etcdViews(node)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (node == null) throw e
        talos.etcdViews(null)
      }
    }

  /** The id of the etcd member the machine at [node] says it runs, or null when it does not say. */
  suspend fun etcdMemberId(node: String?): Long? =
    try {
      talosCall { talos().etcdMemberId(node) }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  /** The node shell pods Lookout created in this cluster and that are still there, running or not. */
  fun nodeShellPods(): Resource<List<NodeShellPod>> = read("nodeShellPods") { kube().nodeShell.list() }

  /** Whether the credentials in use may open a shell in [namespace], as the API server answers a SelfSubjectAccessReview. */
  fun mayExec(namespace: String): Resource<ExecAccess> = read("mayExec|$namespace", SLOW_POLL) { kube().exec.mayExec(namespace) }

  /** Whether the credentials in use may read any list of [namespace], asked now; true when the API server cannot be asked. */
  suspend fun mayRead(namespace: String): Boolean =
    try {
      call(Priority.USER) { it.access.mayRead(namespace) }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      true
    }

  /** What the credentials in use may do in [namespace], null for the objects without one ([Access.rules]). */
  fun rules(namespace: String?): Resource<NamespaceRules> = read("rules|${namespace.orEmpty()}", SLOW_POLL) { kube().access.rules(namespace) }

  /** [e], a failure of a read of this cluster made outside a [Resource], put in its kind as a [Resource] puts its own. */
  fun failure(e: Throwable): ReadFailure = scope.coroutineContext[ReadDiagnosis]?.of(e) ?: ReadFailure.of(e)

  /**
   * The phone found a network again: what failed on the way is read again at once, the events
   * are listened to again, and the API server is asked once with short waits, so a server that
   * still does not answer is told within seconds ([Reach]).
   */
  fun networkBack() = scope.networkBack(reach, active.value, { scope.coroutineContext[ResourceRegistry]?.retryFailed() }, { events.refresh(Priority.VISIBLE) }, ::askServer)

  /** When the API server was last asked ([askServer]). */
  @Volatile private var askedAt = 0L

  /**
   * Asks the API server whether it answers, on a fresh connection with short waits
   * ([KubeClient.probe]): a failure to connect is told by the client ([Reach.interceptor]), and
   * no answer in time on that fresh connection is told here.
   */
  private suspend fun askServer() {
    askedAt = System.currentTimeMillis()
    val since = reach.answers
    try {
      kube().probe()
    } catch (e: java.io.InterruptedIOException) {
      // An overloaded server slow on this ask while it answers others is no server gone.
      if (reach.answers != since) return
      // A read or call timeout of OkHttp; a cancelled ask tells nothing.
      if (currentCoroutineContext().isActive) reach.failed(failure(e))
    }
  }

  /** Drops the API server's client: the next call connects with the credentials stored by then. */
  suspend fun reconnect() = connecting.withLock { client = null }

  /** The credentials of the cluster or of its Talos API are new: what the old ones failed is read again, not at its next poll. */
  fun retryRefused() = scope.coroutineContext[ResourceRegistry]?.retryRefused()

  /**
   * The kubeconfig was imported again: connects anew, and reads again what the old credentials
   * failed and what they may have read in part, each list narrowed by [access], and what tells
   * whether the cluster answers.
   */
  suspend fun credentialsChanged() {
    reconnect()
    retryRefused()
    listOf(access, version, nodes, pods, metadata, jobRuns, pendingClaims, shortWorkloads, volumeUse).forEach { it.stale() }
  }

  /**
   * The talosconfig or the pairing changed: reads again what the one before failed. When the
   * machines read so far are of another Talos cluster, told by its CA, what they said is forgotten.
   */
  suspend fun talosChanged() {
    val read = connecting.withLock { talosClient?.first }
    if (read != null && read.caPem != runCatching { talosContext() }.getOrNull()?.caPem) {
      talosRoster.clear()
      talosCatalog.clear()
      reads.forget { it.startsWith("talos|") || it == "etcd" }
    }
    retryRefused()
  }

  /** Forgets everything read for this cluster, in memory: every read, the events, the connection. Screens read again. */
  suspend fun clearCache() {
    reconnect()
    events.clear()
    helm.history.clear()
    schemas.clear()
    skeletons.clear()
    openApi.clear()
    forgetHeld()
    lokiForm.clear()
    scope.coroutineContext[ResourceRegistry]?.clearAll()
    _generation.update { it + 1 }
  }

  private val _generation = MutableStateFlow(0)

  /**
   * Counts [clearCache]s: what a screen holds of its own (Now's state, an object's page, a live
   * log) was read before the last one, maybe as another identity (Act as), and is read anew.
   */
  val generation: StateFlow<Int> = _generation

  override suspend fun talos(): TalosClient {
    val context = talosContext() ?: refuse(txt(R.string.error_no_talosconfig))
    return connecting.withLock { talosClient?.takeIf { it.first == context }?.second ?: makeTalos(context).also { talosClient = context to it } }
  }

  /** Whether a talosconfig is paired with the cluster. */
  suspend fun hasTalos(): Boolean = talosContext() != null

  /** [hasTalos] as it changes, for what stays on screen while a talosconfig is imported or removed. */
  val talosPaired: Flow<Boolean> = talosChanges.map { hasTalos() }.distinctUntilChanged()

  /**
   * What the credentials in use may list: everything, or some namespaces only, with or without
   * the nodes. The lists below are narrowed the same way (`KubeClient.access`): one a cluster
   * refuses as a whole is read in each namespace the credentials may read, and fails as refused
   * ([casa.nerds.lookout.kube.ListRefusedException], [FailureKind.FORBIDDEN]) when there is none.
   */
  val access: Resource<AccessView> = Resource(scope, queue, poll = SLOW_POLL) { kube().access.view() }

  /**
   * Reads again what depends on the namespaces read under limited access, after the person
   * changed them.
   */
  suspend fun namespacesChanged() {
    val _ = runCatching { refresh(access, pods, metadata, jobRuns, pendingClaims, shortWorkloads, volumeUse) }
    val _ = runCatching { events.refresh() }
  }

  /** The nodes; refused ([FailureKind.FORBIDDEN]) when the credentials may not list them. */
  val nodes: Resource<List<KubeNode>> = Resource(scope, queue, saved = heldLists?.nodes?.savedFor(key)) { kube().let { kube -> kube.access.list(Listed.NODES) { kube.listNodes().items } } }

  /** Every pod the credentials may read as a table line: light enough to read whole on a slow link, less often when there are thousands ([ListPoll]). */
  val pods: Resource<List<PodSummary>> = Resource(scope, queue, saved = heldLists?.pods?.savedFor(key), pollOf = { podsPoll() }) { kube().let { kube -> kube.access.list(Listed.PODS) { kube.podLines(it) } } }

  /**
   * The Deployments, StatefulSets, DaemonSets and ReplicaSets of their own short of available
   * pods, or of pods of their last template, from their Table lines, for Now to find those with
   * no pod to blame. A Deployment says why in its conditions, read whole for at most
   * [Attention.DETAILED] of them, those with a pod to blame last. A shortfall
   * counts only past minutes, so the lines are read less often than the pods.
   */
  val shortWorkloads: Resource<List<ReplicaCount>> =
    Resource(scope, queue, poll = WORKLOAD_POLL) {
      val kube = kube()
      // A kind the credentials may not list has nothing to add; the others still count.
      val counts =
        coroutineScope {
            Replicas.PLURALS.map { (kind, plural) ->
              async {
                try {
                  kube.access.list(Listed("apps", plural)) { kube.replicaCounts(kind, it) }
                } catch (_: ListRefusedException) {
                  emptyList()
                }
              }
            }.awaitAll()
          }
          .flatten()
          .filter { it.wants }
      val (deployments, others) = counts.partition { it.workload.kind == "Deployment" }
      val blamed = if (deployments.size > Attention.DETAILED) withContext(Dispatchers.Default) { Attention.blamed(pods.last.value.value.orEmpty().map { it.asPod() }) } else emptySet()
      val read =
        coroutineScope {
          deployments.sortedBy { it.workload in blamed }.take(Attention.DETAILED).map { c -> async { c.copy(conditions = runCatching { kube.workloadConditions(c.workload.kind, c.workload.namespace, c.workload.name) }.getOrDefault(emptyList())) } }.awaitAll()
        }
      read + others
    }

  /** Which CronJob started each Job, so Now shows a CronJob's failed runs as one item, and which Jobs are over, whose failed pods are no trouble. */
  val jobRuns: Resource<JobHistory> =
    Resource(scope, queue) { kube().let { kube -> kube.access.perScope(Listed.JOBS) { kube.jobRuns(it) }.values.fold(JobHistory()) { all, some -> all + some } } }

  /** The CronJobs as their list tells them, for the runs Now tells ahead. Schedules change seldom, so they are read seldom. */
  val cronJobs: Resource<List<JsonObject>> =
    Resource(scope, queue, poll = SLOW_POLL) {
      kube().let { kube -> kube.access.list(Listed("batch", "cronjobs")) { namespace -> items(kube.raw(KubeClient.collection("/apis/batch/v1", "cronjobs", namespace) + "?resourceVersion=0")) } }
    }

  val events = EventsFeed(scope, queue, key, eventSnapshots, client = ::kube)

  private fun podsPoll(): Long = ListPoll.of(pods.last.value.value?.size, ListPoll.PODS)

  /** What each integration module tells. A module may make a list of each kind it finds, so most are read seldom. */
  val moduleTrouble: Map<IntegrationKind, Resource<ModuleRead>> = IntegrationModules.all.associate { it.kind to troubleOf(it) }

  private fun pollOf(pace: ReadPace): Long =
    when (pace) {
      ReadPace.PODS -> Resource.POLL
      ReadPace.WORKLOADS -> WORKLOAD_POLL
      ReadPace.SLOW -> SLOW_POLL
    }

  /** What a module may take from this connection, as it stands when asked. */
  private val held =
    object : SharedLists {
      override val pods
        get() = this@ClusterData.pods.state.value.value

      override val nodes
        get() = this@ClusterData.nodes.state.value.value

      override suspend fun found() = integrations.of(key, kube()).found

      override suspend fun active(kind: IntegrationKind) = integrations.of(key, kube()).active(kind)
    }

  private fun <R> troubleOf(module: IntegrationModule<R>): Resource<ModuleRead> {
    val told = AtomicReference(emptyList<AttentionItem.OfModule>())
    val pace = pollOf(module.pace)
    lateinit var resource: Resource<ModuleRead>
    resource =
      Resource(scope, queue, pollOf = { resource.last.value.value?.let { module.every(it.of(module)) } ?: pace }) {
        val read = module.read(kube(), ::versionOf, held)
        withContext(Dispatchers.Default) { ModuleRead.of(module, read, Instant.now(), told.get()).also { told.set(it.trouble) } }
      }
    return resource
  }

  private val watching =
    object : LiveObjects {
      override suspend fun versionOf(group: String, kind: String) = this@ClusterData.versionOf(group, kind)

      override fun watch(type: ResourceType, namespace: String, name: String) = workloadWatch(type, namespace, name)
    }

  /** The same, with what a module follows live ([IntegrationModule.live]) kept current while a screen collects it. */
  val moduleLive: Map<IntegrationKind, StateFlow<Loaded<ModuleRead>>> = IntegrationModules.all.associate { it.kind to liveOf(it) }

  private fun <R> liveOf(module: IntegrationModule<R>): StateFlow<Loaded<ModuleRead>> {
    val resource = moduleTrouble.getValue(module.kind)
    val live = module.live(resource.state.map { l -> l.holding(l.value?.of(module)) }, watching) { resource.stale() } ?: return resource.state
    return flow {
        var of: R? = null
        var told: ModuleRead? = null
        // Worked out again only when what it is worked out from changed: a read that starts or fails tells nothing new.
        live.collect { l ->
          val read = l.value
          if (read !== of) {
            of = read
            told = read?.let { ModuleRead.of(module, it, Instant.now()) }
          }
          emit(l.holding(told))
        }
      }
      .flowOn(Dispatchers.Default)
      .stateIn(scope, whileShown(resource.last), Loaded())
  }

  /** How this read went, with [value] for what it read. */
  private fun <T> Loaded<*>.holding(value: T?): Loaded<T> = Loaded(value, fetchedAt, error, refreshing, live, held)

  /**
   * The admission webhooks and policies of the cluster and how the Services of the webhooks
   * answer, for an object's page to say which ones its writes go through. A webhook that fails
   * closed loses its endpoints in a rollout or an outage, so the endpoints are read as often as
   * the workloads.
   */
  val admission: Resource<AdmissionRead> = Resource(scope, queue, poll = WORKLOAD_POLL) { AdmissionReads.read(kube(), ::versionOf) }

  /** What each list Now watches tells. */
  val watches: Map<ClusterWatch, Resource<List<AttentionItem>>> = ClusterWatch.entries.associateWith(::watched)

  private fun watched(watch: ClusterWatch): Resource<List<AttentionItem>> {
    lateinit var resource: Resource<List<AttentionItem>>
    resource = Resource(scope, queue, poll = pollOf(watch.pace)) { watch.read(kube(), ClusterWatch.Beside(resource.last.value.value.orEmpty(), ::kindsServed)) }
    return resource
  }

  /** The read Now makes of each integration it follows: Now reads those in use, and the cluster page names those the credentials refused. */
  val integrationReads: Map<IntegrationKind, Resource<*>> by lazy {
    IntegrationModules.all.flatMap { m -> m.kinds.map { it to moduleTrouble.getValue(m.kind) } }.toMap()
  }

  /** The integrations of [inUse] whose read the credentials refused, as far as this connection read them; no read is made for it. */
  fun refusedIntegrations(inUse: Set<IntegrationKind>): Flow<List<IntegrationKind>> {
    val followed = integrationReads.filterKeys { it in inUse }.toList()
    if (followed.isEmpty()) return flowOf(emptyList())
    return combine(followed.map { (kind, read) -> read.last.map { kind.takeIf { _ -> it.refused } } }) { it.filterNotNull() }
  }

  /** What the Helm releases store; a payload is dropped once no page shows it. */
  val helm = HelmPayloads(key, queue, helmSnapshots, { kube() }) { payload, fetch -> read(UNKEPT + payload, SLOW_POLL) { fetch() } }

  private fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

  /** The PersistentVolumeClaims in trouble: see [ClaimReads.trouble]. */
  val pendingClaims: Resource<List<AttentionItem>> =
    Resource(scope, queue) { withContext(Dispatchers.Default) { ClaimReads.trouble(kube()) } }

  /** The disks of the machines as [volumeUse] or [machineUse] read them last, each with since when it is nearly full. */
  private val disksRead = MutableStateFlow<Map<String, NodeDisks>>(emptyMap())

  /**
   * How full the volumes of the bound claims are, from each kubelet's `stats/summary` through
   * the API server (`nodes/proxy`, get): what Now and a claim's page show of a fill, with a
   * metrics store or without. The same answers tell how full the disks of the machines are. It
   * costs a call per ready node, so it is read seldom. What no kubelet told of a claim is asked of
   * the metrics store in one query. What each pod waits for ([VolumeUse.waits])
   * and when each machine started ([VolumeUse.starts]) are in them too.
   */
  val volumeUse: Resource<VolumeUse> =
    Resource(scope, queue, poll = SLOW_POLL, everyMachine = true) {
      val kube = kube()
      // Claims the credentials may not list are told as refused, in gray on a claim's page, not as a failed read.
      val claims: List<Claim>? =
        try {
          kube.access.list(Listed.CLAIMS) { namespace -> kube.get(KubeClient.collection("/api/v1", "persistentvolumeclaims", namespace) + "?resourceVersion=0", ClaimList.serializer()).items }
        } catch (_: ListRefusedException) {
          null
        }
      val bound = claims.orEmpty().filter { it.status.phase == "Bound" }
      // Without the nodes no kubelet can be asked: told as refused, as the claim's page says.
      val nodes =
        try {
          kube.access.list(Listed.NODES) { kube.listNodes().items }
        } catch (_: ListRefusedException) {
          emptyList()
        }
      val ready = nodes.filter { it.isReady }.map { it.metadata.name }.sorted()
      val read = if (nodes.isNotEmpty() && ready.isEmpty()) VolumeUse(unread = nodes.map { it.metadata.name }.sorted()) else VolumeStats.read(kube, ready, bound)
      val pressed = nodes.filter { NodeDisks.PRESSURE in it.pressures }.mapTo(HashSet()) { it.metadata.name }
      val disks = disksRead.updateAndGet { NodeDisks.since(read.disks, it, Instant.now()) }.mapValues { (node, those) -> those.copy(pressed = node in pressed) }
      if (claims == null) return@Resource VolumeUse(refused = true, disks = disks, waits = read.waits, starts = read.starts)
      if (bound.isEmpty()) return@Resource VolumeUse(disks = disks, waits = read.waits, starts = read.starts)
      val told = read.copy(disks = disks)
      VolumeStats.completed(told, bound) {
        ownStore(kube)?.let { StoredVolumes(it.kind.title, Prom(kube, it).range(Prom.VOLUMES, java.time.Duration.ofMinutes(5), points = 5)) }
      }
    }

  /** The metrics store in use when its answers are of this cluster alone, waited for while the clusters it holds are being read. */
  private suspend fun ownStore(kube: KubeClient): Integration? {
    val found = integrations.of(key, kube)
    if (found.metricsStore() == null) return null
    found.ownStore()?.let { return it }
    withTimeoutOrNull(STORE_TOLD) { integrations.storeClusters.first { it != null } }
    return integrations.of(key, kube).ownStore()
  }

  /** The alerts that fired within the last day and are over, as the metrics store in use remembers them; none without one of this cluster alone. The pages of the alerts read it. */
  val endedAlerts: Resource<List<AmAlert>> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val kube = kube()
      ownStore(kube)?.let { EndedAlerts.read(Prom(kube, it)) }.orEmpty()
    }

  private val unsent = AlertDelivery.Doubts()

  /**
   * What the rule engines found say of their alerting rules, vmalert, Mimir's ruler and
   * Prometheus: one item when rules fail to evaluate or an engine in use does not answer, or when
   * what they fire does not arrive ([AlertDelivery]), null when all is well or none is found. An
   * engine that is switched off only counts when it answers.
   */
  val alertRules: Resource<AttentionItem.AlertRules?> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val kube = kube()
      val inUse = integrations.of(key, kube)
      val asked = inUse.ruleEngines().map { it to runCatching { rulesOf(kube, it) } }
      asked.forEach { (_, said) -> (said.exceptionOrNull() as? CancellationException)?.let { throw it } }
      val items = asked.mapNotNull { (engine, said) -> said.getOrNull()?.first?.takeIf { it.total > 0 || inUse.isEnabled(engine) } }
      // An engine that could not be read is told when no other one has anything to say.
      if (items.isEmpty()) asked.firstOrNull { (engine, said) -> said.isFailure && inUse.isEnabled(engine) }?.second?.exceptionOrNull()?.let { throw it }
      val rules = Attention.alertRules(items)
      if (rules?.blind == true) return@Resource rules
      val fired = asked.mapNotNull { (engine, said) -> said.getOrNull()?.second?.takeIf { inUse.isEnabled(engine) }?.let { engine to it } }.toMap()
      val now = Instant.now()
      unsent.told(AlertDelivery.check(kube, inUse, fired, now), now) ?: rules
    }

  /** What [engine] says of its alerting rules, null when all evaluate, and what they fire. */
  private suspend fun rulesOf(kube: KubeClient, engine: Integration): Pair<AttentionItem.AlertRules?, EngineFires> {
    val nothing = EngineFires(engine.kind.title, emptyList())
    val groups =
      try {
        AlertRules.groups(kube, engine)
      } catch (e: KubeApiException) {
        // A Mimir reached at its query frontend has no ruler behind that Service.
        if (e.code == 404 && engine.kind == IntegrationKind.MIMIR) return null to nothing
        // The proxy answers 502 to 504 when nothing behind the service takes the call.
        if (e.code in 502..504) return AttentionItem.AlertRules(engine.kind.title, 0, 0, e.message) to nothing else throw e
      }
    return withContext(Dispatchers.Default) { Attention.alertRules(engine.kind.title, groups) to AlertDelivery.firing(engine.kind, groups, Instant.now()) }
  }

  /** The silences of the alerts, and their writes. */
  val silences = AlertSilences(scope, queue, gate, { kube() }) { integrations.of(key, it) }

  /** Looks for the integrations of this cluster again; fails unless it is the one in use. */
  suspend fun discover(priority: Priority): List<Integration> = call(priority) { integrations.discover(key, it) }

  /** What is wrong with the answer of a [service] a person names, before it is kept; null when it answers as its kind does. */
  suspend fun check(service: GivenService): Txt? = call(Priority.USER) { GivenCheck.of(it, integrations.asked(service), Instant.now()) }

  /** The log store in use, VictoriaLogs before Loki; null when none is found or all are turned off. */
  suspend fun logStore(): Integration? =
    call(Priority.USER) { kube -> integrations.of(key, kube).active(IntegrationKind.VICTORIA_LOGS, IntegrationKind.LOKI) }

  private val lokiForm = LokiFormKept()

  /**
   * Up to [limit] lines of [subject] written in [start, before), the newest first, from the log
   * store in use. A person scrolls for them, so the read goes ahead of the background ones.
   */
  suspend fun logHistory(subject: LogSubject, start: Instant, before: Instant, limit: Int = LogPaging.PAGE): List<StoredLine> =
    call(Priority.USER) { kube ->
      val store = integrations.of(key, kube).active(IntegrationKind.VICTORIA_LOGS, IntegrationKind.LOKI) ?: refuse(txt(R.string.error_no_log_store))
      LogStore(kube, store, lokiForm).page(subject, start, before, limit)
    }

  /**
   * What each machine uses now, from the metrics store in use (VictoriaMetrics, Prometheus,
   * Mimir) so it agrees with the charts of the Metrics tab: the root cgroup of every node in one
   * query for CPU and one for memory. metrics-server (one light call) is asked at the same time:
   * its numbers show while the store's queries run, and stand for what the store did not answer
   * (no store, a failed query, a node of [nodes] it left out). See [NodeUsageParse.progressive].
   */
  val nodeUsage: Resource<NodeUsages> = Resource(scope, queue) { readNodeUsage() }

  private suspend fun readNodeUsage(): NodeUsages {
    val kube = kube()
    return NodeUsageParse.progressive(
      shown = nodeUsage.last.value.value,
      nodes = { nodes.last.value.value?.map { it.metadata.name } },
      show = nodeUsage::early,
      store = {
        integrations.of(key, kube).metricsStore()?.let { store ->
          val prom = Prom(kube, store)
          val window = java.time.Duration.ofMinutes(5)
          coroutineScope {
            val cpu = async { prom.range(NodeUsageParse.Queries.CPU, window, points = 5) }
            val memory = async { prom.range(NodeUsageParse.Queries.MEMORY, window, points = 5) }
            // What the Machines row warns of; a store without node-exporter answers nothing, and that is no failure.
            suspend fun optional(query: String): List<Series> =
              try {
                prom.range(query, window, points = 5)
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                emptyList()
              }
            val pressure = async { optional(Prom.NodeExporter.MEMORY_PRESSURE_BY_NODE) }
            val fullest = async { optional(Prom.NodeExporter.FULLEST_BY_NODE) }
            StoredUsage(store.kind.title, NodeUsageParse.fromSeries(cpu.await(), memory.await(), pressure.await(), fullest.await()))
          }
        }
      },
      server = {
        try {
          NodeUsageParse.fromMetricsServer(kube.get("/apis/metrics.k8s.io/v1beta1/nodes", NodeMetricsList.serializer()))
        } catch (e: KubeApiException) {
          // 404 without the metrics API, 503 with its APIService down: metrics-server is not served.
          if (e.code != 404 && e.code != 503) throw e
          null
        }
      },
    )
  }

  /**
   * Names, labels and owners of every searchable kind but pods, which come from [pods], and of
   * the ReplicaSets, which Search follows from a Deployment to its pods (`of:`). Under limited
   * access a kind is read in the namespaces the credentials may read, and one without
   * namespaces they may not list is left out.
   */
  val metadata: Resource<MetadataIndex> =
    Resource(scope, queue, poll = SLOW_POLL, saved = heldLists?.metadata?.savedFor(key)) {
      val kube = kube()
      val kinds = ResourceTypes.searchable.filter { it.kind != "Pod" } + listOfNotNull(ResourceTypes.forKind("ReplicaSet")) + ResourceTypes.integrationSearchable
      // Null for a kind the cluster does not serve (no HTTPRoute, say).
      suspend fun list(type: ResourceType, discovered: Deferred<Result<ApiCatalog>>): List<IndexedObject>? {
        // A built-in kind of an integration (HTTPRoute, the kinds of Velero) is read at the version Lookout knows that the cluster serves.
        val served = if (KnownVersions.of(type.group, type.kind) == null) type else type.copy(version = discovered.await().getOrThrow().version(type.group, type.kind) ?: return null)
        return kube.access.list(Listed(served)) { kube.listMetadata(served, it) }
      }
      fun index(results: List<Result<List<IndexedObject>?>>): MetadataIndex {
        val read = kinds.zip(results).filterNot { (_, result) -> result.isSuccess && result.getOrNull() == null }
        return metadataIndex(read.map { it.first.kind }, read.map { (_, result) -> result.map { it.orEmpty() } }) { it is ListRefusedException || failure(it).kind == FailureKind.FORBIDDEN }
      }
      // The first index opens on what answered; a later one waits for all, over the one before it.
      val first = metadata.state.value.value == null
      // A list cut on the way (the phone changed networks) is asked once more: the index would do without it until its next poll.
      val results =
        coroutineScope {
          // Asked once for all the kinds that wait for it, however it ends.
          val discovered = async { runCatching { servedKinds.get() } }
          readTogether(kinds.map { type -> suspend { list(type, discovered) } }, INDEX_PATIENCE, clock = { System.nanoTime() / 1_000_000 }, again = { failure(it).kind.cutsOff }) { soFar ->
            if (first && soFar.any { !it.getOrNull().isNullOrEmpty() }) metadata.early(index(soFar))
          }
        }
      // Without a network the lists that did answer are not the index: it is read again when the network is back.
      results.firstNotNullOfOrNull { read -> read.exceptionOrNull()?.takeIf { failure(it).kind == FailureKind.OFFLINE } }?.let { throw it }
      index(results)
    }

  /** Every kind the cluster serves, CRDs included; it changes rarely, so it is read seldom. */
  val catalog: Resource<ApiCatalog> = Resource(scope, queue, poll = CATALOG_POLL) { ApiCatalog(kube().discoverKinds()) }

  /** [catalog] for [versionOf], which a read asks in its turn: no older than its poll, whether a screen shows it or not (the reads of the widget have none). */
  private val servedKinds = SharedRead(catalog, CATALOG_POLL) { ApiCatalog(kube().discoverKinds()) }

  /** The kinds the cluster serves, for what the delete of a namespace takes and the kinds Now reads by themselves. */
  internal suspend fun kindsServed(): ApiCatalog = servedKinds.get()

  override suspend fun versionOf(group: String, kind: String): String? = servedKinds.find("$group/$kind") { it.version(group, kind) }

  private val schemas = ConcurrentHashMap<String, List<SchemaField>>()

  /**
   * The plain fields of `spec` of the kind [type], for the form that edits one: from the OpenAPI
   * document the API server publishes for its group, which anyone signed in may read, or from
   * its CustomResourceDefinition where that document is not served. Read when a form asks and
   * kept: a schema changes with an upgrade of what defines it.
   */
  suspend fun schemaFields(type: ResourceType): List<SchemaField> =
    schemas.getOrPut("${type.group}/${type.version}/${type.kind}") {
      call(Priority.USER) { kube ->
        try {
          SchemaFields.fromOpenApi(kube.raw(SchemaFields.openApiPath(type.group, type.version)), type.group, type.version, type.kind)
        } catch (e: KubeApiException) {
          SchemaFields.fromCrd(kube.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions/${type.plural}.${type.group}"), type.version)
        }
      }
    }

  private val skeletons = ConcurrentHashMap<String, SchemaSkeleton.Node.Fields>()

  /**
   * The fields a new object of [type] starts with ([SchemaSkeleton]), from the same documents as
   * [schemaFields]: read when a creation of that kind starts, built off the main thread, and
   * kept. The document of a group is read whole (1.6 MB for the core group, sent uncompressed),
   * then dropped. Null when neither document describes the kind; a read that fails throws.
   */
  suspend fun skeleton(type: ResourceType): SchemaSkeleton.Node.Fields? {
    val key = "${type.group}/${type.version}/${type.kind}"
    skeletons[key]?.let { return it }
    val built =
      call(Priority.USER) { kube ->
        val doc =
          try {
            kube.raw(SchemaFields.openApiPath(type.group, type.version))
          } catch (e: KubeApiException) {
            null
          }
        doc?.let { withContext(Dispatchers.Default) { SchemaSkeleton.fromOpenApi(it, type.group, type.version, type.kind) } }
          ?: type.group.takeIf { it.isNotEmpty() }?.let {
            val crd = kube.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions/${type.plural}.${type.group}")
            withContext(Dispatchers.Default) { SchemaSkeleton.fromCrd(crd, type.version) }
          }
      }
    built?.let { skeletons[key] = it }
    return built
  }

  /**
   * The schema of [kind] of [group] at [version], for the page that explains it: from its
   * CustomResourceDefinition (named by [plural]) for a custom kind, else, or when the definition
   * cannot be read, from the OpenAPI document of its group and version, of which only the
   * schemas the kind reaches are parsed and kept ([OpenApiIndex]), shared a few minutes with the
   * other kinds of that group and version ([OpenApiIndexes]). Null when neither describes
   * it. Read when the page opens, again at most every [CATALOG_POLL] while it shows, and kept on
   * the device ([SchemaShelf]), so the page opens on it offline.
   */
  fun kindSchema(group: String, version: String, kind: String, plural: String?): Resource<KindSchema?> {
    val key = SchemaShelf.key(group, version, kind)
    return reads.get("schema|$key") {
      Resource(scope, queue, poll = CATALOG_POLL, saved = heldLists?.schemas?.savedSchema(this.key, key)) {
        val kube = kube()
        val definition =
          plural?.takeIf { group.isNotEmpty() && ResourceTypes.forKind(kind)?.group != group }?.let {
            try {
              kube.raw("/apis/${Deletes.CRD_GROUP}/v1/customresourcedefinitions/$it.$group")
            } catch (e: KubeApiException) {
              null
            }
          }
        definition?.let { crd -> withContext(Dispatchers.Default) { KindSchemas.fromCrd(crd).firstOrNull { it.name == version }?.schema } }
          ?: openApi.of(SchemaFields.openApiPath(group, version)) { kube.text(it) }?.let { withContext(Dispatchers.Default) { KindSchemas.fromOpenApi(it, group, version, kind) } }
      }
    }
  }

  /** The OpenAPI documents [kindSchema] reads, shared by the kinds of a group and version for a few minutes. */
  private val openApi = OpenApiIndexes(scope)

  /** Where the shelf of schemas kept on the device stands, taken before a definition is read and passed with it to [holdCrdSchemas]. */
  fun schemaEpoch(): Int = heldLists?.schemas?.epoch(key) ?: 0

  /**
   * Keeps the schemas of the served [versions] of [kind] of [group], read from its
   * CustomResourceDefinition at [readAt] (its page's Schema tab), where [kindSchema] keeps its
   * own: the page that explains the kind opens on them offline. Nothing is kept when the shelf
   * was forgotten after [epoch] ([schemaEpoch] before that read): a cleared cache or an Act as
   * change since.
   */
  suspend fun holdCrdSchemas(group: String, kind: String, versions: List<SchemaVersion>, readAt: Long, epoch: Int) {
    heldLists?.schemas?.holdVersions(key, group, kind, versions, readAt, epoch)
  }

  /** The group and version of each schema of [kind] kept on the device, of [group] when given, read last first: what the page that explains it offers offline. */
  suspend fun heldSchemaVersions(group: String?, kind: String): List<Pair<String, String>> =
    heldLists?.schemas?.read(key)?.versions(group, kind).orEmpty()

  /**
   * The kinds of network policy this cluster serves in a version Lookout reads. Calico's API
   * server serves its policies under projectcalico.org; without it, they are read from its
   * CRDs, never both. A kind that cannot be looked up is left out, or fails it all when the caller must be [certain].
   */
  suspend fun policyTypes(certain: Boolean = false): List<ResourceType> {
    val found =
      NetworkPolicies.POD_KINDS.mapNotNull { (group, kind) ->
        try {
          versionOf(group, kind)?.let { version -> kindOf(kind, group)?.takeIf { it.type.group == group }?.type?.copy(version = version) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          if (certain) throw e else null
        }
      }
    val api = found.any { it.group == NetworkPolicies.CALICO }
    return found.filter { !(api && it.group == NetworkPolicies.CALICO_CRD) }
  }

  /** What the network policies make of the traffic between the apps [a] and [b] ([PathReads]). */
  suspend fun policyPath(a: PathApp, b: PathApp): PathReport = underPolicies { kube, types, admin -> PathReads.read(kube, types, admin, a, b) }

  /** The same, from [app] to an address outside the cluster. */
  suspend fun policyPath(app: PathApp, to: Outside): PathReport = underPolicies { kube, types, admin -> PathReads.read(kube, types, admin, app, to, ::versionOf) }

  private suspend fun underPolicies(read: suspend (KubeClient, List<ResourceType>, List<ResourceType>) -> PathReport): PathReport {
    val types = policyTypes(certain = true)
    val admin = NetworkPolicies.ADMIN_KINDS.mapNotNull { kind -> kindOf(kind, NetworkPolicies.ADMIN)?.type }
    return call(Priority.USER) { kube -> read(kube, types, admin) }
  }

  /** The kind an object page or a search asks for: from the catalog, read first if needed. */
  suspend fun kindOf(kind: String, group: String?): ApiKind? {
    // A built-in kind of an integration (HTTPRoute) is served at versions only the catalog knows.
    ResourceTypes.forKind(kind)?.takeIf { (group == null || it.group == group) && KnownVersions.of(it.group, it.kind) == null }?.let { return ApiKind(it, kind.lowercase(), emptyList()) }
    // A catalog that could not be read is that failure (offline, say), not a kind the cluster does not serve.
    val known = catalog.state.value.value ?: run {
      catalog.refresh(Priority.USER).await()
      catalog.state.value.let { it.value ?: it.error?.let { failure -> throw ReadFailedException(failure) } }
    }
    // A link may name a kind as kubectl takes it: plural, singular or short name, any case.
    fun served(by: ApiCatalog): ApiKind? = by.find(kind, group) ?: by.resolve(kind, group)
    // One the catalog does not hold may have been installed since it was read.
    return known?.let(::served) ?: servedKinds.find("$group/$kind", ::served)
  }

  /**
   * The Services of [namespace] by their selector, for the pages of pods and workloads to link
   * those in front of them: one light read shared by every page of the namespace.
   */
  fun serviceSelectors(namespace: String): Resource<List<ServiceSelector>> = read("services|$namespace", SLOW_POLL) { kube().serviceSelectors(namespace) }

  /** The ports the Service [name] of [namespace] listens on, read while a form offers them. */
  fun servicePorts(namespace: String, name: String): Resource<List<NamedPort>> = read("service-ports|$namespace|$name", SLOW_POLL) { FormNames.portsOf(kube().raw(ResourceTypes.forKind("Service")!!.path(namespace, name))) }

  /** What each pod of [namespace] reads (ConfigMaps, Secrets, claims), by pod, read while a `uses:` search shows it. */
  fun podRefs(namespace: String): Resource<Map<String, List<Ref>>> = read("pod-refs|$namespace") { TemplateRefs.byPod(kube().raw("/api/v1/namespaces/$namespace/pods"), namespace) }

  /** The Ingresses and routes with their hosts, the workloads with their images, or the pods with theirs, read while a search names one ([Carriers], [ImagePods]). */
  fun carriers(what: Carried): Resource<CarriedList> = read("carriers|$what", WORKLOAD_POLL) { if (what == Carried.POD_IMAGE) podImages(kube()) else CarriedList(Carriers.read(what, kube(), ::versionOf)) }

  private val imagesOfPods = ConcurrentHashMap<String, List<String>>()

  /** Nothing where the credentials may not list pods: the workloads answer alone. */
  private suspend fun podImages(kube: KubeClient): CarriedList {
    val lines =
      pods.state.value.value
        ?: try {
          kube.access.list(Listed.PODS) { kube.podLines(it) }
        } catch (_: ListRefusedException) {
          return CarriedList(emptyList())
        }
    val workloads = metadata.state.value.value?.objects?.mapTo(HashSet()) { WorkloadRef(it.kind, it.namespace.orEmpty(), it.name) }
    return withContext(Dispatchers.Default) { ImagePods.read(kube, lines, imagesOfPods) { workloads == null || it in workloads } }
  }

  /** Which of the [pins] are gone ([PinReads.gone]), read while Now shows them. */
  fun gonePins(pins: Set<ObjectKey>): Resource<Set<ObjectKey>> =
    read("pins-gone|" + pins.map { it.toString() }.sorted().joinToString("|"), WORKLOAD_POLL) { PinReads.gone(kube(), pins) { servedKinds.get() } }

  /** Names and labels of every object of a custom [kind], read while a search shows it. */
  fun objectsOf(kind: ApiKind): Resource<List<IndexedObject>> = read("objects|${kind.fullName}") { kube().let { kube -> kube.access.list(Listed(kind.type)) { kube.listMetadata(kind.type, it) } } }

  /**
   * Every object of the kind [type] (a custom one, most often), each with its health, worst first, for the Instances
   * tab of its definition and the page of the kind: read a page at a time while one of them
   * shows it, never in the background, and per namespace under credentials that may not list
   * the whole cluster.
   */
  fun instances(type: ResourceType): Resource<InstanceList> =
    read("instances|${type.group}/${type.version}/${type.plural}", WORKLOAD_POLL) {
      val kube = kube()
      val prefix = apiPrefix(type)
      val budget = java.util.concurrent.atomic.AtomicInteger(CustomKinds.CAP)
      val now = Instant.now()
      val each = kube.access.list(Listed(type)) { ns -> listOf(CustomKinds.readPages(KubeClient.collection(prefix, type.plural, ns), budget = budget, page = { DesignedObjects.page(type, it, now) }) { kube.raw(it) }) }
      InstanceList.join(each).let { it.copy(rows = CustomKinds.sorted(it.rows)) }
    }

  /** How many objects of the kind [type] the cluster holds, from a list of one: the count of the Instances tab, read while the page of its definition shows. */
  fun instanceCount(type: ResourceType): Resource<Int?> =
    read("instance-count|${type.group}/${type.version}/${type.plural}", SLOW_POLL) {
      val kube = kube()
      // Per namespace under credentials that may not list the whole cluster; one that does not say leaves the count unknown.
      val each = kube.access.list(Listed(type)) { ns -> listOf(CustomKinds.count(kube.raw(KubeClient.collection(apiPrefix(type), type.plural, ns) + "?limit=1"))) }
      if (each.any { it == null }) null else each.sumOf { it ?: 0 }
    }

  private fun apiPrefix(type: ResourceType) = if (type.group.isEmpty()) "/api/${type.version}" else "/apis/${type.group}/${type.version}"

  /** Every resource type the machines define, asked of the endpoint; it changes with Talos upgrades. */
  val talosCatalog: Resource<TalosCatalog> = Resource(scope, queue, poll = CATALOG_POLL) { readTalosCatalog() }

  private suspend fun readTalosCatalog(): TalosCatalog =
    talosCall { TalosCatalog.of(talos().list(TalosCatalog.DEFINITIONS_NAMESPACE, TalosCatalog.DEFINITIONS_TYPE, null)) }

  /** Every resource read of the machines passes [TalosGate] here, against the catalog, at each read. */
  private val talosReads = TalosReads({ talosCatalog.state.value.value ?: readTalosCatalog() }, ::talos, demo)

  /**
   * Every resource of [type] on [node], read while a screen shows it. The type is checked
   * against the catalog at each read, so only what [TalosGate] admits is ever asked for, and
   * never a type that holds secrets: this read is kept.
   */
  fun talosResources(node: String?, type: TalosType): Resource<List<CosiResource>> =
    talosResources("talos|res", node, type, Resource.POLL, live = talosWatch(node, type, id = null).map { it.list })

  /**
   * The resource [id] of [type] on [node], watched while a screen shows it and read every
   * [Resource.POLL] ms where the watch cannot run. It passes [TalosGate] like the lists.
   */
  fun talosResource(node: String?, type: TalosType, id: String): Resource<TalosFound> =
    reads.get("talos|one|$node|${type.defaultNamespace}|${type.type}|$id") {
      Resource(scope, queue, live = talosWatch(node, type, id).map { TalosFound(it.resources[id]) }, retryLive = ::watchMayWork) {
        TalosFound(talosCall { talosReads.get(node, type, id) })
      }
    }

  /**
   * The watch of [type] on [node], or of its resource [id]: events gathered for [WATCH_BATCH] ms
   * and folded into what exists, told once the server has sent it all. It fails when the server
   * has sent nothing after [WATCH_START] ms, so a silent machine does not hold a screen.
   */
  private fun talosWatch(node: String?, type: TalosType, id: String?): Flow<CosiWatchState> =
    flow {
        var state = CosiWatchState(single = id != null)
        emitAll(talosReads.watch(node, type, id).batched(WATCH_BATCH).map { events -> state.fold(events).also { state = it } })
      }
      .filter { it.ready }
      .startingWithin(WATCH_START) { TxtException(txt(R.string.error_talos_watch_silent, WATCH_START / 1000)) }
      .flowOn(Dispatchers.Default)

  /**
   * The workload [name] of [type] as it changes, with its ReplicaSets for a Deployment: what a
   * page shows of a rollout while one runs. Read in its turn, then watched; see [watchWorkload].
   * Any other object of [type] is watched alone: an app of a deploy tool while a refresh or a sync
   * of it is in flight.
   */
  fun workloadWatch(type: ResourceType, namespace: String, name: String): Flow<WorkloadLive> =
    watchWorkload(::kube, { call(Priority.VISIBLE, it) }, type, namespace, name, WATCH_BATCH).flowOn(Dispatchers.Default)

  /** Whether a watch that failed with [e] is worth trying again: not when the server lacks the call or refuses it, nor when [TalosGate] does. */
  private fun watchMayWork(e: Exception): Boolean = e !is TalosRefused && e !is TalosLocked && (e as? GrpcException)?.code !in WATCH_GIVEN_UP

  /**
   * The same read for the view of [type] on every machine, kept under its own key: it costs a
   * call per machine, so it is read seldom.
   */
  fun talosFleetResources(node: String, type: TalosType): Resource<List<CosiResource>> = talosResources("talos|fleet-res", node, type, SLOW_POLL)

  private fun talosResources(prefix: String, node: String?, type: TalosType, poll: Long, live: Flow<List<CosiResource>>? = null): Resource<List<CosiResource>> =
    reads.get("$prefix|$node|${type.defaultNamespace}|${type.type}") {
      Resource(scope, queue, poll, live = live, retryLive = ::watchMayWork) { talosCall { talosReads.list(node, type) } }
    }

  /**
   * The resources of [type], which holds secrets, on [node], or its resource [id] alone, for the
   * one screen that asks: [unlock] first, then one read, kept nowhere. See [TalosReads.reveal].
   */
  suspend fun talosReveal(node: String?, type: TalosType, id: String?, unlock: suspend () -> Unit): List<CosiResource> = talosReads.reveal(node, type, id, unlock)

  /** [talosReveal] on each of [nodes], behind one unlock, for the fleet view. */
  suspend fun talosRevealEach(nodes: List<String?>, type: TalosType, unlock: suspend () -> Unit): Map<String?, Result<List<CosiResource>>> = talosReads.revealEach(nodes, type, unlock)

  /** The API server's version (`v1.36.4`); it changes with an upgrade only, so it is read seldom. */
  val version: Resource<String> = Resource(scope, queue, poll = CATALOG_POLL) { kube().raw("/version")["gitVersion"]?.jsonPrimitive?.contentOrNull ?: refuse(txt(R.string.error_no_version)) }

  /** What the Talos API tells about the machine at [address]: version, services. */
  fun talosNode(address: String?): Resource<TalosNodeInfo> = read("talos|node|$address", SLOW_POLL) { talosCall { talos().node(address) } }

  /**
   * What the machine at [node] reports of itself: its stage and what keeps it from being ready,
   * whether its clock is in sync, an upgrade staged, the health of its disks. Each resource is
   * admitted by [TalosGate] through the catalog; a type the machines do not define is left out.
   */
  fun talosHealth(node: String?): Resource<MachineHealth> =
    read("talos|health|$node", SLOW_POLL) {
      val catalog = talosCatalog.state.value.value ?: readTalosCatalog()
      talosCall {
        FleetHealth.read(list = { type -> catalog.find(type)?.takeIf { TalosGate.locked(it) == null }?.let { talos().list(it.defaultNamespace, it.type, node) }.orEmpty() }) { type, id ->
          catalog.find(type)?.takeIf { TalosGate.open(it, id) }?.let { talos().get(it.defaultNamespace, it.type, id, node) }
        }
      }
    }

  /** The events of the cluster's Talos machines, streamed while a screen collects them. */
  val talosEvents =
    TalosEventsFeed(
      scope,
      machines = { nodes.state.first { it.value != null || it.refused }.value.orEmpty().filter { it.runsTalos && it.address != null }.map { it.metadata.name to it.address!! }.sortedBy { it.first } },
      stream = { node, after -> talos().events(node, TalosEventsFeed.TAIL, after) },
    )

  /**
   * The machines of the cluster from the Talos API alone ([TalosRoster]): the members the
   * endpoint discovered, etcd's members and the talosconfig's nodes. Read where the node list
   * cannot be. Fails when the endpoint does not answer; etcd's list may not (no leader), and
   * the machines are then told without their membership.
   */
  val talosRoster: Resource<List<RosterMachine>> =
    Resource(scope, queue, poll = SLOW_POLL) {
      talosCall {
        val talos = talos()
        coroutineScope {
          val etcd = async { runCatching { talos.etcdMembers(null, ROSTER_ETCD_DEADLINE) }.getOrNull() }
          val members = talos.list(CosiType.MEMBERS, null).map { it.spec(MemberSpec.serializer()) }
          TalosRoster.of(members, etcd.await(), talosContext()?.nodes.orEmpty())
        }
      }
    }

  /**
   * etcd's members as the control plane at [node] lists them, through the Talos API, or, without
   * a leader, as each control plane tells of its own: read as the etcd screen reads them.
   */
  fun etcdMembers(node: String?): Resource<EtcdMembers> = read("talos|etcd-members|$node", SLOW_POLL) { talosCall { talos().etcdViews(node) } }

  /** Load, CPU counters and memory of the machine at [node], read every [LIVE_POLL] ms while shown. */
  fun talosStats(node: String?): Resource<MachineStats> = read("talos|stats|$node", LIVE_POLL) { talosCall { talos().stats(node) } }

  /** The processes of the machine at [node], the heaviest by [sort] first. */
  fun talosProcesses(node: String?, sort: ProcessSort): Resource<List<TalosProcess>> =
    read("talos|processes|$node|$sort", LIVE_POLL) { TalosMachine.sorted(talosCall { talos().processes(node) }, sort) }

  /** The sockets of the machine at [node]: the listening ones, or every one when [all]. */
  fun talosSockets(node: String?, all: Boolean): Resource<List<TalosSocket>> = read("talos|sockets|$node|$all", LIVE_POLL) { talosCall { talos().sockets(node, all) } }

  fun talosMounts(node: String?): Resource<List<TalosMount>> = read("talos|mounts|$node") { talosCall { talos().mounts(node) } }

  /**
   * The directory or the file at [path] on the machine at [node]. [TalosFileGate] decides, inside
   * the client, which paths are asked for and which contents are handed back.
   */
  fun talosPath(node: String?, path: String): Resource<TalosPath> = read("talos|path|$node|${TalosFileGate.normalize(path)}", SLOW_POLL) { talosCall { talos().open(node, path) } }

  /** The bytes under the directory at [path] on the machine at [node], for as long as the machine takes to count them ([casa.nerds.lookout.talos.TalosClient.folderSize]). */
  suspend fun talosFolderSize(node: String?, path: String): Long? = flow { emit(talosCall { talos() }.folderSize(node, path)) }.talosWorded().first()

  /**
   * The regular file at [path] on the machine at [node], whole: found within the deadline of a
   * call, then sent for as long as its bytes are collected. It passes [TalosFileGate] inside the
   * client, as [talosPath] does. A read, like the page that shows the file: the read-only switch
   * of the cluster does not concern it.
   */
  suspend fun talosDownload(node: String?, path: String): TalosDownload = talosCall { talos().download(node, path) }.let { TalosDownload(it.path, it.size, it.credentials, it.chunks.talosWorded()) }

  /**
   * An etcd snapshot from the member on the machine at [node], streamed for as long as it is
   * collected (`talosctl etcd snapshot`). A read: the read-only switch of the cluster does not
   * concern it. It holds every Secret of the cluster: the caller takes the device unlock first
   * and writes it only where the person picked ([casa.nerds.lookout.talos.EtcdSnapshots.save]).
   */
  fun etcdSnapshot(node: String?): Flow<ByteArray> = flow { emitAll(talosCall { talos() }.etcdSnapshot(node)) }.talosWorded()

  /** The size of the etcd database on the machine at [node], what a snapshot of it weighs; null when it does not say. */
  suspend fun etcdDbSize(node: String?): Long? =
    try {
      talosCall { talos().etcdStatus(node) }.dbSize.takeIf { it > 0 }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  /**
   * The file at [path] on the machine at [node], credentials and all, for the one page that
   * just took the device unlock for it. Read once and kept nowhere: [talosPath], which is kept,
   * never holds what such a file says.
   */
  suspend fun talosReveal(node: String?, path: String): TalosPath = talosCall { talos().open(node, path, unlocked = true) }

  private val reads = KeyedReads(holds = { !it.startsWith(UNKEPT) })

  /**
   * The last read of each page that reads outside a [Resource] (an object's, by its key), for
   * that page opened again: it shows it at once, dated, and keeps it when its read fails.
   */
  val pages = Held<String, Any>(PAGES)

  /** The lines of the last live logs left, at most [HELD_LOGS] of them, each cut to its newest lines by its page. */
  val logs = Held<String, Any>(HELD_LOGS)

  /** Forgets what is held for pages opened again ([pages], [logs], the dropped keyed reads); [all] false keeps the pages, the lightest. */
  fun forgetHeld(all: Boolean = true) {
    if (all) {
      pages.clear()
      velero.clear()
    }
    logs.clear()
    reads.forgetHeld()
  }

  /**
   * The read kept under [key], for every screen that asks for it: a screen opened again shows
   * its last value at once, and it is read again every [poll] ms while shown. [fetch] must give
   * the same answer for the same key. A read nobody showed or asked for in [KeyedReads.IDLE] ms
   * is dropped; made again, it opens on its last value while that is among the last
   * [KeyedReads.HELD] dropped.
   */
  fun <T> read(key: String, poll: Long = Resource.POLL, fetch: suspend Clients.() -> T): Resource<T> =
    reads.get(key) { Resource(scope, queue, poll) { fetch(this) } }

  /** [read] with a poll taken as of each use: [poll] must give the same answer for the same key and state. */
  fun <T> read(key: String, poll: () -> Long, fetch: suspend Clients.() -> T): Resource<T> =
    reads.get(key) { Resource(scope, queue, pollOf = poll) { fetch(this) } }

  /** Whether the cluster holds kubeadm's ConfigMap, which names how its nodes were installed ([NodeOrigin]). */
  fun kubeadm(): Resource<Boolean?> = read("kubeadm-config", SLOW_POLL) { kube().kubeadmConfigured() }

  /**
   * One read that nothing else shares, in its turn. Made under [Waiting] on a page ([PageReads]
   * in the caller's context), the page waits for it while it runs.
   */
  suspend fun <T> call(priority: Priority = Priority.VISIBLE, block: suspend (KubeClient) -> T): T {
    val context = currentCoroutineContext()
    val page = context[PageReads]
    val why = context[Waiting]?.why
    val read: suspend () -> T = {
      val kube = kube()
      queue.run(queue.ticket(priority)) { block(kube) }
    }
    return if (page != null && why != null) page.call(why, read) else read()
  }

  /** Reads [parts] again ahead of any background read, and returns once they all answered. */
  suspend fun refresh(vararg parts: Resource<*>, priority: Priority = Priority.USER) {
    parts.map { it.refresh(priority) }.awaitAll()
  }

  fun close() = scope.cancel()

  init {
    // While a started screen shows the cluster and its API server does not answer, it is asked again with short waits,
    // more seldom as it goes on; its return turns the actions on and reads again what failed, without waiting for a poll.
    scope.probeWhileUnreachable(reach, active, PROBE_FIRST, PROBE_MOST, ::askServer)
    // A call that timed out on a connection already open: one fresh ask decides, for a cluster a started screen shows.
    // Not while it is told unreachable (the asks above run then) nor right after an ask.
    scope.launch {
      reach.suspects.collect {
        val due = System.currentTimeMillis() - askedAt >= SUSPECT_COOLDOWN
        if (active.value && due && reach.state.value !is ReachState.Unreachable) {
          val _ = runCatching { askServer() }
        }
      }
    }
    scope.launch {
      reach.state.map { it is ReachState.Unreachable }.distinctUntilChanged().drop(1).filter { cut -> !cut }.collect {
        scope.coroutineContext[ResourceRegistry]?.retryFailed()
        if (active.value) {
          val _ = runCatching { events.refresh(Priority.VISIBLE) }
        }
      }
    }
  }

  companion object {
    /** How long after a change the lists it touched are read again. */
    private const val WRITE_SETTLE = 1_000L

    /** For numbers that move while they are watched. */
    const val LIVE_POLL = 10_000L

    /** Starts the key of a read that may hold secrets: its value is not kept once dropped. */
    private const val UNKEPT = "unkept|"

    /** For lists that rarely change or cost a call per machine. */
    const val SLOW_POLL = 5 * 60_000L

    /** How long the lists of [metadata] are waited for, in ms, before those that answered are searched. */
    private const val INDEX_PATIENCE = 10_000L

    /** How long after an API server stopped answering it is asked again, and the longest wait between two asks. */
    private const val PROBE_FIRST = 5_000L
    private const val PROBE_MOST = 60_000L

    /** How long after an ask a call slow on an open connection may ask again. */
    private const val SUSPECT_COOLDOWN = 10_000L

    /** How many pages keep their last read ([pages]). */
    const val PAGES = 32

    /** How many live logs keep their lines ([logs]). */
    const val HELD_LOGS = 6

    /** How long etcd's member list is waited for by [talosRoster]: without a leader it answers only with a failure, late. */
    private const val ROSTER_ETCD_DEADLINE = 4_000L

    /** How often the workloads' counts are read while shown: a shortfall counts only past [Attention.SHORT_GRACE]. */
    const val WORKLOAD_POLL = 2 * 60_000L

    /** CRDs come and go with installs, rarely. */
    const val CATALOG_POLL = 30 * 60_000L

    /** Watch events are gathered this long, as the events of the API server are. */
    private const val WATCH_BATCH = 300L

    /** A watch answers with what exists right away; past this it is taken for dead. */
    private const val WATCH_START = 10_000L

    /** How long the read of the volumes waits for the clusters the metrics store holds, while discovery asks it. */
    private const val STORE_TOLD = 10_000L

    /** gRPC PERMISSION_DENIED and UNIMPLEMENTED: asking again changes nothing. */
    private val WATCH_GIVEN_UP = setOf(7, 12)
  }
}
