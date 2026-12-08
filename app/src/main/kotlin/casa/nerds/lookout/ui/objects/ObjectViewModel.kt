package casa.nerds.lookout.ui.objects

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.deleteScope
import casa.nerds.lookout.kube.DeleteScope
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.data.followRollout
import casa.nerds.lookout.data.MonitoringReads
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindVersions
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.MonitoringContext
import casa.nerds.lookout.kube.MonitoringPages
import casa.nerds.lookout.kube.NamespaceScope
import kotlinx.coroutines.awaitAll
import casa.nerds.lookout.kube.VolumeFiles
import casa.nerds.lookout.kube.VolumeUser
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.Endpoint
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.IntegrationWrites
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.PodContainer
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.SchemaFields
import casa.nerds.lookout.kube.WorkloadWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.PodDeletion
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.TemplateRefs
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.Rollouts
import casa.nerds.lookout.kube.YamlView
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** A link from one object to another, shown as a chip. [target] null means "Machines". */
data class Link(val label: Txt, val name: String, val target: NavKey)

/** The ConfigMaps, Secrets and claims the pod spec of [obj] reads, as links to their pages. */
private fun templateLinks(obj: JsonObject, kind: String, namespace: String?): List<Link> =
  if (namespace == null) emptyList()
  else
    TemplateRefs.of(TemplateRefs.podSpec(obj, kind), namespace).map { r ->
      val label = when (r.kind) { "ConfigMap" -> R.string.link_cm; "Secret" -> R.string.link_secret; else -> R.string.link_pvc }
      Link(txt(label), r.name, ObjectKey(r.kind, r.namespace, r.name))
    }

data class ObjectDetail(
  val key: ObjectKey,
  val headline: Txt,
  val problem: Txt?,
  /** The headline needs a look: the page marks it amber (a pod stuck terminating). */
  val needsLook: Boolean = false,
  /** The Argo CD app that manages the object. */
  val gitOpsOwner: String?,
  /** The Flux object that manages it: its kind and name. */
  val fluxOwner: Pair<String, String>? = null,
  val links: List<Link>,
  val pod: KubePod?,
  /** The containers of a Pod, each with what its spec says and how it runs. */
  val containers: List<PodContainer> = emptyList(),
  val pods: List<KubePod>,
  /** spec.replicas of a workload, the starting point of a scale. */
  val replicas: Int?,
  val events: List<EventRow>,
  val yaml: String,
  /** Label and value rows of the overview: the kind's own first (a Service's ports), then age and owners. */
  val facts: List<Pair<Txt, Txt>> = emptyList(),
  val conditions: List<Condition> = emptyList(),
  val labels: Map<String, String> = emptyMap(),
  val annotations: Map<String, String> = emptyMap(),
  /** A Service's addresses, with the pods behind them. */
  val endpoints: List<Endpoint>? = null,
  /** The designed top of the overview for kinds Lookout knows. */
  val page: KindPage? = null,
  /** For the value of a row of [facts] that is a published address, what a browser opens. */
  val urls: Map<Txt, String> = emptyMap(),
  /** What can be done to an object of an integration, each a button. */
  val actions: List<WriteAction> = emptyList(),
  /** What the targeted edits start from; null when the object has no version to hold them to. */
  val edits: ObjectEdits.Source? = null,
  /** The rollout of a Deployment, a StatefulSet or a DaemonSet, as this read found it. */
  val rollout: Rollout? = null,
  /** The Deployment that owns a ReplicaSet: changes are made there, and the page offers none. */
  val managedBy: Ref? = null,
  /** The volume a PersistentVolumeClaim is bound to, and the pods whose node holds its files now. */
  val volume: ClaimVolume? = null,
  /** Where the object is read and deleted, and its uid, which holds a delete to it. */
  val path: String = "",
  val uid: String = "",
  /** Set once the object is asked to go: when its grace period ends (`metadata.deletionTimestamp`). */
  val deleting: String? = null,
  /** One line in the secondary color at the top of the Overview: a kind shown on the generic page because its version is not known to its designed one. */
  val note: Txt? = null,
  /** The ServiceMonitors, PodMonitors and VM scrapes that pick a Service or a Pod. */
  val scrapedBy: List<Entry> = emptyList(),
)

/** The PersistentVolume of a claim, by [name] (null while it is not bound), and the running pods that mount it. */
data class ClaimVolume(val name: String?, val users: List<VolumeUser>)

