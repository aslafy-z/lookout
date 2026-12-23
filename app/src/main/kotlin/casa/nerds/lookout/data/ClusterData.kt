package casa.nerds.lookout.data

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.IntegrationModule
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.integrations.AlertWrite
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmSilence
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.HelmList
import casa.nerds.lookout.integrations.HelmPayload
import casa.nerds.lookout.integrations.HelmReads
import casa.nerds.lookout.integrations.HelmRevision
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationReads
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.LogPaging
import casa.nerds.lookout.integrations.LogStore
import casa.nerds.lookout.integrations.LogSubject
import casa.nerds.lookout.integrations.LokiFormKept
import casa.nerds.lookout.integrations.StoredLine
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.RulesReply
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.integrations.Silences
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.InstanceList
import casa.nerds.lookout.kube.CustomKinds
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.CertificatesRead
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.VeleroRead
import casa.nerds.lookout.kube.KopiurRead
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClaimList
import casa.nerds.lookout.kube.Drain
import casa.nerds.lookout.kube.ExecAccess
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.MonitoringPages
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.VeleroFile
import casa.nerds.lookout.kube.VeleroFetched
import casa.nerds.lookout.kube.VeleroFiles
import casa.nerds.lookout.kube.VeleroWrites
import casa.nerds.lookout.kube.VeleroPages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import casa.nerds.lookout.integrations.ArgoProgress
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.NodeMetricsList
import casa.nerds.lookout.kube.kubeadmConfigured
import casa.nerds.lookout.kube.NodeShellPod
import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.kube.NodeAsks
import casa.nerds.lookout.kube.NodeResources
import casa.nerds.lookout.kube.NodeUsages
import casa.nerds.lookout.kube.PodSummary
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
import casa.nerds.lookout.kube.StorageClassList
import casa.nerds.lookout.kube.StoredUsage
import casa.nerds.lookout.kube.VolumeStats
import casa.nerds.lookout.kube.VolumeUse
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.HelmSnapshot
import casa.nerds.lookout.store.Snapshots
import casa.nerds.lookout.store.HeldLists
import casa.nerds.lookout.store.savedFor
import casa.nerds.lookout.talos.CosiResource
import casa.nerds.lookout.talos.CosiWatchState
import casa.nerds.lookout.talos.EtcdMemberView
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
import kotlinx.coroutines.flow.collectLatest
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
  eventSnapshots: Snapshots<EventsSnapshot>,
  helmSnapshots: Snapshots<HelmSnapshot>,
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
  private val objectStore = objectStoreHttp.newBuilder().connectTimeout(VELERO_CONNECT_S, java.util.concurrent.TimeUnit.SECONDS).readTimeout(VELERO_READ_S, java.util.concurrent.TimeUnit.SECONDS).build()

  private val connecting = Mutex()
  private var client: KubeClient? = null
  private var talosClient: Pair<ResolvedTalosContext, TalosClient>? = null

  /** The API server's client, for streams; reads go through [call] or [read], changes through [write]. */
  override suspend fun kube(): KubeClient = connecting.withLock { client ?: connect().also { client = it } }

  private val gate = WriteGate(demo, demoPlays, readOnly)

  /**
   * Sends [action], or checks it with a server-side dry run. Refused, dry run included, on a
   * read-only cluster. A change is sent only with [proof]: a fresh [Unlocked] or the
   * [Confirmed] operation it is part of.
   * A failure on the way to the server or of its credentials is told as a read's is
   * ([ReadFailure]); what the API server refuses keeps its words.
   */
  suspend fun write(action: WriteAction, dryRun: Boolean, proof: Proof?): Sent =
    try {
      if (action is WriteAction.VeleroDownload && !dryRun) gate.confirmed(proof) { veleroDownload(action, it) }
      else gate.write(dryRun, proof) { kube().writes.apply(action, dryRun, ::versionOf) }.also { if (!dryRun) wrote(action) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      throw writeFailure(e, failure(e))
    }

  private val staling: MutableSet<Resource<*>> = ConcurrentHashMap.newKeySet()

  /**
   * Makes the shared lists [action] changed stale ([AfterWrite]), a moment later: the API server
   * takes that moment to show a change, and the evictions of a drain come one after the other.
   * The pages that show them wait for that read ([Wait.WRITE]) from the change on.
   */
  private fun wrote(action: WriteAction) {
    AfterWrite.of(action).map { if (it == AfterWrite.Shared.NODES) nodes else pods }.forEach { list ->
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

  /** The last [VeleroFiles.KEPT] files of Velero read, by file: what [write] of a [WriteAction.VeleroDownload] read, for the screen that shows them. */
  val veleroFiles = MutableStateFlow<Map<VeleroFile, VeleroFetched>>(emptyMap())

  /**
   * The files of [action], read within the operation [confirmed] by the device unlock, as the
   * velero command line reads them: a DownloadRequest per file (or one still valid that someone
   * else made), its link once Velero signed it, the file from the storage location, ungzipped.
   * Each request made here is deleted once its file is read or failed to be: Velero would only
   * delete it once its link expired, ten minutes later. A file read stays in [veleroFiles]. The
   * first file failing fails the whole; a later one (the volumes of an old backup) is left out.
   */
  private suspend fun veleroDownload(action: WriteAction.VeleroDownload, confirmed: Confirmed): Sent {
    val kube = kube()
    val version = KnownVersions.needed("DownloadRequest", versionOf(VeleroPages.GROUP, "DownloadRequest"))
    val collection = VeleroWrites.collection(version, "downloadrequests", action.namespace)
    var sent: Sent? = null
    for ((i, target) in action.targets.withIndex()) {
      val file = VeleroFile(action.namespace, action.name, action.ownerKind, target)
      val existing = runCatching { items(kube.raw(collection)) }.getOrDefault(emptyList())
      var made: String? = null
      try {
        val url =
          VeleroFiles.reusable(existing, target, action.name, Instant.now())
            ?: run {
              val name = if (i == 0 && action.request.isNotEmpty()) action.request else VeleroFiles.requestName(action.name, java.util.UUID.randomUUID().toString())
              gate.send(confirmed)
              val one = kube.writes.apply(action.copy(targets = listOf(target), request = name), dryRun = false, ::versionOf)
              made = name
              if (sent == null) sent = one
              veleroLink(kube, "$collection/$name")
            }
        val bytes = veleroRead(kube, url, file, confirmed)
        val (text, cut) = withContext(Dispatchers.Default) { VeleroFiles.gunzip(bytes) }
        veleroFiles.update { VeleroFiles.kept(it, file, VeleroFetched(text, cut, System.currentTimeMillis())) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (i == 0) throw e
      } finally {
        made?.let { name ->
          val _ = runCatching {
            gate.send(confirmed)
            kube.writes.apply(WriteAction.Delete("$collection/$name", "DownloadRequest", VeleroPages.GROUP, action.namespace, name, null), dryRun = false, ::versionOf)
          }
        }
      }
    }
    return sent ?: Sent("GET", collection, null)
  }

  /** The link Velero signs on the DownloadRequest at [path], waited for as the velero command line waits: a minute at most. */
  private suspend fun veleroLink(kube: KubeClient, path: String): String {
    val until = System.currentTimeMillis() + VELERO_LINK_WAIT
    while (System.currentTimeMillis() < until) {
      when (val answer = VeleroFiles.answer(kube.raw(path))) {
        is VeleroFiles.Answer.Link -> return answer.url
        is VeleroFiles.Answer.Refused -> throw TxtException(answer.message?.let { txt(R.string.velero_file_refused, it) } ?: txt(R.string.velero_file_refused_plain))
        VeleroFiles.Answer.Waiting -> delay(VELERO_LINK_POLL)
      }
    }
    throw TxtException(txt(R.string.velero_file_no_link))
  }

  /**
   * The file at [url], a link signed for the storage location, in three tries. The store itself
   * first, from the phone. When the link's host names a Service of the cluster, which a phone
   * cannot resolve: through the API server's service proxy with the signed query as it is, which
   * a store that signs the Host header (S3's SigV4, MinIO, SeaweedFS) refuses, since the proxy
   * sends another host; then over a port-forward to a pod behind that Service, with the Host the
   * link was signed for. A port-forward reaches inside the cluster: it runs within the operation
   * [confirmed] by the unlock, as a forward would.
   */
  private suspend fun veleroRead(kube: KubeClient, url: String, file: VeleroFile, confirmed: Confirmed): ByteArray {
    val direct =
      runCatching {
        withContext(Dispatchers.IO) {
          objectStore.newCall(okhttp3.Request.Builder().url(url).get().build()).execute().use { response ->
            if (response.code == 404) throw TxtException(txt(R.string.velero_file_missing))
            if (!response.isSuccessful) throw TxtException(txt(R.string.velero_file_store_refused, response.code, response.body.string().take(VELERO_ERROR_CHARS)))
            response.body.bytes()
          }
        }
      }
    direct.getOrNull()?.let { return it }
    val first = direct.exceptionOrNull()
    if (first is CancellationException || first is TxtException) throw first
    val host = VeleroFiles.host(url)
    val proxy = VeleroFiles.proxyPath(url) ?: throw TxtException(txt(R.string.velero_file_unreachable, host, VeleroFiles.command(file)))
    val proxied =
      try {
        kube.bytes(proxy)
      } catch (e: CancellationException) {
        throw e
      } catch (e: KubeApiException) {
        if (e.code == 404) throw TxtException(txt(R.string.velero_file_missing))
        null
      } catch (e: Exception) {
        null
      }
    proxied?.let { return it }
    return try {
      veleroThroughPod(kube, url, confirmed) ?: throw TxtException(txt(R.string.velero_file_unreachable, host, VeleroFiles.command(file)))
    } catch (e: CancellationException) {
      throw e
    } catch (e: TxtException) {
      throw e
    } catch (e: Exception) {
      throw TxtException(txt(R.string.velero_file_unreachable, host, VeleroFiles.command(file)))
    }
  }

  /**
   * [url] asked over a port-forward to a ready pod behind the Service its host names, as an
   * HTTP/1.1 GET with the Host the link was signed for; null when no pod is ready behind it.
   */
  private suspend fun veleroThroughPod(kube: KubeClient, url: String, confirmed: Confirmed): ByteArray? {
    val (namespace, name, port) = VeleroFiles.service(url) ?: return null
    val service = kube.raw("/api/v1/namespaces/$namespace/services/$name")
    val slices = items(kube.raw("/apis/discovery.k8s.io/v1/namespaces/$namespace/endpointslices?labelSelector=" + java.net.URLEncoder.encode("kubernetes.io/service-name=$name", "UTF-8")))
    val (pod, podPort) = VeleroFiles.backend(service, slices, port) ?: return null
    gate.send(confirmed)
    val answer = java.io.ByteArrayOutputStream()
    val over = kotlinx.coroutines.CompletableDeferred<String?>()
    val tunnel =
      kube.portForward.open(
        namespace,
        pod,
        podPort,
        object : casa.nerds.lookout.kube.TunnelSink {
          override fun data(bytes: ByteArray) {
            if (answer.size() + bytes.size > 2 * VeleroFiles.MAX_BYTES) throw java.io.IOException("too long")
            answer.write(bytes)
          }

          override fun closed(problem: String?) {
            over.complete(problem)
          }
        },
      )
    try {
      withContext(Dispatchers.IO) { tunnel.send(VeleroFiles.httpGet(url)) }
      val problem = kotlinx.coroutines.withTimeout(VELERO_LINK_WAIT) { over.await() }
      if (answer.size() == 0) throw TxtException(problem?.let(::raw) ?: txt(R.string.velero_file_bad_answer))
    } finally {
      tunnel.cancel()
    }
    val (code, body) = withContext(Dispatchers.Default) { VeleroFiles.httpAnswer(answer.toByteArray()) }
    if (code == 404) throw TxtException(txt(R.string.velero_file_missing))
    if (code !in 200..299) throw TxtException(txt(R.string.velero_file_store_refused, code, String(body, Charsets.UTF_8).take(VELERO_ERROR_CHARS)))
    return body
  }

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
   * dry run of each eviction still tells which one is held.
   */
  fun drain(node: String): NodeDrain =
    NodeDrain(
      node,
      readPlan = {
        call(Priority.USER) { kube ->
          val unschedulable = ((kube.raw(ResourceTypes.forKind("Node")!!.path(null, node))["spec"] as? JsonObject)?.get("unschedulable") as? JsonPrimitive)?.contentOrNull == "true"
          val pods = items(kube.raw(podsOn(node)))
          val budgets =
            try {
              items(kube.raw("/apis/policy/v1/poddisruptionbudgets"))
            } catch (e: KubeApiException) {
              emptyList()
            }
          val nodes = runCatching { items(kube.raw("/api/v1/nodes")) }.getOrNull()
          withContext(Dispatchers.Default) { Drain.plan(node, unschedulable, pods, Drain.budgets(budgets), nodes) }
        }
      },
      podsThere = { call(Priority.USER) { kube -> items(kube.raw(podsOn(node))).mapNotNull { ((it["metadata"] as? JsonObject)?.get("uid") as? JsonPrimitive)?.contentOrNull }.toSet() } },
      write = ::write,
      confirm = ::confirmed,
    )

  /** What the pods bound to [node] ask for: their whole specs, read seldom. */
  fun nodeAsks(node: String): Resource<NodeAsks> =
    read("node-asks|$node", SLOW_POLL) {
      val pods = items(kube().raw(podsOn(node)))
      withContext(Dispatchers.Default) { NodeResources.asks(pods) }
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
  private val talosFollows = TalosFollows(scope, { afterTalos(it) }, { talosNode(it) })

  /**
   * A service restart, a reboot or etcd leadership handed over on a Talos machine; each passes
   * the same gate as [write], and the machine is followed once it took the call.
   */
  val talosWrites = TalosWrites(gate, talosTarget, { talos().send(it) }) { talosFollows.after(it) }

  /**
   * What may tell something else once [op] is done: the reads of its machine, etcd's when it
   * touches etcd, and for a reboot the fleet's links and the Kubernetes lists of its node.
   */
  private fun afterTalos(op: TalosOp): List<Resource<*>> =
    reads.matching { TalosAfter.touches(it, op) } + listOfNotNull(talosRoster.takeIf { TalosAfter.touchesEtcd(op) }) + if (op is TalosOp.Reboot) listOf(nodes, pods, nodeUsage) else emptyList()

  /** What the machine at [node] runs changed: its reads are stale. */
  private fun machineChanged(node: String?) = reads.matching { TalosAfter.ofMachine(it, node) }.forEach { it.stale() }

  /**
   * etcd's members with what each reports of itself, asked of the machine at [node] and, when it
   * does not answer, of the endpoint: what the quorum guard of a reboot or a restart of etcd
   * counts. Read at once, ahead of the queue: a person waits on it before a change.
   */
  suspend fun etcdNow(node: String?): List<EtcdMemberView> =
    talosCall {
      val talos = talos()
      try {
        talos.etcdViews(node).views
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (node == null) throw e
        talos.etcdViews(null).views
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
   * failed and what they may have read in part, each list narrowed by [access].
   */
  suspend fun credentialsChanged() {
    reconnect()
    retryRefused()
    listOf(access, pods, metadata, jobRuns, pendingClaims, shortWorkloads, volumeUse).forEach { it.stale() }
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
    helmHistory.clear()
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

  /** The Argo CD Applications, read less often when there are hundreds ([ListPoll]); none where the cluster serves them at no version Lookout knows. */
  val argoApps: Resource<List<ArgoApp>> =
    Resource(scope, queue, pollOf = { appsPoll() }) {
      val version = versionOf(KnownVersions.ARGO, "Application") ?: return@Resource emptyList()
      kube().let { kube -> kube.access.list(Listed(KnownVersions.ARGO, "applications")) { Integrations.argoApps(kube, version, it) } }
    }

  private fun appsPoll(): Long = ListPoll.of(argoApps.last.value.value?.size, ListPoll.APPS)

  /**
   * [argoApps], with each app under way (a sync asked or running, an app Progressing) kept
   * current by a watch of its own while a screen collects this: Now and the list of apps follow
   * a sync as it goes, at the cost of one watch per app under way ([argoLive]).
   */
  val argoAppsLive: StateFlow<Loaded<List<ArgoApp>>> =
    argoLive(argoApps.state, ::argoWatch, { ArgoProgress.followed(it, Instant.now()) }, { argoApps.stale() }, System::currentTimeMillis)
      .flowOn(Dispatchers.Default)
      .stateIn(scope, SharingStarted.WhileSubscribed(), Loaded())

  /** The app [app] as its watch tells it ([followObject]), while it is under way; a null when it is gone or cannot be watched. */
  private fun argoWatch(app: ArgoApp): Flow<ArgoApp?> = flow {
    val version = versionOf(KnownVersions.ARGO, "Application") ?: return@flow emit(null)
    val type = ResourceType("Application", KnownVersions.ARGO, version, "applications", true)
    val read = { obj: JsonObject -> runCatching { KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), obj) }.getOrNull() }
    emitAll(followObject({ workloadWatch(type, app.metadata.namespace, app.metadata.name) }, read, { ArgoProgress.followed(it, Instant.now()) }))
  }

  /** The Rook CephClusters; none where the cluster serves them at no version Lookout knows. */
  val cephClusters: Resource<List<CephCluster>> =
    Resource(scope, queue) {
      val version = versionOf(KnownVersions.CEPH, "CephCluster") ?: return@Resource emptyList()
      kube().let { kube -> kube.access.list(Listed(KnownVersions.CEPH, "cephclusters")) { Integrations.cephClusters(kube, version, it) } }
    }

  /** The cert-manager Certificates that need a person, and the ones close to their end. Certificates change slowly, so they are read seldom. */
  val certificates: Resource<CertificatesRead> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val list = IntegrationReads.listed(kube(), ::versionOf, IntegrationPages.CERT_MANAGER, "Certificate", "certificates")
      withContext(Dispatchers.Default) { Instant.now().let { now -> CertificatesRead(Attention.certificates(list, now), QuietNow.certificates(list, now)) } }
    }

  /** The CloudNativePG clusters that need a person. */
  val databaseTrouble: Resource<List<AttentionItem>> =
    Resource(scope, queue) {
      val list = IntegrationReads.listed(kube(), ::versionOf, IntegrationPages.CNPG, "Cluster", "clusters")
      withContext(Dispatchers.Default) { Attention.databases(list, Instant.now()) }
    }

  /**
   * What of Velero needs a person, and its Schedules, whose next backups "Coming up" tells.
   * Backups run a few times a day at most, so the lists are read seldom.
   */
  val velero: Resource<VeleroRead> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val read = IntegrationReads.velero(kube(), ::versionOf)
      withContext(Dispatchers.Default) { VeleroRead(Attention.velero(read.schedules, read.backups, read.locations, read.restores, Instant.now()), read.schedules) }
    }

  /**
   * What of Kopiur needs a person, and its SnapshotSchedules, whose next snapshots "Coming up"
   * tells. Kopiur writes each next run on its schedule, so the lists are read seldom.
   */
  val kopiur: Resource<KopiurRead> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val read = IntegrationReads.kopiur(kube(), ::versionOf)
      withContext(Dispatchers.Default) { KopiurRead(Attention.kopiur(read.schedules, read.snapshots, read.repositories, read.restores, read.maintenances, Instant.now()), read.schedules) }
    }

  /** What of each integration module needs a person. A module may make a list of each kind it finds, so they are read seldom. */
  val moduleTrouble: Map<IntegrationKind, Resource<List<AttentionItem>>> = IntegrationModules.all.associate { it.kind to troubleOf(it) }

  private fun <R> troubleOf(module: IntegrationModule<R>): Resource<List<AttentionItem>> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val read = module.read(kube(), ::versionOf)
      withContext(Dispatchers.Default) { module.problems(read, Instant.now()) }
    }

  /**
   * Karpenter's NodePools that launch nothing (at their limits, or blocked) and NodeClaims stuck
   * before they are ready. Both are cluster-wide; none where the cluster serves them at no
   * version Lookout knows.
   */
  val karpenterTrouble: Resource<Karpenter.Read> =
    Resource(scope, queue) {
      val kube = kube()
      coroutineScope {
        val pools = async { versionOf(Karpenter.GROUP, "NodePool")?.let { items(kube.raw("/apis/${Karpenter.GROUP}/$it/nodepools")) }.orEmpty() }
        val claims = async { versionOf(Karpenter.GROUP, "NodeClaim")?.let { items(kube.raw("/apis/${Karpenter.GROUP}/$it/nodeclaims")) }.orEmpty() }
        val p = pools.await()
        val c = claims.await()
        withContext(Dispatchers.Default) { Karpenter.read(p, c, Instant.now()) }
      }
    }

  /**
   * Cluster Autoscaler silent or unhealthy, its node groups in backoff, and the figures of its
   * tile, from the status it publishes where discovery found it.
   */
  val autoscalerTrouble: Resource<ClusterAutoscaler.Read> =
    Resource(scope, queue) {
      val kube = kube()
      val ns = integrations.of(key, kube).active(IntegrationKind.CLUSTER_AUTOSCALER)?.namespace ?: return@Resource ClusterAutoscaler.Read(emptyList(), null, 0, 0)
      val cm = kube.raw("/api/v1/namespaces/$ns/configmaps/${ClusterAutoscaler.STATUS}")
      withContext(Dispatchers.Default) {
        val status = ClusterAutoscaler.status(cm)
        ClusterAutoscaler.read(ns, status, ClusterAutoscaler.written(cm, status), Instant.now())
      }
    }

  /**
   * The workloads with a container killed for memory below the target of their
   * VerticalPodAutoscaler. Pods are read whole only in the namespaces of a VPA, and of those only
   * where the shared pod lines, when read, show a restart.
   */
  val vpaTrouble: Resource<List<AttentionItem>> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val kube = kube()
      val vpas = IntegrationReads.listed(kube, ::versionOf, Vpas.GROUP, Vpas.KIND, Vpas.PLURAL)
      val restarted = pods.state.value.value?.filter { it.restarts > 0 }?.mapTo(HashSet()) { it.namespace }
      val namespaces = vpas.mapNotNull { ((it["metadata"] as? JsonObject)?.get("namespace") as? JsonPrimitive)?.contentOrNull }.distinct().filter { restarted == null || it in restarted }
      // A namespace refuses its pods only where the pods are refused across the cluster, which already keeps Now from calling the cluster quiet.
      val read = coroutineScope { namespaces.map { ns -> async { runCatching { kube.listPods(ns).items }.getOrDefault(emptyList()) } }.awaitAll() }.flatten()
      withContext(Dispatchers.Default) { Vpas.oomKilled(vpas, read, Instant.now()) }
    }

  /** What [fluxTrouble] listed last: an object that fails is reconciling again for most of each try. */
  @Volatile private var fluxListed: List<AttentionItem> = emptyList()

  /** The Flux Kustomizations, HelmReleases and sources that need a person. */
  val fluxTrouble: Resource<List<AttentionItem>> =
    Resource(scope, queue) {
      val lists = IntegrationReads.flux(kube(), ::versionOf)
      withContext(Dispatchers.Default) {
        val now = Instant.now()
        val before = fluxListed
        val deployed = Attention.flux("Kustomization", lists.kustomizations, now, before) + Attention.flux("HelmRelease", lists.releases, now, before)
        // The sources first: one that fails holds back all it feeds.
        (Attention.fluxSources(lists.sources, deployed, now, before) + deployed).sortedBy { it.severity }.also { fluxListed = it }
      }
    }

  /**
   * The ServiceMonitors, PodMonitors, Probes, ScrapeConfigs and VM scrapes with targets down,
   * from the targets of every Prometheus, Prometheus agent and vmagent of the operators, and
   * those whose selector picks nothing: Services are read for it, Pods and Nodes taken from
   * [pods] and [nodes] once they are read. A VM scrape the VictoriaMetrics operator converted
   * from a Prometheus operator object of the same name is told on that object's item.
   */
  val scrapeTrouble: Resource<List<AttentionItem>> =
    Resource(scope, queue, poll = WORKLOAD_POLL) {
      val kube = kube()
      val found = integrations.of(key, kube).found
      coroutineScope {
        val monitors =
          // A kind refused across the cluster reads as none here; the access keeps the refusal, and Now counts these scrapes as read in part.
          Monitoring.SCRAPE_KINDS.flatMap { (group, kinds) -> kinds.map { k -> async { Triple(group, k, runCatching { MonitoringReads.list(kube, ::versionOf, group, k) }.getOrDefault(emptyList())) } } }.awaitAll()
        if (monitors.all { it.third.isEmpty() }) return@coroutineScope emptyList()
        val report = async { MonitoringReads.report(kube, MonitoringReads.scrapers(kube, ::versionOf, found)) }
        val selectService = monitors.any { (_, k, objs) -> Monitoring.selects(k) == "Service" && objs.isNotEmpty() }
        val services = if (!selectService) null else runCatching { kube.access.list(Listed.SERVICES) { kube.listMetadata(ResourceTypes.forKind("Service")!!, it) } }.getOrNull()
        val podLines = pods.state.value.value
        val nodeList = nodes.state.value.value
        val targets = report.await()
        withContext(Dispatchers.Default) {
          val now = Instant.now()
          val items =
            monitors.flatMap { (group, kind, objs) ->
              objs.mapNotNull { o ->
                val meta = o["metadata"] as? JsonObject
                val ns = (meta?.get("namespace") as? JsonPrimitive)?.contentOrNull.orEmpty()
                val name = (meta?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty()
                val picked =
                  when (Monitoring.selects(kind)) {
                    "Service" -> services?.let { s -> MonitoringPages.pickedCount(o, kind, s.map { it.namespace to it.labels }) }
                    "Pod" -> podLines?.let { p -> MonitoringPages.pickedCount(o, kind, p.map { it.namespace to it.meta.labels }) }
                    "Node" -> nodeList?.let { n -> MonitoringPages.pickedCount(o, kind, n.map { null to it.metadata.labels }) }
                    else -> null
                  }
                val mine = Monitoring.targetsOf(targets, group, kind, ns, name)
                MonitoringPages.scrapeTrouble(o, group, kind, picked, mine, now)?.let { t -> AttentionItem.Scrape(kind, group, ns, name, t.message, t.failing, empty = mine.none { it.down }, t.subjects) }
              }
            }
          val prometheus = items.filter { it.group == Monitoring.PROMETHEUS }.map { Triple(it.kind, it.namespace, it.name) }.toSet()
          items
            .filterNot { it.group == Monitoring.VM && MonitoringPages.CONVERTED[it.kind]?.let { k -> Triple(k, it.namespace, it.name) in prometheus } == true }
            .sortedWith(compareBy({ !it.failing }, { it.namespace }, { it.name }))
        }
      }
    }

  /**
   * The admission webhooks and policies of the cluster and how the Services of the webhooks
   * answer, for an object's page to say which ones its writes go through. A webhook that fails
   * closed loses its endpoints in a rollout or an outage, so the endpoints are read as often as
   * the workloads.
   */
  val admission: Resource<AdmissionRead> = Resource(scope, queue, poll = WORKLOAD_POLL) { AdmissionReads.read(kube(), ::versionOf) }

  /**
   * The Helm releases, from the names and labels of the objects that store them: no payload is
   * read. One revision is one object, so the list is read seldom. What [helmHistory] keeps of
   * revisions the list no longer holds is forgotten.
   */
  val helmReleases: Resource<HelmList> = Resource(scope, queue, poll = SLOW_POLL) { HelmReads.releases(kube()).also { helmHistory.keep(it.releases) } }

  /** The read Now makes of each integration it follows: Now reads those in use, and the cluster page names those the credentials refused. */
  val integrationReads: Map<IntegrationKind, Resource<*>> by lazy {
    mapOf(
      IntegrationKind.ALERTMANAGER to alerts,
      IntegrationKind.ARGO_CD to argoApps,
      IntegrationKind.ROOK_CEPH to cephClusters,
      IntegrationKind.CERT_MANAGER to certificates,
      IntegrationKind.CLOUDNATIVE_PG to databaseTrouble,
      IntegrationKind.VERTICAL_POD_AUTOSCALER to vpaTrouble,
      IntegrationKind.FLUX to fluxTrouble,
      IntegrationKind.VELERO to velero,
      IntegrationKind.KOPIUR to kopiur,
      IntegrationKind.KARPENTER to karpenterTrouble,
      IntegrationKind.CLUSTER_AUTOSCALER to autoscalerTrouble,
      // One read covers both operators.
      IntegrationKind.PROMETHEUS_OPERATOR to scrapeTrouble,
      IntegrationKind.VM_OPERATOR to scrapeTrouble,
      IntegrationKind.HELM to helmReleases,
    ) + moduleTrouble
  }

  /** The integrations of [inUse] whose read the credentials refused, as far as this connection read them; no read is made for it. */
  fun refusedIntegrations(inUse: Set<IntegrationKind>): Flow<List<IntegrationKind>> {
    val followed = integrationReads.filterKeys { it in inUse }.toList()
    if (followed.isEmpty()) return flowOf(emptyList())
    return combine(followed.map { (kind, read) -> read.last.map { kind.takeIf { _ -> it.refused } } }) { it.filterNotNull() }
  }

  /**
   * What [revision] of a release stores beyond its labels (chart, notes, objects, values), read
   * when a page asks for it and kept in memory only, like any keyed read: values may hold
   * credentials. Its chart goes to [helmHistory]. Every read of a release payload goes through
   * here or through [helmHistory].
   */
  fun helmPayload(revision: HelmRevision): Resource<HelmPayload> =
    read("helm|${revision.storage}|${revision.namespace}|${revision.name}|${revision.revision}", SLOW_POLL) { HelmReads.payload(kube(), revision).also { helmHistory.learned(revision, it) } }

  /**
   * The chart of every revision of the releases, for their histories: the older revisions of a
   * release are read once, behind every other read, and only their chart is kept, in memory and
   * in the cluster's Helm snapshot.
   */
  val helmHistory =
    HelmHistory(queue, load = { helmSnapshots.read(key)?.charts }, save = { helmSnapshots.write(key, HelmSnapshot(it)) }, read = { HelmReads.payload(kube(), it) })

  private fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

  /**
   * The PersistentVolumeClaims that wait for a volume nothing will bring. The StorageClasses,
   * which tell a claim that waits for its first pod from one that is stuck, are read only when
   * a claim is Pending.
   */
  val pendingClaims: Resource<List<AttentionItem>> =
    Resource(scope, queue) {
      val kube = kube()
      val claims = kube.access.list(Listed.CLAIMS) { namespace -> kube.get(KubeClient.collection("/api/v1", "persistentvolumeclaims", namespace) + "?resourceVersion=0", ClaimList.serializer()).items }
      if (claims.none { it.status.phase == "Pending" }) return@Resource emptyList()
      val classes =
        try {
          kube.get("/apis/storage.k8s.io/v1/storageclasses?resourceVersion=0", StorageClassList.serializer()).items
        } catch (_: KubeApiException) {
          null
        }
      withContext(Dispatchers.Default) { Attention.claims(claims, classes, Instant.now()) }
    }

  /**
   * How full the volumes of the bound claims are, from each kubelet's `stats/summary` through
   * the API server (`nodes/proxy`, get): what Now and a claim's page show of a fill, with a
   * metrics store or without. It costs a call per ready node, so it is read seldom, and no node
   * is asked while no claim is bound.
   */
  val volumeUse: Resource<VolumeUse> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val kube = kube()
      // Claims the credentials may not list are told as refused, in gray on a claim's page, not as a failed read.
      val claims =
        try {
          kube.access.list(Listed.CLAIMS) { namespace -> kube.get(KubeClient.collection("/api/v1", "persistentvolumeclaims", namespace) + "?resourceVersion=0", ClaimList.serializer()).items }
        } catch (_: ListRefusedException) {
          return@Resource VolumeUse(refused = true)
        }
      val bound = claims.filter { it.status.phase == "Bound" }
      if (bound.isEmpty()) return@Resource VolumeUse()
      // Without the nodes no kubelet can be asked: told as refused, as the claim's page says.
      val nodes =
        try {
          kube.access.list(Listed.NODES) { kube.listNodes().items }
        } catch (_: ListRefusedException) {
          emptyList()
        }
      val ready = nodes.filter { it.isReady }.map { it.metadata.name }.sorted()
      if (nodes.isNotEmpty() && ready.isEmpty()) return@Resource VolumeUse(unread = nodes.map { it.metadata.name }.sorted())
      VolumeStats.read(kube, ready, bound)
    }

  /** Active alerts, silenced and inhibited ones included, of the Alertmanager in use. */
  val alerts: Resource<Pair<Integration, List<AmAlert>>> =
    Resource(scope, queue) {
      val kube = kube()
      val am = alertmanager(kube)
      am to Integrations.alerts(kube, am)
    }

  /**
   * What the rule engines found say of their alerting rules, vmalert, Mimir's ruler and
   * Prometheus: one item when rules fail to evaluate or an engine in use does not answer, null
   * when all evaluate or none is found. An engine that is switched off only counts when it
   * answers.
   */
  val alertRules: Resource<AttentionItem.AlertRules?> =
    Resource(scope, queue, poll = SLOW_POLL) {
      val kube = kube()
      val inUse = integrations.of(key, kube)
      val asked = inUse.ruleEngines().map { it to runCatching { rulesOf(kube, it) } }
      asked.forEach { (_, said) -> (said.exceptionOrNull() as? CancellationException)?.let { throw it } }
      val items = asked.mapNotNull { (engine, said) -> said.getOrNull()?.takeIf { it.total > 0 || inUse.isEnabled(engine) } }
      // An engine that could not be read is told when no other one has anything to say.
      if (items.isEmpty()) asked.firstOrNull { (engine, said) -> said.isFailure && inUse.isEnabled(engine) }?.second?.exceptionOrNull()?.let { throw it }
      Attention.alertRules(items)
    }

  /** What [engine] says of its alerting rules, null when all evaluate. */
  private suspend fun rulesOf(kube: KubeClient, engine: Integration): AttentionItem.AlertRules? {
    val reply =
      try {
        kube.get(engine.service!!.proxyPath(engine.pathPrefix + "/api/v1/rules?type=alert"), RulesReply.serializer(), engine.headers)
      } catch (e: KubeApiException) {
        // A Mimir reached at its query frontend has no ruler behind that Service.
        if (e.code == 404 && engine.kind == IntegrationKind.MIMIR) return null
        // The proxy answers 502 to 504 when nothing behind the service takes the call.
        if (e.code in 502..504) return AttentionItem.AlertRules(engine.kind.title, 0, 0, e.message) else throw e
      }
    return withContext(Dispatchers.Default) { Attention.alertRules(engine.kind.title, reply.data.groups) }
  }

  /** Every silence the Alertmanager in use keeps, expired ones included until it forgets them. */
  val silences: Resource<List<AmSilence>> =
    Resource(scope, queue) {
      val kube = kube()
      Integrations.silences(kube, alertmanager(kube))
    }

  private suspend fun alertmanager(kube: KubeClient): Integration = integrations.of(key, kube).active(IntegrationKind.ALERTMANAGER) ?: refuse(txt(R.string.error_no_alertmanager))

  /** Looks for the integrations of this cluster again; fails unless it is the one in use. */
  suspend fun discover(priority: Priority): List<Integration> = call(priority) { integrations.discover(key, it) }

  /**
   * The request [write] is to the Alertmanager in use, sent when [send] with [proof]:
   * Alertmanager has no dry run, so the other case only builds it to be shown. Passes the same
   * gate as [write]: refused, shown or sent, on a read-only cluster.
   */
  suspend fun alertWrite(write: AlertWrite, send: Boolean, proof: Proof?): Sent =
    gate.write(dryRun = !send, proof = proof) {
      val kube = kube()
      val request = Silences.request(alertmanager(kube), write)
      if (send) kube.writes.toService(request) else request
    }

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
      // Null for a kind the cluster does not serve (no Gateway API, say).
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
    return known?.find(kind, group) ?: known?.resolve(kind, group)
  }

  /**
   * The Services of [namespace] by their selector, for the pages of pods and workloads to link
   * those in front of them: one light read shared by every page of the namespace.
   */
  fun serviceSelectors(namespace: String): Resource<List<ServiceSelector>> = read("services|$namespace", SLOW_POLL) { kube().serviceSelectors(namespace) }

  /** What each pod of [namespace] reads (ConfigMaps, Secrets, claims), by pod, read while a `uses:` search shows it. */
  fun podRefs(namespace: String): Resource<Map<String, List<Ref>>> = read("pod-refs|$namespace") { TemplateRefs.byPod(kube().raw("/api/v1/namespaces/$namespace/pods"), namespace) }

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
      val each = kube.access.list(Listed(type)) { ns -> listOf(CustomKinds.readPages(KubeClient.collection(prefix, type.plural, ns), budget = budget) { kube.raw(it) }) }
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
   * Any other object of [type] is watched alone: an Argo CD app while a refresh or a sync of it
   * is in flight.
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
   * whether its clock is in sync, an upgrade staged. Three resources, each admitted by
   * [TalosGate] through the catalog; a type the machines do not define is left out.
   */
  fun talosHealth(node: String?): Resource<MachineHealth> =
    read("talos|health|$node", SLOW_POLL) {
      val catalog = talosCatalog.state.value.value ?: readTalosCatalog()
      talosCall { FleetHealth.read { type, id -> catalog.find(type)?.takeIf { TalosGate.locked(it) == null }?.let { talos().get(it.defaultNamespace, it.type, id, node) } } }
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

  /** The alarms etcd raises (NOSPACE, CORRUPT), as the control plane at [node] lists them: one call, whatever the member count. */
  fun etcdAlarms(node: String?): Resource<List<String>> = read("talos|etcd-alarms|$node", SLOW_POLL) { talosCall { talos().etcdAlarms(node) } }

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

  /** A Helm release's payload holds its values, secrets often: it is not kept once dropped. */
  private val reads = KeyedReads(holds = { !it.startsWith("helm|") })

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
      veleroFiles.value = emptyMap()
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

    /** How long a DownloadRequest is waited for, as the velero command line waits, and how often it is asked. */
    private const val VELERO_LINK_WAIT = 60_000L
    private const val VELERO_LINK_POLL = 500L

    /** How long the storage location gets to answer: a host the phone cannot reach fails fast. */
    private const val VELERO_CONNECT_S = 5L
    private const val VELERO_READ_S = 60L

    /** The most of a storage location's refusal told. */
    private const val VELERO_ERROR_CHARS = 300

    /** How often the workloads' counts are read while shown: a shortfall counts only past [Attention.SHORT_GRACE]. */
    const val WORKLOAD_POLL = 2 * 60_000L

    /** CRDs come and go with installs, rarely. */
    const val CATALOG_POLL = 30 * 60_000L

    /** Watch events are gathered this long, as the events of the API server are. */
    private const val WATCH_BATCH = 300L

    /** A watch answers with what exists right away; past this it is taken for dead. */
    private const val WATCH_START = 10_000L

    /** gRPC PERMISSION_DENIED and UNIMPLEMENTED: asking again changes nothing. */
    private val WATCH_GIVEN_UP = setOf(7, 12)
  }
}