sealed interface ObjectUiState {
  data object Loading : ObjectUiState

  data class Failed(val failure: ReadFailure) : ObjectUiState

  /**
   * The object is not in the cluster any more. [logged] tells a pod or a workload, whose lines a
   * log store may have kept: [logs] opens them in the store named [store], both null without one.
   */
  data class Gone(val logs: LogsKey?, val store: String?, val logged: Boolean, val deleted: Boolean = false) : ObjectUiState

  data class Ready(val detail: ObjectDetail) : ObjectUiState
}

/** Reads one object, its events, and the objects it connects to, and passes on the changes asked for on its page. */
class ObjectViewModel(private val app: LookoutApplication, private val key: ObjectKey) : ViewModel() {

  private val _state = MutableStateFlow<ObjectUiState>(ObjectUiState.Loading)
  val state: StateFlow<ObjectUiState> = _state.asStateFlow()

  /** The cluster this object was read from. */
  var cluster: String? = null
    private set

  private var data: ClusterData? = null

  /** Whether that cluster is set read-only: the page dims what would change it, and the data layer refuses anyway. */
  val readOnly: StateFlow<Boolean> =
    combine(app.clusters.readOnly, app.clusters.selected) { keys, selected -> selected?.key in keys }
      .stateIn(viewModelScope, SharingStarted.Eagerly, app.clusters.selected.value?.key in app.clusters.readOnly.value)

  /** The plain fields of `spec` a form may offer for the object of [source], from the schema of its kind. */
  suspend fun schemaFields(source: ObjectEdits.Source): List<SchemaField> =
    source.type?.let { (data ?: throw TxtException(txt(R.string.error_no_cluster))).schemaFields(it) }.orEmpty()

  /** Sends [action] to the cluster this object was read from with [proof] of the device unlock, or checks it with a dry run. */
  suspend fun write(action: WriteAction, dryRun: Boolean, proof: Proof?): Sent {
    val sent = (data ?: throw TxtException(txt(R.string.error_no_cluster))).write(action, dryRun, proof)
    if (!dryRun && action is WriteAction.Delete) deleted = true
    return sent
  }

  /** What a delete of this object takes with it, for its sheet. */
  suspend fun deleteScope(d: ObjectDetail): DeleteScope = (data ?: throw TxtException(txt(R.string.error_no_cluster))).deleteScope(key.kind, key.group, key.namespace, key.name, d.uid, d.path)

  /** A delete was sent from this page: once the object is gone, the page says it was deleted here. */
  private var deleted = false

  private val _pulling = MutableStateFlow(false)

  /** A read a person pulled for is running. */
  val pulling: StateFlow<Boolean> = _pulling.asStateFlow()

  private var reading: Job? = null

  /** When the last read of the page started. */
  private var readAt = 0L

  /**
   * The label selector of the workload shown, as the first read found it (it does not change):
   * the reads after it ask for the workload's pods, ReplicaSets and revisions along with the object.
   */
  @Volatile private var knownSelector: Selector? = null

  /** A label selector as a query, null when it narrows nothing. */
  private data class Selector(val query: String?)

  /** The last read found a rollout that runs. */
  private val rolling = MutableStateFlow(false)

  /**
   * The rollout as a watch tells it, while one runs and the page collects this: nothing is
   * watched for a workload that rolls nothing, or behind a page that is not shown. Null when
   * there is none to follow; the page then shows what its last read found. The rest of the page
   * is read again as the rollout moves, [LIVE_GAP] ms apart at least, and once more when it ends.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  val rollout: StateFlow<Rollout?> =
    rolling
      .flatMapLatest { on ->
        val data = data
        val type = ResourceTypes.forKind(key.kind)
        val namespace = key.namespace
        if (!on || data == null || type == null || namespace == null) flowOf<Rollout?>(null)
        else
          flow<Rollout?> {
            var last: Rollout? = null
            emitAll(
              followRollout(key.kind, { data.workloadWatch(type, namespace, key.name) }).onEach {
                last = it
                if (System.currentTimeMillis() - readAt >= LIVE_GAP) poll()
              }
            )
            // A rollout that was followed to its end leaves a page to read again; a watch the cluster refused leaves the polling.
            if (last != null) refresh().join()
            rolling.value = false
          }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

  init {
    refresh()
  }

  /** Reads the object again at once, dropping a read already under way (it may predate a write). */
  fun refresh(): Job {
    reading?.cancel()
    return read().also { reading = it }
  }

  /** A pull: reads again and says so until the answer is shown. */
  fun pull() {
    _pulling.value = true
    viewModelScope.launch {
      try {
        refresh().join()
      } finally {
        _pulling.value = false
      }
    }
  }

  /** The periodic read: skipped while another read is still under way. */
  fun poll() {
    if (reading?.isActive != true) reading = read()
  }

  private fun read(): Job =
    viewModelScope.launch {
      readAt = System.currentTimeMillis()
      _state.value =
        try {
          val data = app.currentData() ?: throw TxtException(txt(R.string.error_no_cluster))
          cluster = app.clusters.selected.value?.context
          this@ObjectViewModel.data = data
          // Opened or pulled by a person: read ahead of background lists.
          // Decoding, the YAML and the kind's page of a large object stay off the main thread.
          // The kind is resolved before taking a turn: reading the catalog takes one of its own.
          val kind = data.kindOf(key.kind, key.group) ?: throw TxtException(key.group?.let { txt(R.string.error_kind_not_served_in, key.kind, it) } ?: txt(R.string.error_kind_not_served, key.kind))
          // A designed page reads its object in a version it knows; served only in others, the kind gets the generic page.
          val pick = KindVersions.pick(kind.type.group, kind.kind, kind.versions)
          val type = if (pick is KindVersions.Pick.Known) kind.type.copy(version = pick.version) else kind.type
          val found = app.integrations.found.value.orEmpty()
          val monitoring = found.any { it.kind == IntegrationKind.PROMETHEUS_OPERATOR || it.kind == IntegrationKind.VM_OPERATOR }
          val detail = data.call(Priority.USER) { withContext(Dispatchers.Default) { load(it, type, pick, found, monitoring) } }
          // The Argo app opens itself when its namespace is known from the shared list, else the list of apps.
          val apps = data.argoApps.state.value.value
          rolling.value = detail.rollout?.running == true
          ObjectUiState.Ready(
            detail.copy(links = detail.links.map { l -> if (l.label != APP_LINK) l else apps?.firstOrNull { it.metadata.name == l.name }?.let { a -> l.copy(target = ArgoAppKey(a.metadata.namespace, a.metadata.name)) } ?: l })
          )
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: KubeApiException) {
          if (e.code == 404) gone() else ObjectUiState.Failed(app.failure(e))
        } catch (e: Exception) {
          ObjectUiState.Failed(app.failure(e))
        }
    }

  /** What is left of an object the API server no longer has: for a pod or a workload, its lines in the log store. */
  private suspend fun gone(): ObjectUiState {
    val ns = key.namespace
    val logged = ns != null && key.group.isNullOrEmpty() && key.kind in LOGGED
    val store = if (logged) runCatching { data?.logStore() }.getOrNull()?.kind?.title else null
    return ObjectUiState.Gone(if (store != null && ns != null) LogsKey(ns, key.name, kind = key.kind, history = true) else null, store, logged, deleted)
  }

  /**
   * Reads the object of [type] in the version [pick] chose, and what its page shows around it.
   * [found] are the integrations of the cluster; [monitoring] says whether it runs the Prometheus
   * or the VictoriaMetrics operator, whose scrapes a Service's or a Pod's page names.
   */
  private suspend fun load(client: KubeClient, type: ResourceType, pick: KindVersions.Pick, found: List<Integration>, monitoring: Boolean): ObjectDetail = coroutineScope {
    val ns = key.namespace
    val scrapes =
      async {
        if (!monitoring || type.group.isNotEmpty() || (key.kind != "Service" && key.kind != "Pod")) emptyList()
        else
          Monitoring.SCRAPE_KINDS.flatMap { (group, kinds) -> kinds.filter { Monitoring.selects(it) == key.kind }.map { group to it } }
            .map { (group, kind) -> async { runCatching { MonitoringReads.list(client, group, kind).map { kind to it } }.getOrDefault(emptyList()) } }
            .awaitAll()
            .flatten()
      }
    // What a page needs that the object's namespace, kind and name are enough to ask for goes
    // out with the object, not after it: on a slow link each round trip saved shows the page sooner.
    val serviceList = async { if (ns != null && key.kind in WITH_SERVICES) runCatching { client.raw("/api/v1/namespaces/$ns/services") }.getOrNull() else null }
    val objectRead = async { client.raw(type.path(key.namespace, key.name)) }
    // A workload's pods, ReplicaSets and revisions carry the labels its selector picks: asked by
    // it, the answers hold the workload's own, not the whole namespace's. Its first read waits
    // for the object to know the selector; the next ones go out with it.
    val known = knownSelector
    val selector =
      async {
        when {
          key.kind !in SELECTED -> null
          known != null -> known.query
          else -> LabelSelectors.query(objectRead.await().path("spec", "selector")).also { knownSelector = Selector(it) }
        }
      }
    val bySelector: suspend () -> String = { selector.await()?.let { "?labelSelector=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty() }
    val workloadPods = async { if (ns != null && key.kind in SELECTED) selector.await()?.let { client.listPods(ns, it).items } else null }
    val replicaSetList = async { if (ns != null && key.kind == "Deployment") runCatching { client.raw("/apis/apps/v1/namespaces/$ns/replicasets" + bySelector()) }.getOrNull() else null }
    val revisionList = async { if (ns != null && (key.kind == "StatefulSet" || key.kind == "DaemonSet")) runCatching { client.raw("/apis/apps/v1/namespaces/$ns/controllerrevisions" + bySelector()) }.getOrNull() else null }
    val eventList = async { runCatching { client.eventsAbout(ns, key.kind, key.name).items }.getOrDefault(emptyList()) }
    // Whether a claim may grow is its StorageClass's to say, named on the claim.
    val expansion =
      async {
        if (key.kind != "PersistentVolumeClaim" || type.group.isNotEmpty()) return@async null
        val name = objectRead.await().path("spec", "storageClassName")?.str()
        val storageClass = if (name.isNullOrEmpty()) null else runCatching { client.raw("/apis/storage.k8s.io/v1/storageclasses/" + java.net.URLEncoder.encode(name, "UTF-8")) }.getOrNull()
        ObjectEdits.Expansion(name, storageClass?.let { (it.path("allowVolumeExpansion") as? JsonPrimitive)?.booleanOrNull ?: false })
      }
    val namespacePods = async { if (key.kind == "PersistentVolumeClaim" && ns != null) runCatching { client.listPods(ns).items }.getOrDefault(emptyList()) else emptyList() }
    val jobList = async { if (key.kind == "CronJob" && ns != null) runCatching { client.raw("/apis/batch/v1/namespaces/$ns/jobs") }.getOrNull() else null }
    val endpointSlices =
      async {
        if (key.kind == "Service" && ns != null)
          runCatching { client.raw("/apis/discovery.k8s.io/v1/namespaces/$ns/endpointslices?labelSelector=" + java.net.URLEncoder.encode("kubernetes.io/service-name=${key.name}", "UTF-8")) }.getOrNull()
        else null
      }
    val raw = objectRead.await()
    val uid = raw.path("metadata", "uid")?.str().orEmpty()
    val labels = raw.path("metadata", "labels")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
    val annotations = raw.path("metadata", "annotations")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
    val gitOps = argoApp(labels, annotations)

    var pod: KubePod? = null
    var pods: List<KubePod> = emptyList()
    var containers: List<PodContainer> = emptyList()
    val links = mutableListOf<Link>()
    var headline: Txt = raw(key.kind)
    var problem: Txt? = null
    var needsLook = false
    var replicas: Int? = null
    var volume: ClaimVolume? = null
    var facts: List<Pair<Txt, Txt>> = emptyList()
    var endpoints: List<Endpoint>? = null
    var page: KindPage? = null
    var replicaSets: List<JsonObject> = emptyList()
    var urls: Map<Txt, String> = emptyMap()
    var note: Txt? = null

    when (key.kind) {
      "Pod" -> {
        val p = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)
        pod = p
        containers = KindPages.podContainers(raw, p)
        problem = PodTrouble.of(p, EventFold.about(eventList.await(), uid))
        val now = Instant.now()
        headline = PodDeletion.said(p, now) ?: containersReady(p)
        needsLook = PodDeletion.stuck(p, now)
        val w = p.workload
        if (w.kind != "Pod") links += Link(raw(w.kind.lowercase()), w.name, ObjectKey(w.kind, w.namespace, w.name))
        p.spec.nodeName?.let { links += Link(txt(R.string.link_on), it, ObjectKey("Node", null, it)) }
        links += templateLinks(raw, key.kind, ns)
        links += services(serviceList.await(), ns, p.metadata.labels)
      }
      "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job" -> {
        val selected = workloadPods.await()
        if (selected != null && ns != null) {
          pods = ObjectLists.pods(selected)
          pods.forEach { links += Link(txt(R.string.link_pod), it.metadata.name, ObjectKey("Pod", ns, it.metadata.name)) }
          val templateLabels = raw.path("spec", "template", "metadata", "labels")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
          links += services(serviceList.await(), ns, templateLabels)
        }
        replicas = raw.path("spec", "replicas")?.int()
        val want = replicas ?: raw.path("status", "desiredNumberScheduled")?.int() ?: pods.size
        val ready = raw.path("status", "readyReplicas")?.int() ?: raw.path("status", "numberReady")?.int() ?: 0
        headline = readyOf(ready, want)
        problem = pods.firstNotNullOfOrNull { it.problem }?.let(::raw)
        // A Job that ended has no pod to be ready: its headline is how it ended.
        if (key.kind == "Job") {
          val ended = (raw.path("status", "conditions") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .firstOrNull { c -> c.path("status")?.str() == "True" && c.path("type")?.str() in setOf("Complete", "Failed") }
          when (ended?.path("type")?.str()) {
            "Complete" -> headline = txt(R.string.object_job_complete)
            "Failed" -> {
              headline = txt(R.string.state_failed)
              problem = problem ?: ended?.path("message")?.str()?.let(::raw)
            }
          }
        }
        page = when (key.kind) {
          "Job" -> KindPages.job(raw)
          "ReplicaSet" -> KindPages.replicaSet(raw)
          else -> KindPages.workload(raw, key.kind)
        }
        links += templateLinks(raw, key.kind, ns)
        // The revisions a Deployment can go back to.
        replicaSets = replicaSetList.await()?.get("items")?.let { it as? kotlinx.serialization.json.JsonArray }.orEmpty().mapNotNull { it as? JsonObject }
      }
      "Node" -> {
        // The page of a machine shows it: as kubectl words its state, with what the kubelet last said when it is not ready.
        page = KindPages.node(raw)
        val ready = (raw.path("status", "conditions") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.path("type")?.str() == "Ready" }
        val isReady = ready?.path("status")?.str() == "True"
        val cordoned = raw.path("spec", "unschedulable")?.str() == "true"
        headline = listOfNotNull(raw(if (isReady) "Ready" else "NotReady"), txt(R.string.page_cordoned).takeIf { cordoned }).joined(" · ")
        if (!isReady) problem = listOfNotNull(ready?.path("reason")?.str(), ready?.path("message")?.str()).joinToString(": ").ifEmpty { null }?.let(::raw)
      }
      "PersistentVolumeClaim" -> {
        val users = namespacePods.await().filter { p -> p.spec.volumes.any { it.persistentVolumeClaim?.claimName == key.name } }
        users.forEach { links += Link(txt(R.string.link_pod), it.metadata.name, ObjectKey("Pod", ns, it.metadata.name)) }
        page = KindPages.pvc(raw, users.map { it.metadata.name })
        volume = ClaimVolume(raw.path("spec", "volumeName")?.str()?.ifEmpty { null }, VolumeFiles.users(key.name, users))
        headline = page.stats.first().value
        if (raw.path("status", "phase")?.str() != "Bound") problem = txt(R.string.object_claim_not_bound)
      }
      "ConfigMap" -> page = KindPages.configMap(raw)
      "Secret" -> page = KindPages.secret(raw)
      "Ingress" -> page = KindPages.ingress(raw)
      "CronJob" -> {
        val jobs =
          jobList.await()?.get("items")?.let { it as? kotlinx.serialization.json.JsonArray }.orEmpty()
              .mapNotNull { it as? JsonObject }
              .filter { j -> (j.path("metadata", "ownerReferences") as? kotlinx.serialization.json.JsonArray).orEmpty().any { (it as? JsonObject)?.path("name")?.str() == key.name } }
              .sortedByDescending { it.path("metadata", "creationTimestamp")?.str() }
        page = KindPages.cronJob(raw, jobs)
        links += templateLinks(raw, key.kind, ns)
      }
      "Service" -> {
        facts = ObjectFacts.service(raw)
        urls = ObjectFacts.serviceUrls(raw)
        val selector = raw.path("spec", "selector")?.jsonObject.orEmpty()
        endpoints = endpointSlices.await()?.let { runCatching { ObjectFacts.endpoints(it) }.getOrNull() }?.let(ObjectLists::endpoints)
        val eps = endpoints.orEmpty()
        headline = if (eps.isEmpty()) txt(R.string.object_no_endpoint) else txt(R.string.object_endpoints_ready, eps.count { it.ready }, eps.size)
        // A selector that matches no ready pod is a Service that drops its traffic.
        if (selector.isNotEmpty() && endpoints != null && eps.none { it.ready }) problem = txt(R.string.object_service_no_ready_pod)
      }
      else -> {
        // Any other kind, CRDs included: the condition most kinds report, or else the phase.
        val conditions = (raw.path("status", "conditions") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val ready = conditions.firstOrNull { it.path("type")?.str() in STATUS_CONDITIONS }
        headline =
          ready?.let { c -> if (c.path("status")?.str() == "True") raw(c.path("type")?.str().orEmpty()) else txt(R.string.object_not_condition, c.path("type")?.str().orEmpty().lowercase()) }
            ?: raw(raw.path("status", "phase")?.str() ?: key.kind)
        if (ready != null && ready.path("status")?.str() != "True") problem = listOfNotNull(ready.path("reason")?.str(), ready.path("message")?.str()).joinToString(": ").ifEmpty { null }?.let(::raw)
        // Kinds of the integrations without a screen get their own page, with its reading of the state,
        // when the object is served in a version that page knows.
        if (pick is KindVersions.Pick.Unknown) note = txt(R.string.object_version_unknown, "${type.group}/${pick.served}")
        val around = if (pick is KindVersions.Pick.Unknown) null else monitoringContext(client, type, raw, found)
        around?.second?.let { selected ->
          pods = ObjectLists.pods(selected)
        }
        val designed =
          when {
            pick is KindVersions.Pick.Unknown -> null
            around != null -> MonitoringPages.of(type.group, key.kind, raw, around.first)
            else -> IntegrationPages.of(type.group, key.kind, raw, gateways = gateways(client, type, raw))
          }
        designed?.let { designed ->
          page = designed
          designed.headline?.let {
            headline = it
            problem = designed.problem
          }
          links += designed.links.map { (label, ref) -> Link(label, ref.name, ObjectKey(ref.kind, ref.namespace, ref.name, ref.group)) }
        }
      }
    }
    val deleting = raw.path("metadata", "deletionTimestamp")?.str()
    // A pod says it in its own words (PodDeletion); any other kind being deleted says since when and what holds it, as its state.
    if (deleting != null && key.kind != "Pod") headline = ObjectFacts.deleting(deleting, (raw.path("metadata", "finalizers") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, java.time.Instant.now())
    // A ReplicaSet of a Deployment is changed through it: its page links there and offers no change.
    val managedBy = if (key.kind == "ReplicaSet" && type.group == "apps") WorkloadWrites.controller(raw)?.takeIf { it.kind == "Deployment" } else null
    managedBy?.let { links.add(0, Link(raw(it.kind.lowercase()), it.name, ObjectKey(it.kind, it.namespace, it.name))) }
    val revisions = replicaSets.ifEmpty { revisionList.await()?.get("items")?.let { it as? kotlinx.serialization.json.JsonArray }.orEmpty().mapNotNull { it as? JsonObject } }
    // The banner names the owner either way; the link needs the Argo CD screens.
    if (app.integrations.active(IntegrationKind.ARGO_CD) != null) gitOps?.let { links += Link(APP_LINK, it, ArgoAppsKey) }
    if (app.integrations.active(IntegrationKind.HELM) != null) Helm.managing(annotations)?.let { (namespace, name) -> links += Link(txt(R.string.link_helm_release), name, HelmReleaseKey(namespace, name)) }

    val actions = WorkloadWrites.actions(type.group, key.kind, raw, revisions) + IntegrationWrites.actions(type.group, key.kind, raw, type.path(key.namespace, key.name))
    ObjectDetail(
      key = key,
      headline = headline,
      problem = problem,
      needsLook = needsLook,
      gitOpsOwner = gitOps,
      fluxOwner = fluxOwner(labels),
      links = links,
      pod = pod,
      containers = containers,
      pods = pods,
      replicas = replicas,
      volume = volume,
      events = EventFold.rows(EventFold.about(eventList.await(), uid), warningsOnly = false, foldRepeats = true),
      yaml = YamlView.render(raw),
      facts = facts + ObjectFacts.general(raw, headline = headline, containerRows = containers.any { it.status != null }),
      conditions = ObjectFacts.conditions(raw),
      labels = ObjectFacts.labels(raw),
      annotations = ObjectFacts.annotations(raw),
      endpoints = endpoints,
      page = page?.let { it.copy(entries = ObjectLists.entries(it.entries)) },
      urls = urls,
      rollout = if (type.group == "apps") Rollouts.of(key.kind, raw, replicaSets) else null,
      path = type.path(key.namespace, key.name),
      uid = uid,
      deleting = deleting,
      managedBy = managedBy,
      actions = actions,
      note = note,
      scrapedBy = if (type.group.isEmpty()) MonitoringPages.scrapedBy(raw, key.kind, scrapes.await()) else emptyList(),
      edits =
        raw.path("metadata", "resourceVersion")?.str()?.takeIf { managedBy == null }?.let {
          ObjectEdits.Source(type.path(key.namespace, key.name), it, raw, ObjectEdits.kinds(type.group, key.kind), type, SchemaFields.taken(actions, type.group, key.kind), expansion.await())
        },
    )
  }

  /** The Gateways an HTTPRoute names as parents, for the scheme and port its hostnames open on. One that cannot be read is left out. */
  private suspend fun gateways(client: KubeClient, type: ResourceType, route: JsonObject): List<JsonObject> = coroutineScope {
    if (type.group != IntegrationPages.GATEWAY || key.kind != "HTTPRoute") return@coroutineScope emptyList()
    // A Gateway is served in the version its routes are.
    val gateway = type.copy(kind = "Gateway", plural = "gateways")
    (route.path("spec", "parentRefs") as? kotlinx.serialization.json.JsonArray).orEmpty()
      .mapNotNull { it as? JsonObject }
      .filter { (it.path("kind")?.str() ?: "Gateway") == "Gateway" && (it.path("group")?.str() ?: IntegrationPages.GATEWAY) == IntegrationPages.GATEWAY }
      .mapNotNull { ref -> ref.path("name")?.str()?.let { (ref.path("namespace")?.str() ?: key.namespace) to it } }
      .distinct()
      .map { (namespace, name) -> async { runCatching { client.raw(gateway.path(namespace, name)) }.getOrNull() } }
      .mapNotNull { it.await() }
  }

  /**
   * What the page of a monitoring kind reads around its object, with the pods of a server; null
   * for any other kind. A monitor reads what its selector picks and the targets of the scrapers;
   * a server the objects it may select, its pods and its claims; a VMAuth its VMUsers. A read
   * that fails leaves its part out.
   */
  private suspend fun monitoringContext(client: KubeClient, type: ResourceType, obj: JsonObject, found: List<Integration>): Pair<MonitoringContext, List<KubePod>?>? = coroutineScope {
    val group = type.group
    val kind = key.kind
    val ns = key.namespace
    if (group != Monitoring.PROMETHEUS && group != Monitoring.VM) return@coroutineScope null
    if (Monitoring.SCRAPE_KINDS[group]?.contains(kind) == true) {
      val report = async { runCatching { MonitoringReads.report(client, MonitoringReads.scrapers(client, found)) }.getOrNull() }
      val picked =
        async {
          val selects = Monitoring.selects(kind) ?: return@async null
          val selector = LabelSelectors.query(obj.path("spec", "selector"))
          runCatching {
              val candidates =
                when (selects) {
                  "Node" -> MonitoringReads.selected(client, "/api/v1/nodes", selector)
                  else -> {
                    val plural = if (selects == "Service") "services" else "pods"
                    when (val scope = Monitoring.scope(obj)) {
                      is NamespaceScope.Own -> MonitoringReads.selected(client, KubeClient.collection("/api/v1", plural, scope.namespace), selector)
                      is NamespaceScope.Named -> scope.names.flatMap { n -> runCatching { MonitoringReads.selected(client, KubeClient.collection("/api/v1", plural, n), selector) }.getOrDefault(emptyList()) }
                      NamespaceScope.Any -> client.access.list(Listed("", plural)) { n -> MonitoringReads.selected(client, KubeClient.collection("/api/v1", plural, n), selector) }
                    }
                  }
                }
              MonitoringPages.picked(obj, kind, candidates)
            }
            .getOrNull()
        }
      return@coroutineScope MonitoringContext(picked = picked.await(), report = report.await()) to null
    }
    if (group == Monitoring.PROMETHEUS && MonitoringPages.selectors(kind).isNotEmpty()) {
      val selector = MonitoringPages.podSelector(kind, obj)
      val pods = async { if (ns == null) null else runCatching { client.listPods(ns, selector).items }.getOrNull() }
      val claims = async { if (ns == null) emptyList() else runCatching { MonitoringReads.selected(client, "/api/v1/namespaces/$ns/persistentvolumeclaims", selector).mapNotNull { it.path("metadata", "name")?.str() }.sorted() }.getOrDefault(emptyList()) }
      val namespaces = async { MonitoringReads.namespaceLabels(client) }
      val candidates = MonitoringPages.selectors(kind).map { (k, _, _) -> async { k to runCatching { MonitoringReads.list(client, group, k) }.getOrDefault(emptyList()) } }.awaitAll().toMap()
      val running = pods.await()
      val version = running?.firstNotNullOfOrNull { it.metadata.labels["app.kubernetes.io/version"] }?.let { if (it.startsWith("v")) it else "v$it" }
      return@coroutineScope MonitoringContext(selections = MonitoringPages.selections(kind, obj, candidates, namespaces.await()), claims = claims.await(), runningVersion = version) to running
    }
    if (group == Monitoring.VM && kind == "VMAuth") {
      val users = async { runCatching { MonitoringReads.list(client, group, "VMUser") }.getOrDefault(emptyList()) }
      return@coroutineScope MonitoringContext(selections = listOf(MonitoringPages.vmAuthSelection(obj, users.await(), MonitoringReads.namespaceLabels(client)))) to null
    }
    if (MonitoringPages.of(group, kind, obj) != null) MonitoringContext() to null else null
  }

  companion object {
    /** The least time between two reads of a page whose rollout moves. */
    private const val LIVE_GAP = 5_000L

    /** The kinds whose pods write logs under a name a log store can be asked for. */
    private val LOGGED = setOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /** The kinds whose page lists the pods their label selector picks. */
    private val SELECTED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /** The kinds whose page links the Services in front of their pods. */
    private val WITH_SERVICES = setOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /**
     * How many pods of a workload are ready, of how many it wants. During a surge more are ready
     * than wanted: the headline then says all are, and the rollout block tells new pods from old.
     */
    fun readyOf(ready: Int, want: Int): Txt = txt(R.string.object_ready_of, ready.coerceAtMost(want), want)

    /** A pod's headline: how many of its containers are ready, its sidecars counted as Kubernetes counts them. */
    fun containersReady(p: KubePod): Txt = p.readyContainers.let { (ready, of) -> txt(R.string.object_containers_ready, ready, of) }

    /** The label of the link to the Argo CD app that manages the object. */
    private val APP_LINK = txt(R.string.link_app)

    /** The Services of [list], a namespace's, whose selector matches [podLabels], as links. */
    fun services(list: JsonObject?, namespace: String?, podLabels: Map<String, String>): List<Link> {
      if (list == null || namespace == null || podLabels.isEmpty()) return emptyList()
      val items = (list["items"] as? kotlinx.serialization.json.JsonArray).orEmpty()
      return items.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val selector = obj.path("spec", "selector")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
        val name = obj.path("metadata", "name")?.str() ?: return@mapNotNull null
        if (selector.isNotEmpty() && selector.all { podLabels[it.key] == it.value }) Link(txt(R.string.link_svc), name, ObjectKey("Service", namespace, name)) else null
      }
    }

    /** Argo CD marks what it manages with a tracking annotation or the instance label. */
    fun argoApp(labels: Map<String, String>, annotations: Map<String, String>): String? =
      annotations["argocd.argoproj.io/tracking-id"]?.substringBefore(':')?.takeIf { it.isNotEmpty() }
        ?: labels["argocd.argoproj.io/instance"]

    /** Flux labels what a Kustomization applies and what a HelmRelease installs with the name of that object. */
    fun fluxOwner(labels: Map<String, String>): Pair<String, String>? =
      labels["kustomize.toolkit.fluxcd.io/name"]?.takeIf { it.isNotEmpty() }?.let { "Kustomization" to it }
        ?: labels["helm.toolkit.fluxcd.io/name"]?.takeIf { it.isNotEmpty() }?.let { "HelmRelease" to it }
  }
}

private fun JsonObject.path(vararg keys: String): JsonElement? {
  var current: JsonElement = this
  for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
  return current
}

private fun JsonElement.str(): String? = (this as? JsonPrimitive)?.contentOrNull

private fun JsonElement.int(): Int? = (this as? JsonPrimitive)?.intOrNull

/** Conditions that say whether an object of any kind is working, in the order they are looked for. */
private val STATUS_CONDITIONS = setOf("Ready", "Available", "Healthy", "Synced", "Established")
