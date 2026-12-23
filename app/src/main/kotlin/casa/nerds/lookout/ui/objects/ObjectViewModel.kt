package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.Crossplane
import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.data.Wait
import casa.nerds.lookout.data.Waiting
import casa.nerds.lookout.data.stronger
import casa.nerds.lookout.integrations.HelmModule
import casa.nerds.lookout.integrations.RookCephModule
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.Claim
import casa.nerds.lookout.kube.Replicas
import casa.nerds.lookout.kube.RolloutPhase
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.ui.components.pageScope
import casa.nerds.lookout.ui.integrations.argoRead
import casa.nerds.lookout.ui.integrations.cephRead
import casa.nerds.lookout.ui.integrations.helmRead
import kotlin.coroutines.EmptyCoroutineContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Held
import casa.nerds.lookout.data.ReachState
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailedException
import casa.nerds.lookout.data.ReadFailure
import kotlinx.coroutines.CancellationException
import casa.nerds.lookout.data.MetadataIndex
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.deleteScope
import casa.nerds.lookout.kube.DeleteScope
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.data.followRollout
import casa.nerds.lookout.data.MonitoringReads
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoDrift
import casa.nerds.lookout.integrations.ArgoProjectView
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.integrations.DesignedObjects
import casa.nerds.lookout.integrations.FluxDrift
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.AdmissionTarget
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.kube.view
import casa.nerds.lookout.kube.AutoscalerHold
import casa.nerds.lookout.kube.Autoscalers
import casa.nerds.lookout.kube.Budgets
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.Namespaces
import casa.nerds.lookout.kube.QuotaUse
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.Vpas
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.MonitoringContext
import casa.nerds.lookout.kube.MonitoringPages
import casa.nerds.lookout.kube.NamespaceScope
import casa.nerds.lookout.kube.VersionOf
import kotlinx.coroutines.awaitAll
import casa.nerds.lookout.kube.VolumeFiles
import casa.nerds.lookout.kube.VolumeUser
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.CustomKind
import casa.nerds.lookout.kube.CustomKinds
import casa.nerds.lookout.kube.KindSchemas
import casa.nerds.lookout.kube.SchemaVersion
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.Endpoint
import casa.nerds.lookout.kube.EndpointSlices
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.GatewayReads
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.kube.ForwardPorts
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.VeleroFile
import casa.nerds.lookout.kube.VeleroFiles
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.ScaleUpEvents
import casa.nerds.lookout.kube.IntegrationWrites
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Jobs
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.PodContainer
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.CronJobRuns
import casa.nerds.lookout.kube.CrossplanePages
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.NetworkPolicies
import casa.nerds.lookout.kube.PodInfo
import casa.nerds.lookout.kube.PodPolicies
import casa.nerds.lookout.kube.Policy
import casa.nerds.lookout.kube.NetworkPolicyPages
import casa.nerds.lookout.kube.ServiceSelector
import casa.nerds.lookout.kube.ServiceSelectors
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.SchemaFields
import casa.nerds.lookout.kube.WorkloadWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ObjectStates
import casa.nerds.lookout.kube.PodDeletion
import casa.nerds.lookout.kube.DeviceGroup
import casa.nerds.lookout.kube.NodeResources
import casa.nerds.lookout.kube.NodeRoom
import casa.nerds.lookout.kube.PodAsks
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.kube.ResourceUse
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.TemplateRefs
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.Rollouts
import casa.nerds.lookout.kube.YamlView
import casa.nerds.lookout.kube.InlineCredentials
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.navigation.FluxOwner
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.OwnerKind
import casa.nerds.lookout.navigation.Owners
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.builtIn
import casa.nerds.lookout.ui.integrations.ArgoFollower
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.GoneWays
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.store.DraftId
import casa.nerds.lookout.store.StoredCluster
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** A link from one object to another, shown as a chip. [target] null means "Machines". */
data class Link(val label: Txt, val name: String, val target: NavKey)

/**
 * [links], then the chip of [namespace], on every page of an object in one: last, as what is
 * around the object tells more of it. A link that opens the same page is left out.
 */
fun withNamespace(namespace: String?, links: List<Link>): List<Link> {
  val own = ObjectKey("Namespace", null, namespace ?: return links)
  return links.filter { it.target != own } + Link(txt(R.string.link_ns), namespace, own)
}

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
  /** The state of the object when it is not as expected: its glyph stands beside the name. */
  val health: PageHealth? = null,
  /** The Argo CD app that manages the object. */
  val gitOpsOwner: String?,
  /** What that app does with a live edit; null when the app could not be read. */
  val gitOpsDrift: ArgoDrift? = null,
  /** The Flux object that manages it. */
  val fluxOwner: FluxOwner? = null,
  /** What made the object through Crossplane, and whether it puts back a live edit. */
  val crossplaneOwner: Owner? = null,
  val crossplaneReverts: Boolean = false,
  /** Who owns the object, named by the banner at the top of its page, which opens it. */
  val owner: Owner? = null,
  /** What that Flux object does with a live edit; null when it could not be read. */
  val fluxDrift: FluxDrift? = null,
  val links: List<Link>,
  val pod: KubePod?,
  /** The containers of a Pod, each with what its spec says and how it runs. */
  val containers: List<PodContainer> = emptyList(),
  val pods: List<KubePod>,
  /** What the pod, or a pod the workload makes, asks for; null on any other page. */
  val asks: PodAsks? = null,
  /** The devices given through claims: those of a pod or of the pods of a workload, or those a Node offers. */
  val devices: List<DeviceGroup> = emptyList(),
  /** What a Node has and what its pods may have of it; null on any other page. */
  val room: NodeRoom? = null,
  /** Why [pods] is empty when the credentials may not list the pods a workload or a budget picks: the page shows the rest. */
  val podsRefused: ReadFailure? = null,
  /** Why the endpoints of a Service could not be read: [endpoints] is then empty and says nothing. */
  val endpointsUnread: ReadFailure? = null,
  /** spec.replicas of a workload, the starting point of a scale. */
  val replicas: Int?,
  /** The events about the object and, for a workload, about its pods and ReplicaSets. */
  val events: List<EventRow>,
  /** Why the events could not all be read: [events] then holds those that were. */
  val eventsFailure: ReadFailure? = null,
  val yaml: String,
  /** [yaml] with the credentials it holds in clear masked, shown until a person asks for [yaml]; null when it holds none. */
  val maskedYaml: String? = null,
  /** Label and value rows of the overview: the kind's own first (a Service's ports), then age and owners. */
  val facts: List<Pair<Txt, Txt>> = emptyList(),
  val conditions: List<Condition> = emptyList(),
  /** The types of the [conditions] the page tells above their section ([ConditionReadings.told]). */
  val toldConditions: Set<String> = emptySet(),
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
  /** A Crossplane composite as read, which names what it is made of, for its Resources tab; null on any other page. */
  val composite: JsonObject? = null,
  /** A Flux Kustomization as read, whose inventory lists what it applied, for its Resources tab; null on any other page. */
  val kustomization: JsonObject? = null,
  /** The rollout of a Deployment, a StatefulSet or a DaemonSet, as this read found it. */
  val rollout: Rollout? = null,
  /** The Deployment that owns a ReplicaSet: changes are made there, and the page offers none. */
  val managedBy: Ref? = null,
  /** The newest Job a CronJob started, whose log its page opens. */
  val latestRun: String? = null,
  /** The volume a PersistentVolumeClaim is bound to, and the pods whose node holds its files now. */
  val volume: ClaimVolume? = null,
  /** Where the object is read and deleted, and its uid, which holds a delete to it. */
  val path: String = "",
  val uid: String = "",
  /** Set once the object is asked to go: when its grace period ends (`metadata.deletionTimestamp`). */
  val deleting: String? = null,
  /** The autoscalers and the disruption budgets of a workload, one row each, opening their pages. */
  val guards: List<Entry> = emptyList(),
  /**
   * The HorizontalPodAutoscaler that sets the replicas of a workload, which a scale fights; on
   * the page of an autoscaler, the autoscaler itself, whose range the page offers to change.
   */
  val autoscaler: AutoscalerHold? = null,
  /** The pods of a namespace that fail. */
  val failing: List<KubePod> = emptyList(),
  /** What a namespace's ResourceQuotas let it use, and how much of it is used. */
  val quotas: List<QuotaUse> = emptyList(),
  /** Lookout has a designed page for the kind, but not at the version the cluster serves: the page is the generic one, and says so. */
  val versionNote: Txt? = null,
  /** The ServiceMonitors, PodMonitors and VM scrapes that pick a Service or a Pod. */
  val scrapedBy: List<Entry> = emptyList(),
  /** The roles of an Argo CD AppProject, and which apps are in it. */
  val argoProject: ArgoProjectView? = null,
  /** An object of an integration whose Overview Lookout designed (an Argo CD app, a CephCluster, a Ceph pool), as read. */
  val designed: DesignedObject? = null,
  /** The network policies that pick a Pod; null where none could be read. */
  val policies: PodPolicies? = null,
  /** Why a Service cannot be forwarded whatever its pods do (no selector, no TCP port); null when it can or for any other kind. */
  val forwardBlock: Txt? = null,
  /** The admission webhooks and policies the object's writes go through; null when none applies or they could not be read. */
  val admission: AdmissionView? = null,
  /** The kind a CustomResourceDefinition defines, whose objects its Instances tab lists; null on any other page. */
  val customKind: CustomKind? = null,
  /** The versions of a CustomResourceDefinition with their schemas, for its Schema tab; null on any other page. */
  val schemas: List<SchemaVersion>? = null,
  /** The epoch of the cluster's schema shelf before this page was read ([ClusterData.schemaEpoch]): its [schemas] are kept only on that shelf. */
  val schemaEpoch: Int = 0,
  /** The page that explains the kind of the object, at the version it was read at. */
  val explain: ExplainKey? = null,
)

/** The uids an Events tab is about: the object's [uid], its [pods], and those of [replicaSets] it owns. */
internal fun madeUids(uid: String, pods: List<KubePod>, replicaSets: List<JsonObject>): Set<String> {
  val owned = replicaSets.filter { r -> (r.path("metadata", "ownerReferences") as? JsonArray).orEmpty().any { (it as? JsonObject)?.path("uid")?.str() == uid } }
  return (listOf(uid) + pods.map { it.metadata.uid } + owned.mapNotNull { it.path("metadata", "uid")?.str() }).filterTo(HashSet()) { it.isNotEmpty() }
}

/** The pods a workload's selector picks, or why they are not known: [refused] when the credentials may not list them. */
data class WorkloadPods(val pods: List<KubePod>?, val refused: ReadFailure?) {
  companion object {
    /**
     * The pods [list] reads, or its refusal: credentials that may read a workload but not the pods
     * of its namespace still get its page. Any other failure fails the read of the page.
     */
    suspend fun read(list: suspend () -> List<KubePod>): WorkloadPods =
      try {
        WorkloadPods(list(), null)
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        val failure = ReadFailure.of(e)
        if (failure.kind == FailureKind.FORBIDDEN) WorkloadPods(null, failure) else throw e
      }

    /**
     * The pods [list] reads, or their refusal, for a page whose pods are a part of it (a
     * namespace, a claim, a VPA, a monitoring operator's object). Credentials the cluster
     * refused, or none that reached it (a 401, a 403 for `system:anonymous`, a client
     * certificate refused), fail the read of the page, as on a workload's; any other failure
     * reads as none.
     */
    suspend fun readOrNone(list: suspend () -> List<KubePod>): WorkloadPods =
      try {
        read(list)
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        if (ReadFailure.of(e).kind in CREDENTIALS) throw e
        WorkloadPods(emptyList(), null)
      }

    /** The kinds of a read whose credentials the cluster refused or never got, a client certificate refused at the handshake too. */
    private val CREDENTIALS = setOf(FailureKind.CREDENTIALS, FailureKind.SIGN_IN, FailureKind.CERTIFICATE_ENDED, FailureKind.CLIENT_REFUSED, FailureKind.IMPERSONATION, FailureKind.ACT_AS_INVALID)
  }
}

/** The PersistentVolume of a claim, by [name] (null while it is not bound), and the running pods that mount it: null when the credentials may not list them. */
data class ClaimVolume(val name: String?, val users: List<VolumeUser>?)

sealed interface ObjectUiState {
  data object Loading : ObjectUiState

  data class Failed(val failure: ReadFailure) : ObjectUiState

  /**
   * The object is not in the cluster any more, [deleted] from this page or some other way.
   * [logged] tells a pod or a workload, whose lines a log store may have kept: [logs] opens them
   * in the store named [store], both null without one. [ways] lead to what is there: the one that
   * took its place, what made it, the others of its kind. [typed] is an edit of its YAML that was
   * typed and not sent, still kept.
   */
  data class Gone(val logs: LogsKey?, val store: String?, val logged: Boolean, val deleted: Boolean = false, val ways: List<Link> = emptyList(), val typed: DraftId? = null) : ObjectUiState

  /**
   * [problem] is why the last read failed while [detail], read at [since], stays on the page.
   * [gone] once the object left the cluster while the page showed it: the page keeps its last
   * state, and nothing on it can change the object any more.
   */
  data class Ready(val detail: ObjectDetail, val problem: ReadFailure? = null, val since: Instant? = null, val gone: Gone? = null) : ObjectUiState
}

/**
 * The page after a read that failed with [failure]: a page that showed the object keeps it, dated
 * by the read that showed it, and says why it is old; a page with nothing shows the failure.
 */
internal fun ObjectUiState.failedWith(failure: ReadFailure): ObjectUiState =
  if (this is ObjectUiState.Ready) if (gone != null) this else copy(problem = failure) else ObjectUiState.Failed(failure)

/** The page once the API server has the object no longer, as [gone] tells it: a page that showed the object keeps it, dated by the read that showed it. */
internal fun ObjectUiState.goneWith(gone: ObjectUiState.Gone): ObjectUiState = if (this is ObjectUiState.Ready) copy(problem = null, gone = gone) else gone

/** Whether the page of this object is held for a page opened again ([ClusterData.pages]): never a Secret's, which shows its values. */
internal val ObjectKey.holdable: Boolean
  get() = !(kind == "Secret" && group.isNullOrEmpty())

/** Whether this page is held for a page opened again: not a Secret's, nor one of a kind holding a credential in clear ([maskedYaml], `InlineCredentials`). */
internal val ObjectDetail.holdable: Boolean
  get() = key.holdable && maskedYaml == null

/** The page before its first read, opened on [held], the page its cluster held from an earlier visit, dated by that read; else unchanged. */
internal fun ObjectUiState.openedOn(held: Held.Value<Any>?): ObjectUiState {
  if (this !is ObjectUiState.Loading || held == null) return this
  val detail = held.value as? ObjectDetail ?: return this
  return ObjectUiState.Ready(detail, since = Instant.ofEpochMilli(held.readAt))
}

/** Reads one object, its events, and the objects it connects to, and passes on the changes asked for on its page. */
/**
 * The page of [key], its reads told to [page]. [atRest]: the layout opened it beside a list, not
 * the person, so its reads wait their turn with what is on screen instead of going ahead of the
 * list's own.
 */
class ObjectViewModel(private val app: LookoutApplication, private val key: ObjectKey, page: PageReads?, atRest: Boolean = false) : ViewModel(pageScope(page)) {

  private val priority = if (atRest) Priority.VISIBLE else Priority.USER

  private val _state = MutableStateFlow<ObjectUiState>(ObjectUiState.Loading)
  val state: StateFlow<ObjectUiState> = _state.asStateFlow()

  /** The cluster this object was read from. */
  var cluster: String? = null
    private set

  /** That cluster: a change opened from the page names it and goes to it, whatever the page reads since. */
  var target: StoredCluster? = null
    private set

  private var data: ClusterData? = null

  /** The plain fields of `spec` a form may offer for the object of [source], from the schema of its kind. */
  suspend fun schemaFields(source: ObjectEdits.Source): List<SchemaField> =
    source.type?.let { (data ?: throw TxtException(txt(R.string.error_no_cluster))).schemaFields(it) }.orEmpty()

  /** Sends [action] to the cluster this object was read from with [proof] of the device unlock, or checks it with a dry run. */
  suspend fun write(action: WriteAction, dryRun: Boolean, proof: Proof?): Sent = send(data ?: throw TxtException(txt(R.string.error_no_cluster)), action, dryRun, proof)

  /** [write] bound to [cluster], for a sheet that names it: the change goes there even if the page reads another cluster since. */
  fun writer(cluster: StoredCluster): suspend (WriteAction, Boolean, Proof?) -> Sent = writers.getOrPut(cluster.key) { { action, dryRun, proof -> send(app.data(cluster), action, dryRun, proof) } }

  /** One [writer] a cluster, so a sheet gets the same one at each composition. */
  private val writers = mutableMapOf<String, suspend (WriteAction, Boolean, Proof?) -> Sent>()

  private suspend fun send(data: ClusterData, action: WriteAction, dryRun: Boolean, proof: Proof?): Sent {
    val sent = data.write(action, dryRun, proof)
    if (!dryRun) writes++
    if (!dryRun && action is WriteAction.Delete) deleted = true
    return sent
  }

  /** Whether [file] was read lately enough to be shown again without a new request. */
  fun veleroFresh(file: VeleroFile): Boolean = data?.veleroFiles?.value?.get(file)?.let { System.currentTimeMillis() - it.at < VeleroFiles.FRESH_MS } == true

  /** What a delete of this object takes with it, for its sheet; a failed read throws it put in its kind. */
  suspend fun deleteScope(d: ObjectDetail): DeleteScope {
    val data = data ?: throw TxtException(txt(R.string.error_no_cluster))
    return try {
      data.deleteScope(key.kind, key.group, key.namespace, key.name, d.uid, d.path)
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      throw ReadFailedException(data.failure(e))
    }
  }

  /** A delete was sent from this page: once the object is gone, the page says it was deleted here. */
  private var deleted = false

  /** The changes sent from this page, and how many of them a read that ended had seen: the page waits for a read that shows the rest ([Wait.WRITE]). */
  @Volatile private var writes = 0
  @Volatile private var readWrites = 0

  private var reading: Job? = null

  /** When the last read of the page started. */
  private var readAt = 0L

  /**
   * The label selector of the workload shown, as the last read found it: the next one asks for
   * the workload's pods, ReplicaSets and revisions along with the object, and again when the
   * object came with another selector.
   */
  @Volatile private var knownSelector: Selector? = null

  /** A label selector as a query, null when it narrows nothing. */
  private data class Selector(val query: String?)

  /** The owners of the Jobs of the CronJob's namespace as last listed, and when: listed again only when a run may have been added since. */
  @Volatile private var knownRuns: Runs? = null

  private class Runs(val owners: Map<Pair<String, String>, String>, val readAt: Long)

  /** What [load] read, and where the Services in front of the pods go among its links: they come from a read shared by the namespace's pages. */
  /** [creates] is whether a workload creates pods now ([TemplateRefs.createsPods]): no other has a pod that a webhook could turn away. */
  private class Read(val detail: ObjectDetail, val podLabels: Map<String, String>?, val servicesAt: Int, val admissionObject: JsonObject? = null, val creates: Boolean = false)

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
        val type = key.builtIn?.let(ResourceTypes::forKind)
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

  /** The type the page was last read at: an Argo CD app is watched at it. */
  @Volatile private var servedType: ResourceType? = null

  /** What the page of an Argo CD app follows of it: a refresh asked here, an operation that runs. */
  val argo =
    ArgoFollower(
      viewModelScope,
      watch = {
        val data = data
        val type = servedType
        val namespace = key.namespace
        if (data == null || type == null || namespace == null) null else data.workloadWatch(type, namespace, key.name)
      },
      path = { servedType?.path(key.namespace, key.name) },
      reread = { soon -> if (!soon) refresh().join() else if (System.currentTimeMillis() - readAt >= LIVE_GAP) poll() },
      gap = LIVE_GAP,
    )

  init {
    reading = read()
    // The cluster can be reached again (a network found, the API server back): a page that could not be read is read at once, not at its next poll.
    viewModelScope.launch {
      val reach = app.currentData()?.reach ?: return@launch
      reach.state.drop(1).filter { it is ReachState.Reachable }.collect { if (_state.value.let { s -> s is ObjectUiState.Failed || (s as? ObjectUiState.Ready)?.problem != null }) refresh() }
    }
    // The cluster's cache was cleared (another identity, say): what the page holds goes, and it reads anew.
    viewModelScope.launch {
      val generation = app.currentData()?.generation ?: return@launch
      generation.drop(1).collect {
        _state.value = ObjectUiState.Loading
        refresh()
      }
    }
  }

  /** Reads the object again at once, dropping a read already under way (it may predate a write). */
  fun refresh(): Job {
    reading?.cancel()
    return read().also { reading = it }
  }

  /** A pull: reads again, its page waiting for it ([Wait.PERSON]). */
  fun pull() {
    services(data)?.refresh(Priority.USER)
    reading?.cancel()
    reading = read(Wait.PERSON)
  }

  /** The periodic read: skipped while another read is still under way. */
  fun poll() {
    if (reading?.isActive != true) reading = read()
  }

  /**
   * The page is on screen again: what it shows may be old by now (the device was locked, a log
   * was read), so it is read at once when a poll is due, and the page waits for that read as it
   * does for an overdue [Resource].
   */
  fun shownAgain() {
    val age = System.currentTimeMillis() - readAt
    if (readAt == 0L || age < Resource.POLL || reading?.isActive == true) return
    reading = read(Wait.OVERDUE.takeIf { age >= Resource.POLL + Resource.OVERDUE_SLACK })
  }

  /**
   * Reads the page. Its page waits for it ([Waiting]) when a person asked ([why]) or a change
   * was sent since the last read; the first read and the polls are not waited for.
   */
  private fun read(why: Wait? = null): Job =
    viewModelScope.launch(stronger(why, Wait.WRITE.takeIf { writes > readWrites })?.let(::Waiting) ?: EmptyCoroutineContext) {
      val seen = writes
      readAt = System.currentTimeMillis()
      val startedAt = readAt
      var follow: (() -> Unit)? = null
      var draft: DraftId? = null
      _state.value =
        try {
          app.clusters.awaitLoaded()
          val stored = app.clusters.selected.value ?: throw TxtException(txt(R.string.error_no_cluster))
          val data = app.data(stored)
          cluster = app.clusters.nameOf(stored)
          target = stored
          this@ObjectViewModel.data = data
          val schemaEpoch = data.schemaEpoch()
          val heldAt = openHeld(data)
          // Opened or pulled by a person: read ahead of background lists; a page at rest reads with the lists.
          // Decoding, the YAML and the kind's page of a large object stay off the main thread.
          // The kind is resolved before taking a turn: reading the catalog takes one of its own.
          val served = data.kindOf(key.kind, key.group)?.type ?: throw TxtException(key.group?.let { txt(R.string.error_kind_not_served_in, key.kind, it) } ?: txt(R.string.error_kind_not_served, key.kind))
          val at = KnownVersions.pageRead(served, data::versionOf)
          draft = DraftId(stored.key, at.type.path(key.namespace, key.name))
          val found = app.integrations.found.value.orEmpty()
          val monitoring = found.any { !it.unread && (it.kind == IntegrationKind.PROMETHEUS_OPERATOR || it.kind == IntegrationKind.VM_OPERATOR) }
          val policyTypes = if ((key.kind == "Pod" || key.kind == "Namespace") && key.group.isNullOrEmpty()) policyTypes(data) else emptyList()
          // The Services come from a read of their own, outside the page's turn of the queue: it takes one.
          val services = async { services(data)?.let { runCatching { it.current() }.getOrNull() } }
          // So do the admission checks of the cluster, shared by every object's page. An admission object's own page waits
          // for them; any other page shows those held and takes a newer read once it comes, without waiting for it.
          val ownAdmission = AdmissionPages.designs(at.type.group, key.kind)
          val admission = if (ownAdmission) async { runCatching { data.admission.current(priority) }.getOrNull() } else null
          val heldAdmission = data.admission.last.value.value
          // A namespace counts what it holds from Search's index, read first when no screen read it yet.
          val index = if (key.kind == "Namespace" && at.type.group.isEmpty()) data.metadata.last.value.value ?: data.metadata.refresh(priority).await().let { data.metadata.last.value.value } else null
          val call: suspend () -> Read = { data.call(priority) { withContext(Dispatchers.Default) { load(it, at.type, at.designed, data::versionOf, index, found, monitoring, policyTypes) } } }
          // A held page older than a poll says it is read again, as a shared read's page does.
          val overdue = heldAt != null && System.currentTimeMillis() - heldAt >= Resource.POLL + Resource.OVERDUE_SLACK && currentCoroutineContext()[Waiting] == null
          val read = if (overdue) withContext(Waiting(Wait.OVERDUE)) { call() } else call()
          val detail =
            admitted(read.detail.copy(links = read.detail.links.toMutableList().apply { addAll(read.servicesAt, services(services.await(), key.namespace, read.podLabels.orEmpty())) }, versionNote = at.note), read.admissionObject, admission?.await() ?: heldAdmission, at.type, data.catalog.last.value.value, read.podLabels.takeIf { key.builtIn in WORKLOADS }.also { admissionPods = it }, read.creates.also { admissionCreates = it })
          // The app that manages the object, from the shared list (read here when no screen has): its page opens from the
          // banner, else the list of apps, and its sync policy words the banner.
          val argoOn = app.integrations.active(IntegrationKind.ARGO_CD) != null
          val apps = if (detail.gitOpsOwner != null && argoOn) (data.argoRead.last.value.value ?: data.argoRead.current())?.of(ArgoModule)?.apps else null
          val argoApp = detail.gitOpsOwner?.let { Owners.owningApp(apps, it) }
          // A Helm release the annotations name is linked while Helm stores it (the shared list, read here when no screen has).
          // The link of an object that stores a revision stays: that object is Helm's record of the release, which owns nothing of it.
          val managing = Helm.managing(detail.annotations)?.let { (namespace, name) -> HelmReleaseKey(namespace, name) }
          val helm = if (managing != null && detail.links.any { it.target == managing }) (data.helmRead.last.value.value ?: data.helmRead.current())?.of(HelmModule) else null
          val links = detail.links.filter { l -> l.target != managing || Helm.stores(helm, managing.namespace, managing.name) }
          val owner = Owners.of(detail.gitOpsOwner, argoOn, apps, detail.fluxOwner, app.integrations.active(IntegrationKind.FLUX) != null, managing?.takeIf { m -> links.any { it.target == m } }, detail.crossplaneOwner)
          rolling.value = detail.rollout?.running == true
          servedType = at.type
          (detail.designed as? DesignedObject.Application)?.let { argo.saw(it.app) }
          val shown =
            detail.copy(
              // The banner is the link to the owner: no chip repeats it.
              links = if (owner?.kind == OwnerKind.HELM_RELEASE) links.filter { it.target != owner.target } else links,
              gitOpsDrift = argoApp?.drift,
              owner = owner,
              schemaEpoch = schemaEpoch,
            )
          if (shown.holdable) data.pages.keep(key.toString(), shown, startedAt)
          if (!ownAdmission) follow = { followAdmission(data, heldAdmission, at.type) }
          ObjectUiState.Ready(since = Instant.ofEpochMilli(startedAt), detail = shown)
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: KubeApiException) {
          if (e.code == 404) _state.value.goneWith(gone().copy(typed = draft?.takeIf { withContext(Dispatchers.IO) { YamlDrafts.typed(it) != null } })) else _state.value.failedWith(app.failure(e))
        } catch (e: Exception) {
          _state.value.failedWith(app.failure(e))
        }
      follow?.invoke()
      readWrites = maxOf(readWrites, seen)
    }

  /** The labels of the pods the workload shown creates, for the checks that turn them away; null for any other page. */
  @Volatile private var admissionPods: Map<String, String>? = null

  /** Whether the workload shown creates pods now, or only once a write makes it again. */
  @Volatile private var admissionCreates: Boolean = true

  /** The read of [followAdmission] on its way. */
  private var admissionFollow: Job? = null

  /**
   * Once [data]'s admission checks are newer than [held], those the page showed (read again
   * when older than their poll), the page shown takes them: the page's own read never waits for
   * that read, which lists six kinds and the endpoints of every webhook.
   */
  private fun followAdmission(data: ClusterData, held: AdmissionRead?, type: ResourceType) {
    admissionFollow?.cancel()
    admissionFollow =
      viewModelScope.launch {
        val fresh =
          try {
            data.admission.current(priority)
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (e: Exception) {
            null
          }
        if (fresh == null || fresh === held) return@launch
        val shown = _state.value as? ObjectUiState.Ready ?: return@launch
        val view = withContext(Dispatchers.Default) { admissionView(fresh, type, shown.detail.labels, data.catalog.last.value.value, admissionPods, admissionCreates) }
        if (_state.value === shown) _state.value = shown.copy(detail = shown.detail.copy(admission = view))
      }
    }

  /**
   * [detail] with what admission says of it: the checks its writes go through, from [read]; or,
   * for an admission object ([obj]), its own page, with how the Services of its webhooks answer
   * and the kinds of [catalog] it catches.
   */
  private fun admitted(detail: ObjectDetail, obj: JsonObject?, read: AdmissionRead?, type: ResourceType, catalog: ApiCatalog?, podLabels: Map<String, String>? = null, creates: Boolean = true): ObjectDetail {
    if (obj != null) {
      val own = AdmissionPages.of(key.kind, obj, read, catalog?.kinds) ?: return detail
      return detail.copy(
        page = own.copy(entries = ObjectLists.entries(own.entries), lists = own.lists.map { l -> l.copy(entries = ObjectLists.entries(l.entries)) }),
        headline = own.headline ?: detail.headline,
        problem = own.problem,
        health = PageHealth.of(own.health, own.problem, false),
        links = detail.links + own.links.map { (label, ref) -> Link(label, ref.name, ObjectKey(ref.kind, ref.namespace, ref.name, ref.group)) },
      )
    }
    return detail.copy(admission = read?.let { admissionView(it, type, detail.labels, catalog, podLabels, creates) })
  }

  /**
   * The checks of [read] that apply to this object, with its [labels], and for a workload those
   * down that turn away its pods, which carry [podLabels], now or once it makes pods again when
   * it [creates] none now; null when none does.
   */
  private fun admissionView(read: AdmissionRead, type: ResourceType, labels: Map<String, String>, catalog: ApiCatalog?, podLabels: Map<String, String>?, creates: Boolean): AdmissionView? {
    val served = catalog?.kinds?.firstOrNull { it.type.group == type.group && it.type.plural == type.plural }?.versions
    val target = AdmissionTarget(type.group, type.version, type.plural, type.namespaced, key.namespace, key.name, labels, served = served)
    return read.view(target, podLabels, creates).takeIf { it.shows || it.ahead.isNotEmpty() }
  }

  /**
   * A page opened again opens on what [data] held of it ([ClusterData.pages]), dated by the read
   * that gave it, while it reads: a read that fails keeps it, as it keeps a page shown. The time
   * of that read; null when the page shows something already or nothing was held.
   */
  private fun openHeld(data: ClusterData): Long? {
    val held = data.pages[key.toString()]
    val opened = _state.value.openedOn(held)
    if (opened === _state.value) return null
    _state.value = opened
    return held?.readAt
  }

  /**
   * What is left of an object the API server no longer has: for a pod or a workload, its lines in
   * the log store, and for any the ways to what is still there. A rollout or an operation that was
   * followed on it ends here.
   */
  private suspend fun gone(): ObjectUiState.Gone {
    data?.pages?.take(key.toString())
    rolling.value = false
    argo.ended()
    knownSelector = null
    val ns = key.namespace
    val logged = ns != null && key.group.isNullOrEmpty() && key.kind in LOGGED
    val store = if (logged) runCatching { data?.logStore() }.getOrNull()?.kind?.title else null
    return ObjectUiState.Gone(if (store != null && ns != null) LogsKey(ns, key.name, kind = key.kind, history = true) else null, store, logged, deleted, goneWays())
  }

  /** The chips of a page whose object is gone. What made it is among the links of a page that showed it: it is looked for only on one that did not. */
  private suspend fun goneWays(): List<Link> {
    val data = data ?: return emptyList()
    val ns = key.namespace
    val shown = (_state.value as? ObjectUiState.Ready)?.detail
    val links = mutableListOf<Link>()
    if (ns != null && key.group.isNullOrEmpty() && key.kind == "Pod") {
      val pods = runCatching { data.pods.current(priority) }.getOrNull().orEmpty().map { it.asPod() }
      val workload = shown?.pod?.workload?.takeIf { it.kind != "Pod" } ?: GoneWays.workload(ns, key.name, pods)
      workload?.let { w ->
        GoneWays.replacement(w, key.name, shown?.pod?.metadata?.creationTimestamp, pods)?.let { links += Link(txt(R.string.link_replaced_by), it.metadata.name, ObjectKey("Pod", ns, it.metadata.name)) }
        if (shown == null) links += Link(raw(w.kind.lowercase()), w.name, ObjectKey(w.kind, w.namespace, w.name))
      }
    } else if (ns != null && key.group.isNullOrEmpty() && shown == null) {
      GoneWays.maker(key.kind, ns, key.name, data.metadata.last.value.value?.objects.orEmpty())?.let { links += Link(raw(it.kind.lowercase()), it.name, ObjectKey(it.kind, it.namespace, it.name)) }
    }
    // The others of its kind, where it was.
    links += Link(txt(R.string.link_others), listOfNotNull(key.kind, ns).joinToString(" · "), SearchKey(listOfNotNull(ns?.let { "ns:$it" }, Search.withKind("", key.kind).trim()).joinToString(" ") + " "))
    return links
  }

  /** The shared read of the Services of the object's namespace, for the kinds whose page links those in front of their pods. */
  private fun services(data: ClusterData?) = key.namespace?.takeIf { key.builtIn in WITH_SERVICES }?.let { data?.serviceSelectors(it) }

  /**
   * [designed] is false for a kind of an integration served at no version its designed page
   * knows: it gets the generic page and no action. [index] is Search's, for a namespace's counts.
   * [found] are the integrations of the cluster; [monitoring] says whether it runs the Prometheus
   * or the VictoriaMetrics operator, whose scrapes a Service's or a Pod's page names.
   * [policyTypes] are the kinds of network policy a pod's or a namespace's page asks for.
   */
  /** The page of [o], an owner of the object: in its namespace, unless its kind is of the whole cluster. */
  private suspend fun ownerKey(o: ObjectFacts.Owner): ObjectKey {
    // Without the catalog (offline, say) the owner is taken to be in the object's namespace, as nearly all are.
    val served =
      try {
        data?.kindOf(o.kind, o.group.orEmpty())?.type
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
    // A page of a built-in kind is keyed without its group.
    return ObjectKey(o.kind, key.namespace.takeIf { served?.namespaced != false }, o.name, o.group.takeIf { ResourceTypes.forKind(o.kind)?.group != o.group.orEmpty() })
  }

  /**
   * What made the object [raw] through Crossplane, and whether it puts back a live edit: the
   * composite, whatever its kind, or the provider's Object where no composite made that one.
   * Reads that Object, only for an object the provider wrote.
   */
  private suspend fun crossplaneOwner(client: KubeClient, raw: JsonObject): Pair<ObjectFacts.Owner, Boolean>? {
    Crossplane.composite(raw)?.let { return it to true }
    val name = Crossplane.objectOf(raw) ?: return null
    for (group in listOf(Crossplane.OBJECTS, Crossplane.CLUSTER_OBJECTS)) {
      val type = data?.kindOf(Crossplane.OBJECT, group)?.type ?: continue
      if (type.namespaced && key.namespace == null) continue
      val wrapper = runCatching { client.raw(type.path(key.namespace, name)) }.getOrNull() ?: continue
      if (Crossplane.holds(wrapper, key.kind, key.name)) return (Crossplane.composite(wrapper) ?: ObjectFacts.Owner(Crossplane.OBJECT, group, name)) to Crossplane.reverts(wrapper)
    }
    return null
  }

  private suspend fun load(client: KubeClient, type: ResourceType, designed: Boolean, versionOf: VersionOf, index: MetadataIndex?, found: List<Integration>, monitoring: Boolean, policyTypes: List<ResourceType>): Read = coroutineScope {
    val ns = key.namespace
    // The policies that could pick a pod: of its namespace, and those of the whole cluster. A namespace's page lists its own.
    val ofNamespace = key.kind == "Namespace" && type.group.isEmpty()
    val policyLists =
      policyTypes.filter { !ofNamespace || it.namespaced }.map { t ->
        async { runCatching { client.raw(listPath(t, if (ofNamespace) key.name else ns)) }.getOrNull()?.let { list -> items(list).mapNotNull { NetworkPolicies.read(t.group, t.kind, it) } } }
      }
    val podNamespace = async { if (ns != null && policyTypes.any { it.group != NetworkPolicies.KUBERNETES }) runCatching { client.raw("/api/v1/namespaces/$ns") }.getOrNull() else null }
    val scrapes =
      async {
        if (!monitoring || type.group.isNotEmpty() || (key.kind != "Service" && key.kind != "Pod")) emptyList()
        else
          Monitoring.SCRAPE_KINDS.flatMap { (group, kinds) -> kinds.filter { Monitoring.selects(it) == key.kind }.map { group to it } }
            .map { (group, kind) -> async { runCatching { MonitoringReads.list(client, versionOf, group, kind).map { kind to it } }.getOrDefault(emptyList()) } }
            .awaitAll()
            .flatten()
      }
    // What a page needs that the object's namespace, kind and name are enough to ask for goes
    // out with the object, not after it: on a slow link each round trip saved shows the page sooner.
    val objectRead = async { client.raw(type.path(key.namespace, key.name)) }
    // A workload's pods, ReplicaSets and revisions carry the labels its selector picks: asked by
    // it, the answers hold the workload's own, not the whole namespace's. Its first read waits
    // for the object to know the selector; the next ones go out with it.
    val known = knownSelector
    val selector =
      async {
        when {
          key.builtIn !in SELECTED -> null
          known != null -> known.query
          else -> LabelSelectors.query(objectRead.await().path("spec", "selector"))
        }
      }
    val selectorNow = async { if (key.builtIn in SELECTED) LabelSelectors.query(objectRead.await().path("spec", "selector")).also { knownSelector = Selector(it) } else null }
    suspend fun <T> selected(read: suspend (String?) -> T): T {
      val asked = selector.await()
      val answer = read(asked)
      val now = selectorNow.await()
      return if (now == asked) answer else read(now)
    }
    val bySelector: (String?) -> String = { s -> s?.let { "?labelSelector=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty() }
    val workloadPods = async { if (ns != null && key.builtIn in SELECTED) selected { by -> by?.let { s -> WorkloadPods.read { client.listPods(ns, s).items } } } else null }
    val replicaSetList = async { if (ns != null && key.builtIn == "Deployment") runCatching { selected { client.raw("/apis/apps/v1/namespaces/$ns/replicasets" + bySelector(it)) } }.getOrNull() else null }
    val revisionList = async { if (ns != null && (key.builtIn == "StatefulSet" || key.builtIn == "DaemonSet")) runCatching { selected { client.raw("/apis/apps/v1/namespaces/$ns/controllerrevisions" + bySelector(it)) } }.getOrNull() else null }
    val eventRead = async { runCatching { client.eventsAbout(ns, key.kind, key.name).items } }
    val eventsTab = async { tabEvents(client, objectRead, eventRead, workloadPods, replicaSetList) }
    // The autoscaler of a workload and the budgets over its pods; a cluster that does not let them be listed leaves them out.
    val autoscalerList = async { if (ns != null && key.kind in KubeWrites.SCALABLE && type.group == "apps") items(runCatching { client.raw("/apis/autoscaling/v2/namespaces/$ns/horizontalpodautoscalers") }.getOrNull()) else emptyList() }
    val budgetList = async { if (ns != null && key.kind in GUARDED && type.group == "apps") items(runCatching { client.raw("/apis/policy/v1/namespaces/$ns/poddisruptionbudgets") }.getOrNull()) else emptyList() }
    // A namespace's own page reads its pods, quotas and limit ranges.
    val namespaced = key.kind == "Namespace" && type.group.isEmpty()
    val namespacePodList = async { if (namespaced) WorkloadPods.readOrNone { client.listPods(key.name).items } else null }
    val quotaList = async { if (namespaced) items(runCatching { client.raw("/api/v1/namespaces/${key.name}/resourcequotas") }.getOrNull()) else emptyList() }
    val limitRangeList = async { if (namespaced) items(runCatching { client.raw("/api/v1/namespaces/${key.name}/limitranges") }.getOrNull()) else emptyList() }
    // The VerticalPodAutoscaler of a workload; a cluster without one, or that does not let them be listed, has none.
    val sizedByVpa = ns != null && type.group == "apps" && key.kind in VPA_TARGETS
    val vpaList = async { if (sizedByVpa) versionOf(Vpas.GROUP, Vpas.KIND)?.let { v -> items(runCatching { client.raw(Vpas.listPath(ns, v)) }.getOrNull()) }.orEmpty() else emptyList() }
    // A VPA's page compares its targets with the pods of its workload, and looks for an HPA that fights it.
    val vpaPage = type.group == Vpas.GROUP && key.kind == Vpas.KIND && ns != null
    val namespacePodsOfVpa = async { if (vpaPage) WorkloadPods.readOrNone { client.listPods(ns).items } else null }
    val hpaList = async { if (vpaPage) hpas(client, ns) else emptyList() }
    // Whether a claim may grow is its StorageClass's to say, named on the claim.
    val expansion =
      async {
        if (key.kind != "PersistentVolumeClaim" || type.group.isNotEmpty()) return@async null
        val name = objectRead.await().path("spec", "storageClassName")?.str()
        val storageClass = if (name.isNullOrEmpty()) null else runCatching { client.raw("/apis/storage.k8s.io/v1/storageclasses/" + java.net.URLEncoder.encode(name, "UTF-8")) }.getOrNull()
        ObjectEdits.Expansion(name, storageClass?.let { (it.path("allowVolumeExpansion") as? JsonPrimitive)?.booleanOrNull ?: false })
      }
    val namespacePods = async { if (key.kind == "PersistentVolumeClaim" && type.group.isEmpty() && ns != null) WorkloadPods.readOrNone { client.listPods(ns).items } else null }
    // A NodePool lists its NodeClaims; a node made by Karpenter links its NodeClaim, found among those of its NodePool.
    val claimList =
      async {
        val pool =
          when {
            designed && type.group == Karpenter.GROUP && key.kind == "NodePool" -> key.name
            key.kind == "Node" && type.group.isEmpty() -> objectRead.await().path("metadata", "labels", Karpenter.NODEPOOL_LABEL)?.str()
            else -> null
          } ?: return@async emptyList()
        val version = versionOf(Karpenter.GROUP, "NodeClaim") ?: return@async emptyList()
        items(runCatching { client.raw("/apis/${Karpenter.GROUP}/$version/nodeclaims?labelSelector=" + java.net.URLEncoder.encode("${Karpenter.NODEPOOL_LABEL}=$pool", "UTF-8")) }.getOrNull())
      }
    // The status of Cluster Autoscaler links the Deployment that runs it, in its namespace.
    val autoscalerDeployment =
      async {
        if (key.kind != "ConfigMap" || type.group.isNotEmpty() || key.name != ClusterAutoscaler.STATUS || ns == null) return@async null
        items(runCatching { client.raw("/apis/apps/v1/namespaces/$ns/deployments") }.getOrNull())
          .map { it.path("metadata", "name")?.str().orEmpty() to it.toString() }
          .firstOrNull { (name, text) -> "cluster-autoscaler" in name || "cluster-autoscaler" in text }
          ?.first
      }
    val jobList = async { if (key.builtIn == "CronJob" && ns != null) runCatching { cronJobRuns(client, ns, objectRead.await()) }.getOrNull() else null }
    val endpointSlices =
      async {
        if (key.builtIn != "Service" || ns == null) return@async null
        runCatching { versionOf(EndpointSlices.GROUP, "EndpointSlice")?.let { version -> client.raw(EndpointSlices.listPath(version, ns, key.name)) } }
      }
    val deviceReads = async { DeviceReads.read(key, objectRead.await()) { group, kind, path -> versionOf(group, kind)?.let { v -> runCatching { items(client.raw(path(v))) }.getOrNull() } } }
    val raw = objectRead.await()
    val uid = raw.path("metadata", "uid")?.str().orEmpty()
    val labels = raw.path("metadata", "labels")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
    val annotations = raw.path("metadata", "annotations")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
    val gitOps = Owners.argoApp(labels, annotations)
    val flux = Owners.flux(labels)
    // The Flux object that manages this one says by its spec what becomes of a live edit, and this one's marks may take it out.
    val fluxRead =
      async {
        val owner = flux ?: return@async null
        val group = if (owner.kind == "Kustomization") IntegrationPages.FLUX_KUSTOMIZE else IntegrationPages.FLUX_HELM
        val version = versionOf(group, owner.kind) ?: return@async null
        val plural = FluxDrift.plural(owner.kind) ?: return@async null
        val namespace = owner.namespace ?: ns ?: return@async null
        runCatching { client.raw(ResourceType(owner.kind, group, version, plural, true).path(namespace, owner.name)) }.getOrNull()?.let { FluxDrift.of(owner.kind, it, labels, annotations) }
      }

    // Argo CD and Flux mark what they apply themselves: Crossplane is looked for on the rest.
    val crossplaneRead = async { if (gitOps != null || flux != null) null else runCatching { crossplaneOwner(client, raw) }.getOrNull() }

    // By the kind and its group: a custom kind named as a built-in one is read as the other custom kinds are.
    val family =
      when (key.builtIn) {
        "Pod" -> ofPod(raw, eventRead, policyLists, podNamespace)
        "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job" -> ofWorkload(type, raw, workloadPods, eventRead, replicaSetList, autoscalerList, vpaList, budgetList)
        "PersistentVolumeClaim" -> ofClaim(raw, namespacePods)
        "CronJob" -> ofCronJob(raw, jobList)
        "Service" -> ofService(raw, endpointSlices)
        "Node" -> ofNode(raw, claimList)
        "HorizontalPodAutoscaler", "PodDisruptionBudget", "Namespace" -> ofNamespaced(client, type, raw, index, workloadPods, namespacePodList, quotaList, limitRangeList, policyLists)
        "ConfigMap" -> ofConfigMap(type, raw, autoscalerDeployment)
        "Secret" -> Family(raw(key.kind)).apply { page = KindPages.secret(raw) }
        "Ingress" -> Family(raw(key.kind)).apply { page = KindPages.ingress(raw) }
        else -> ofCustom(client, type, raw, designed, found, versionOf, claimList, namespacePodsOfVpa, hpaList)
      }
    val links = family.links
    val pods = family.pods
    val page = family.page
    var headline = family.headline
    var problem = family.problem
    var health = family.health
    var underWay = family.underWay
    val deleting = raw.path("metadata", "deletionTimestamp")?.str()
    // A pod says it in its own words (PodDeletion); any other kind being deleted says since when and what holds it, as its state.
    // A namespace is also held by the finalizers of its spec, which its controller clears once it is empty.
    val finalizers = listOfNotNull(raw.path("metadata", "finalizers"), raw.path("spec", "finalizers").takeIf { namespaced }).flatMap { (it as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { f -> (f as? JsonPrimitive)?.contentOrNull } }
    if (deleting != null && key.builtIn != "Pod") {
      val now = java.time.Instant.now()
      headline = ObjectFacts.deleting(deleting, finalizers, now)
      runCatching { java.time.Instant.parse(deleting) }.getOrNull()?.let { health = PageHealth.deletion(it, finalizers.isNotEmpty(), now) }
    }
    // A ReplicaSet of a Deployment is changed through it: its banner opens the Deployment, and its page offers no change.
    val managedBy = if (key.kind == "ReplicaSet" && type.group == "apps") WorkloadWrites.controller(raw)?.takeIf { it.kind == "Deployment" } else null
    val revisions = family.replicaSets.ifEmpty { revisionList.await()?.get("items")?.let { it as? kotlinx.serialization.json.JsonArray }.orEmpty().mapNotNull { it as? JsonObject } }
    val conditions = ObjectFacts.conditions(raw)
    // What made the object and keeps it (a claim of a database): a pod names its workload, a managed ReplicaSet has its banner.
    val crossplane = crossplaneRead.await()
    if (key.builtIn != "Pod" && managedBy == null && crossplane == null) {
      ObjectFacts.controller(raw)?.takeIf { o -> links.none { l -> (l.target as? ObjectKey)?.let { it.kind == o.kind && it.name == o.name } == true } }?.let { o ->
        links.add(0, Link(raw(o.kind.lowercase()), o.name, ownerKey(o)))
      }
    }
    if (app.integrations.active(IntegrationKind.HELM) != null) {
      Helm.managing(annotations)?.let { (namespace, name) -> links += Link(txt(R.string.link_helm_release), name, HelmReleaseKey(namespace, name)) }
      // A Secret or ConfigMap Helm keeps a revision in links to its release, whose page tells the revisions.
      Helm.storedRevision(raw, key.kind, type.group)?.let { r -> links += Link(txt(R.string.link_helm), Helm.storedName(r), HelmReleaseKey(r.namespace, r.name)) }
    }

    val actions = WorkloadWrites.actions(type.group, key.kind, raw, revisions) + if (designed) IntegrationWrites.actions(type.group, key.kind, raw, type.path(key.namespace, key.name)) else emptyList()
    val rollout = if (type.group == "apps") Rollouts.of(key.kind, raw, family.replicaSets) else null
    // The headline follows the rollout block: past its deadline it is broken, paused a look, running under way.
    when (rollout?.told) {
      RolloutPhase.FAILED -> {
        health = health ?: PageHealth.FAIL
        // With no pod to blame, what stopped it is told by its block.
        if (Attention.blamed(pods).isEmpty()) problem = null
      }
      RolloutPhase.PAUSED -> if (problem == null) health = health ?: PageHealth.WARN
      RolloutPhase.RUNNING -> underWay = true
      else -> Unit
    }
    val told = eventsTab.await()
    val detail = ObjectDetail(
      key = key,
      headline = headline,
      problem = problem,
      health = PageHealth.of(health, problem, underWay),
      gitOpsOwner = gitOps,
      fluxOwner = flux,
      fluxDrift = fluxRead.await(),
      crossplaneOwner = crossplane?.let { (o, _) -> Owner(OwnerKind.CROSSPLANE, o.name, ownerKey(o), o.kind) },
      crossplaneReverts = crossplane?.second == true,
      links = links,
      pod = family.pod,
      containers = family.containers,
      pods = pods,
      asks = key.builtIn?.takeIf { it == "Pod" || it in WORKLOADS }?.let { ResourceUse.asks(raw, it) },
      devices = deviceReads.await().groups(pods.mapTo(HashSet()) { it.metadata.name }),
      room = raw.takeIf { key.builtIn == "Node" }?.let(NodeResources::room),
      podsRefused = family.podsRefused,
      endpointsUnread = family.endpointsUnread,
      latestRun = family.latestRun,
      replicas = family.replicas,
      volume = family.volume,
      events = told.rows,
      eventsFailure = told.failure,
      // The credentials a kind holds in clear are masked until a person asks for the whole YAML.
      yaml = YamlView.render(raw, redact = !InlineCredentials.holds(raw)),
      maskedYaml = if (InlineCredentials.holds(raw)) YamlView.render(raw) else null,
      facts = family.facts + ObjectFacts.general(raw, headline = headline, containerRows = family.containers.any { it.status != null }, phaseTold = page?.phaseTold == true && deleting == null, linked = links.mapNotNullTo(HashSet()) { l -> (l.target as? ObjectKey)?.let { "${it.kind}/${it.name}" } }),
      conditions = conditions,
      toldConditions = ConditionReadings.told(conditions, problem?.let(Words::say), headline = health != null || underWay, rollout = rollout?.said != null),
      labels = ObjectFacts.labels(raw),
      annotations = ObjectFacts.annotations(raw),
      endpoints = family.endpoints,
      page = page?.let { it.copy(entries = ObjectLists.entries(it.entries), lists = it.lists.map { l -> l.copy(entries = ObjectLists.entries(l.entries)) }) },
      urls = family.urls,
      forwardBlock = family.forwardBlock,
      customKind = if (key.kind == "CustomResourceDefinition" && type.group == Deletes.CRD_GROUP) CustomKinds.of(raw) else null,
      schemas = if (key.kind == "CustomResourceDefinition" && type.group == Deletes.CRD_GROUP) KindSchemas.fromCrd(raw) else null,
      // A definition's page tells the schema of the kind it defines in its Schema tab, not that of definitions.
      explain = if (key.kind == "CustomResourceDefinition" && type.group == Deletes.CRD_GROUP) null else ExplainKey(key.kind, type.group.takeIf { it.isNotEmpty() }, type.version),
      rollout = rollout,
      path = type.path(key.namespace, key.name),
      uid = uid,
      deleting = deleting,
      policies = family.policies,
      argoProject = family.argoProject,
      designed = family.designedObject,
      guards = family.guards,
      autoscaler = family.autoscaler,
      failing = family.failing,
      quotas = family.quotas,
      managedBy = managedBy,
      actions = actions,
      scrapedBy = if (type.group.isEmpty()) MonitoringPages.scrapedBy(raw, key.kind, scrapes.await()) else emptyList(),
      edits =
        raw.path("metadata", "resourceVersion")?.str()?.takeIf { managedBy == null }?.let {
          ObjectEdits.Source(type.path(key.namespace, key.name), it, raw, ObjectEdits.kinds(type.group, key.kind), type, SchemaFields.taken(actions, type.group, key.kind), expansion.await())
        },
      composite = raw.takeIf { Crossplane.isComposite(it) },
      kustomization = raw.takeIf { type.group == IntegrationPages.FLUX_KUSTOMIZE && key.kind == "Kustomization" },
    )
    Read(detail, family.podLabels, family.servicesAt, raw.takeIf { AdmissionPages.designs(type.group, key.kind) }, creates = TemplateRefs.createsPods(raw, key.kind))
  }

  /** What a page says of a built-in kind that has a reading of its own; the defaults are those of any other kind. */
  private class Family(var headline: Txt) {
    var pod: KubePod? = null
    var pods: List<KubePod> = emptyList()
    var podsRefused: ReadFailure? = null
    var containers: List<PodContainer> = emptyList()
    val links = mutableListOf<Link>()
    var problem: Txt? = null
    var health: PageHealth? = null
    var underWay = false
    var facts: List<Pair<Txt, Txt>> = emptyList()
    var page: KindPage? = null
    var replicas: Int? = null
    var replicaSets: List<JsonObject> = emptyList()
    var guards: List<Entry> = emptyList()
    var autoscaler: AutoscalerHold? = null
    var volume: ClaimVolume? = null
    var latestRun: String? = null
    var endpoints: List<Endpoint>? = null
    var endpointsUnread: ReadFailure? = null
    var urls: Map<Txt, String> = emptyMap()
    var forwardBlock: Txt? = null
    var policies: PodPolicies? = null
    var failing: List<KubePod> = emptyList()
    var quotas: List<QuotaUse> = emptyList()
    var argoProject: ArgoProjectView? = null
    var designedObject: DesignedObject? = null

    /** The labels the Services in front of the pods are found by, and where among [links] those go. */
    var podLabels: Map<String, String>? = null
    var servicesAt = 0
  }

  private suspend fun ofPod(raw: JsonObject, eventRead: Deferred<Result<List<KubeEvent>>>, policyLists: List<Deferred<List<Policy>?>>, podNamespace: Deferred<JsonObject?>): Family {
    val ns = key.namespace
    val uid = raw.path("metadata", "uid")?.str().orEmpty()
    return Family(raw(key.kind)).apply {
      var coming = false
      val p = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)
      pod = p
      containers = KindPages.podContainers(raw, p)
      val about = EventFold.about(eventRead.await().getOrDefault(emptyList()), uid)
      problem = PodTrouble.of(p, about)
      // A pod that waits for a node says what a node autoscaler did about it: room coming under the
      // facts, room refused with what is wrong.
      if (p.isUnschedulable) {
        ScaleUpEvents.last(about)?.let { ScaleUpEvents.said(it.reason, it.message) }?.let { word ->
          coming = word.coming
          if (word.coming) facts = listOf(txt(R.string.label_node_autoscaler) to word.said) else problem = problem?.let { it + "\n" + word.said } ?: word.said
        }
      }
      val now = Instant.now()
      headline = PodDeletion.said(p, now) ?: if (p.replaced) PodTrouble.ending(p) else PodTrouble.stopped(p) ?: containersReady(p)
      underWay = PageHealth.underWay(p, now)
      val lasting = if (p.problem == null) ObjectStates.lasting(listOf(p), null, about, now) else null
      if (p.starting != null || p.notReadySince != null) lasting?.let { problem = it.problem }
      // A pod an autoscaler makes room for waits: its scheduler's words say why, under a ring. What a pod
      // that does not fail waits for is broken in no way: it is under way, then asks for a look.
      health = PageHealth.WARN.takeIf { PodDeletion.stuck(p, now) } ?: PageHealth.PENDING.takeIf { coming } ?: lasting?.health ?: PageHealth.PENDING.takeIf { underWay && p.problem == null }
      val w = p.workload
      if (w.kind != "Pod") links += Link(raw(w.kind.lowercase()), w.name, ObjectKey(w.kind, w.namespace, w.name))
      p.spec.nodeName?.let { links += Link(txt(R.string.link_on), it, ObjectKey("Node", null, it)) }
      links += templateLinks(raw, key.kind, ns)
      podLabels = p.metadata.labels
      servicesAt = links.size
      val read = policyLists.map { it.await() }
      if (ns != null && read.any { it != null }) {
        val nsLabels = podNamespace.await()?.let { (it.path("metadata", "labels") as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() } }.orEmpty()
        PodInfo.one(raw)?.let { info -> policies = NetworkPolicyPages.forPod(read.filterNotNull().flatten(), info, nsLabels) }
      }
    }
  }

  private suspend fun ofWorkload(
    type: ResourceType,
    raw: JsonObject,
    workloadPods: Deferred<WorkloadPods?>,
    eventRead: Deferred<Result<List<KubeEvent>>>,
    replicaSetList: Deferred<JsonObject?>,
    autoscalerList: Deferred<List<JsonObject>>,
    vpaList: Deferred<List<JsonObject>>,
    budgetList: Deferred<List<JsonObject>>,
  ): Family {
    val ns = key.namespace
    val uid = raw.path("metadata", "uid")?.str().orEmpty()
    return Family(raw(key.kind)).apply {
      val read = workloadPods.await()
      podsRefused = read?.refused
      val selected = read?.pods
      if (selected != null && ns != null) {
        pods = ObjectLists.pods(selected)
        pods.forEach { links += Link(txt(R.string.link_pod), it.metadata.name, ObjectKey("Pod", ns, it.metadata.name)) }
      }
      // The Services in front of the pods are found by the labels of the template: they show with the pods refused too.
      if ((selected != null || read?.refused != null) && ns != null) {
        podLabels = TemplateRefs.podLabels(raw, key.kind)
        servicesAt = links.size
      }
      replicas = raw.path("spec", "replicas")?.int()
      val want = replicas ?: raw.path("status", "desiredNumberScheduled")?.int() ?: pods.size
      val ready = raw.path("status", "readyReplicas")?.int() ?: raw.path("status", "numberReady")?.int() ?: 0
      headline = readyOf(ready, want)
      problem = pods.firstNotNullOfOrNull { it.problem }?.let(::raw)
      if (problem == null) {
        val now = java.time.Instant.now()
        val count = if (type.group == "apps") Replicas.of(key.kind, raw) else null
        val lasting = ObjectStates.lasting(pods, count, EventFold.about(eventRead.await().getOrDefault(emptyList()), uid), now)
        (lasting ?: ObjectStates.unscheduled(pods, now))?.let {
          problem = it.problem
          health = it.health
        }
      }
      underWay = ready < want
      // A Job is no number of pods to be ready: its headline is how it ended, or what it does.
      if (key.kind == "Job") {
        val ended = Jobs.ended(raw)
        headline = Jobs.headline(raw)
        // A suspended Job waits for a person, not for itself: no ring.
        underWay = ended == null && raw.path("spec", "suspend")?.str() != "true"
        when (ended?.path("type")?.str()) {
          // A try that failed before the one that completed is no problem of the Job any more.
          Jobs.COMPLETE -> problem = null
          Jobs.FAILED -> {
            health = PageHealth.FAIL
            problem = problem ?: ended.path("message")?.str()?.let(::raw)
          }
        }
      }
      page = when (key.kind) {
        "Job" -> KindPages.job(raw)
        "ReplicaSet" -> KindPages.replicaSet(raw)
        else -> KindPages.workload(raw, key.kind)
      }
      links += templateLinks(raw, key.kind, ns)
      if (type.group == "apps") {
        val hpa = Autoscalers.targeting(autoscalerList.await(), key.kind, key.name)
        autoscaler = hpa?.let(Autoscalers::hold)
        val templateLabels = raw.path("spec", "template", "metadata", "labels")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
        // The VPA sits next to the HPA it may fight, before the budgets.
        val vpa = Vpas.targeting(vpaList.await(), key.kind, key.name)
        guards = listOfNotNull(hpa?.let(Autoscalers::row), vpa?.let { Vpas.row(it, pods, autoscalerList.await()) }) + Budgets.covering(budgetList.await(), templateLabels).map(Budgets::row)
      }
      // The revisions a Deployment can go back to.
      replicaSets = replicaSetList.await()?.get("items")?.let { it as? kotlinx.serialization.json.JsonArray }.orEmpty().mapNotNull { it as? JsonObject }
    }
  }

  private suspend fun ofClaim(raw: JsonObject, namespacePods: Deferred<WorkloadPods?>): Family {
    val ns = key.namespace
    return Family(raw(key.kind)).apply {
      val read = namespacePods.await()
      podsRefused = read?.refused
      val users = read?.pods.orEmpty().filter { p -> p.spec.volumes.any { it.persistentVolumeClaim?.claimName == key.name } }
      users.forEach { links += Link(txt(R.string.link_pod), it.metadata.name, ObjectKey("Pod", ns, it.metadata.name)) }
      val claim = KindPages.pvc(raw, users.map { it.metadata.name }.takeIf { read?.refused == null })
      volume = ClaimVolume(raw.path("spec", "volumeName")?.str()?.ifEmpty { null }, VolumeFiles.users(key.name, users).takeIf { read?.refused == null })
      page = claim
      headline = claim.stats.first().value
      if (raw.path("status", "phase")?.str() != "Bound") problem = txt(R.string.object_claim_not_bound)
      // A claim waits for its volume (or for a first pod) while Pending; Lost is broken.
      if (raw.path("status", "phase")?.str() == "Pending") health = ObjectStates.pending(KubeClient.json.decodeFromJsonElement(Claim.serializer(), raw), data?.pendingClaims?.last?.value?.value, java.time.Instant.now())
      else if (problem == null && ns != null)
        ObjectStates.filling(data?.volumeUse?.last?.value?.value?.of(ns, key.name))?.let {
          problem = it.problem
          health = it.health
        }
    }
  }

  private suspend fun ofCronJob(raw: JsonObject, jobList: Deferred<List<JsonObject>?>): Family {
    val ns = key.namespace
    return Family(raw(key.kind)).apply {
      val jobs = jobList.await().orEmpty().sortedByDescending { it.path("metadata", "creationTimestamp")?.str() }
      latestRun = jobs.firstOrNull()?.path("metadata", "name")?.str()
      page = KindPages.cronJob(raw, jobs)
      ObjectStates.cronJob(raw, jobs, java.time.Instant.now(), data?.pods?.last?.value?.value.orEmpty().filter { it.namespace == ns }.map { it.asPod() }).let { state ->
        headline = state.headline ?: headline
        problem = state.problem
        health = state.health
      }
      podLabels = TemplateRefs.podLabels(raw, key.kind)
      servicesAt = links.size
      links += templateLinks(raw, key.kind, ns)
    }
  }

  private suspend fun ofService(raw: JsonObject, endpointSlices: Deferred<Result<JsonObject?>?>): Family =
    Family(raw(key.kind)).apply {
      facts = ObjectFacts.service(raw)
      urls = ObjectFacts.serviceUrls(raw)
      forwardBlock = ForwardPorts.serviceBlock(raw)
      val selector = raw.path("spec", "selector")?.jsonObject.orEmpty()
      val read = endpointSlices.await()
      val slices = read?.getOrNull()
      if (raw.path("spec", "type")?.str() != ObjectFacts.EXTERNAL_NAME) endpointsUnread = read?.exceptionOrNull()?.let { if (it is CancellationException) throw it else app.failure(it) }
      val all = slices?.let { runCatching { ObjectFacts.endpoints(it) }.getOrNull() }
      val eps = all.orEmpty()
      headline = ObjectFacts.serviceHeadline(raw, all)
      // The table of every endpoint is on the page of its slice: the Service lists its slices and the endpoints not ready.
      endpoints = eps.filter { !it.ready }
      slices?.let { page = KindPage(listTitle = txt(R.string.list_endpoint_slices), entries = EndpointSlices.rows(it)) }
      // A selector that matches no ready pod is a Service that drops its traffic.
      if (selector.isNotEmpty() && all != null && eps.none { it.ready }) problem = txt(R.string.object_service_no_ready_pod)
    }

  private suspend fun ofNode(raw: JsonObject, claimList: Deferred<List<JsonObject>>): Family =
    Family(raw(key.kind)).apply {
      // The page of a machine shows it: as kubectl words its state, with what the kubelet last said when it is not ready.
      page = KindPages.node(raw)
      val ready = (raw.path("status", "conditions") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.path("type")?.str() == "Ready" }
      val isReady = ready?.path("status")?.str() == "True"
      val cordoned = raw.path("spec", "unschedulable")?.str() == "true"
      headline = listOfNotNull(raw(if (isReady) "Ready" else "NotReady"), txt(R.string.page_cordoned).takeIf { cordoned }).joined(" · ")
      if (!isReady) problem = listOfNotNull(ready?.path("reason")?.str(), ready?.path("message")?.str()).joinToString(": ").ifEmpty { null }?.let(::raw)
      health = if (!isReady) PageHealth.FAIL else PageHealth.WARN.takeIf { cordoned }
      raw.path("metadata", "labels", Karpenter.NODEPOOL_LABEL)?.str()?.let { pool ->
        Karpenter.claimOf(raw, claimList.await())?.path("metadata", "name")?.str()?.let { links += Link(txt(R.string.link_node_claim), it, ObjectKey("NodeClaim", null, it, Karpenter.GROUP)) }
        links += Link(txt(R.string.link_node_pool), pool, ObjectKey("NodePool", null, pool, Karpenter.GROUP))
      }
    }

  /** An autoscaler, a budget over pods, or a namespace. */
  private suspend fun ofNamespaced(
    client: KubeClient,
    type: ResourceType,
    raw: JsonObject,
    index: MetadataIndex?,
    workloadPods: Deferred<WorkloadPods?>,
    namespacePodList: Deferred<WorkloadPods?>,
    quotaList: Deferred<List<JsonObject>>,
    limitRangeList: Deferred<List<JsonObject>>,
    policyLists: List<Deferred<List<Policy>?>>,
  ): Family {
    val ns = key.namespace
    val namespaced = key.kind == "Namespace" && type.group.isEmpty()
    return Family(raw(key.kind)).apply {
      val own =
        when {
          key.kind == "HorizontalPodAutoscaler" && type.group == "autoscaling" -> Autoscalers.page(raw).also { autoscaler = Autoscalers.hold(raw) }
          key.kind == "PodDisruptionBudget" && type.group == "policy" -> {
            // An empty selector picks every pod of the namespace.
            val everyPod = raw.path("spec", "selector")?.jsonObject?.isEmpty() == true && ns != null
            val read = workloadPods.await() ?: if (everyPod) WorkloadPods.read { client.listPods(ns).items } else null
            podsRefused = read?.refused
            Budgets.page(raw, read?.pods.orEmpty())
          }
          namespaced -> {
            val read = namespacePodList.await()
            podsRefused = read?.refused
            val nsPods = read?.pods
            failing = ObjectLists.pods(nsPods.orEmpty().filter { it.problem != null })
            quotas = Namespaces.quotas(quotaList.await())
            val held = index?.objects.orEmpty().filter { it.namespace == key.name }.groupingBy { it.kind }.eachCount()
            val policies = NetworkPolicyPages.namespaceList(policyLists.awaitAll().filterNotNull().flatten())
            Namespaces.page(raw, nsPods, held, limitRangeList.await()).let { p -> if (policies == null) p else p.copy(lists = p.lists + policies) }
          }
          else -> null
        }
      own?.let {
        page = it
        it.headline?.let { h -> headline = h }
        problem = it.problem
        health = it.health
        links += it.links.map { (label, ref) -> Link(label, ref.name, ObjectKey(ref.kind, ref.namespace, ref.name, ref.group)) }
      }
    }
  }

  private suspend fun ofConfigMap(type: ResourceType, raw: JsonObject, autoscalerDeployment: Deferred<String?>): Family =
    Family(raw(key.kind)).apply {
      val status = if (key.name == ClusterAutoscaler.STATUS && type.group.isEmpty()) ClusterAutoscaler.status(raw) else null
      val own = status?.let { ClusterAutoscaler.page(raw, it, autoscalerDeployment.await()) }
      page = own ?: KindPages.configMap(raw)
      own?.let {
        headline = it.headline ?: headline
        problem = it.problem
        health = it.health
        links += it.links.map { (label, ref) -> Link(label, ref.name, ObjectKey(ref.kind, ref.namespace, ref.name, ref.group)) }
      }
    }

  /** Any kind without a reading of its own above, those of the integrations included: [designed] when Lookout has a page for it. */
  private suspend fun ofCustom(
    client: KubeClient,
    type: ResourceType,
    raw: JsonObject,
    designed: Boolean,
    found: List<Integration>,
    versionOf: VersionOf,
    claimList: Deferred<List<JsonObject>>,
    namespacePodsOfVpa: Deferred<WorkloadPods?>,
    hpaList: Deferred<List<JsonObject>>,
  ): Family {
    val ns = key.namespace
    val vpaPage = type.group == Vpas.GROUP && key.kind == Vpas.KIND && ns != null
    return Family(raw(key.kind)).apply {
      // Any other kind, CRDs included, as the list of its kind reads it.
      ObjectStates.custom(raw).let { state ->
        headline = state.headline ?: headline
        problem = state.problem
        health = state.health
      }
      val policy = if (designed) NetworkPolicies.read(type.group, key.kind, raw) else null
      // Kinds of the integrations without a screen get their own page, with its reading of the state.
      val around = if (designed) monitoringContext(client, type, raw, found, versionOf) else null
      around?.second?.let { read ->
        read.pods?.let { pods = ObjectLists.pods(it) }
        podsRefused = read.refused
      }
      val designedPage =
        when {
          !designed -> null
          type.group == Karpenter.GROUP && key.kind == "NodePool" -> Karpenter.nodePool(raw, claimList.await())
          around != null -> MonitoringPages.of(type.group, key.kind, raw, around.first)
          vpaPage -> {
            val target = Vpas.target(raw)
            val read = namespacePodsOfVpa.await()
            podsRefused = read?.refused
            Vpas.page(raw, read?.pods.orEmpty().filter { p -> target != null && p.workload.kind == target.kind && p.workload.name == target.name }, hpaList.await())
          }
          type.group == EndpointSlices.GROUP && key.kind == "EndpointSlice" -> EndpointSlices.page(raw)
          type.group == GatewayPages.GROUP -> {
            val related = GatewayReads.related(client, key.kind, raw, versionOf)
            // A Gateway a route names that could not be read is told in a row: the route's own status still says whether it took the route.
            val unread = related.unread.map { (name, e) -> txt(R.string.label_gateway) to txt(R.string.intg_gateway_unread, name, app.failure(e).sentence) }
            GatewayPages.of(key.kind, raw, related)?.let { it.copy(rows = it.rows + unread) }
          }
          type.group == VeleroPages.GROUP -> IntegrationPages.of(type.group, key.kind, raw, velero = veleroRelated(client, versionOf))
          type.group == KopiurPages.GROUP -> IntegrationPages.of(type.group, key.kind, raw, kopiur = kopiurRelated(client, versionOf, raw))
          policy != null -> policyPage(client, policy)
          else -> IntegrationPages.of(type.group, key.kind, raw) ?: CrossplanePages.of(type.group, key.kind, raw)
        }
      // A legacy Endpoints object opens on the plain page; its Service lists the slices that replace it.
      if (key.kind == "Endpoints" && type.group.isEmpty()) links += Link(txt(R.string.link_svc), key.name, ObjectKey("Service", ns, key.name))
      designedPage?.let {
        page = it
        it.headline?.let { h ->
          headline = h
          problem = it.problem
          // Its own reading of the state replaces the one of any kind; what is under way stays so unless it says more.
          health = health.takeIf { it == PageHealth.PENDING }
        }
        health = it.health ?: health
        facts = facts + it.details
        links += it.links.map { (label, ref) -> Link(label, ref.name, ObjectKey(ref.kind, ref.namespace, ref.name, ref.group)) }
      }
      if (designed && type.group == ArgoProjects.GROUP && key.kind == ArgoProjects.KIND) argoProject = ArgoProjects.view(raw, withApps = app.integrations.active(IntegrationKind.ARGO_CD) != null)
      designedObject = if (designed) DesignedObjects.of(type.group, key.kind, raw) else null
      when (val d = designedObject) {
        is DesignedObject.Application -> {
          headline = DesignedObjects.argoHeadline(d.app)
          health = Argo.pageHealth(d.app)
        }
        // Rook keeps one CephCluster per namespace: a pool's is the one of its namespace, by name once the shared list has it.
        is DesignedObject.CephPool -> {
          val cluster = data?.cephRead?.state?.value?.value?.of(RookCephModule)?.firstOrNull { it.metadata.namespace == d.row.namespace }
          links += Link(txt(R.string.ceph_pool_cluster), d.row.namespace, cluster?.let { ObjectKey("CephCluster", it.metadata.namespace, it.metadata.name, KnownVersions.CEPH) } ?: CephKey)
        }
        else -> Unit
      }
    }
  }

  /** What the Events tab shows, and why it may miss some. */
  private class TabEvents(val rows: List<EventRow>, val failure: ReadFailure?)

  /**
   * The events about the object ([own]) and, for a workload, about its [pods] and the ReplicaSets
   * of a Deployment ([sets]): what happens to a workload is told on them.
   */
  private suspend fun tabEvents(client: KubeClient, read: Deferred<JsonObject>, own: Deferred<Result<List<KubeEvent>>>, pods: Deferred<WorkloadPods?>, sets: Deferred<JsonObject?>): TabEvents {
    val ns = key.namespace
    val made = if (ns != null && key.builtIn in MAKES_PODS) pods.await()?.pods.orEmpty() else emptyList()
    val ofMade = runCatching { if (ns != null && key.builtIn in MAKES_PODS) eventsOf(client, ns, made) else emptyList() }
    val events = own.await().getOrDefault(emptyList()) + ofMade.getOrDefault(emptyList())
    val failure = (own.await().exceptionOrNull() ?: ofMade.exceptionOrNull())?.let { if (it is CancellationException) throw it else ReadFailure.of(it) }
    val uids = madeUids(read.await().path("metadata", "uid")?.str().orEmpty(), made, items(sets.await()))
    return TabEvents(EventFold.rows(EventFold.about(events, uids), warningsOnly = false, foldRepeats = true), failure)
  }

  /** The events about [pods], among others when they are many, and for a Deployment about the ReplicaSets of [ns]. */
  private suspend fun eventsOf(client: KubeClient, ns: String, pods: List<KubePod>): List<KubeEvent> = coroutineScope {
    val ofSets = async { if (key.kind == "Deployment") client.listEvents(ns, "ReplicaSet").items else emptyList() }
    // A few pods are asked for by name: a busy namespace holds thousands of events of other pods.
    val ofPods = if (pods.size > PODS_BY_NAME) client.listEvents(ns, "Pod").items else pods.map { async { client.eventsAbout(ns, "Pod", it.metadata.name).items } }.awaitAll().flatten()
    ofSets.await() + ofPods
  }

  /**
   * The page of a network policy, with the pods it picks and reaches: those of its namespace, or
   * of the whole cluster when it looks past it, and the labels of namespaces when it picks them.
   * Pods that cannot be read are a failed read the page tells in place of its list of pods.
   */
  private suspend fun policyPage(client: KubeClient, policy: Policy): KindPage = coroutineScope {
    val all = NetworkPolicyPages.needsAllPods(policy) || policy.namespace == null
    val pods = async { kept { PodInfo.of(client.raw(if (all) "/api/v1/pods" else "/api/v1/namespaces/${policy.namespace}/pods")) } }
    // A role bound in one namespace may not list namespaces: the pods a selection picks by plain labels are still told.
    val namespaces = async { if (NetworkPolicyPages.needsNamespaces(policy)) kept { client.raw("/api/v1/namespaces") }.getOrNull() else null }
    NetworkPolicyPages.page(policy, pods.await(), NetworkPolicyPages.namespaceLabels(namespaces.await()))
  }

  /** What [read] answers, or its failure put in its kind here, where the cluster's diagnosis is at hand; cancellation goes on. */
  private suspend fun <T> kept(read: suspend () -> T): Result<T> =
    try {
      Result.success(read())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(ReadFailedException(app.failure(e)))
    }

  /**
   * The kinds of network policy this cluster serves in a version Lookout reads, for a pod's page.
   * Calico's API server serves its policies under projectcalico.org; without it, they are read
   * from its CRDs, never both.
   */
  private suspend fun policyTypes(data: ClusterData): List<ResourceType> {
    val found =
      NetworkPolicies.POD_KINDS.mapNotNull { (group, kind) ->
        val version = runCatching { data.versionOf(group, kind) }.getOrNull() ?: return@mapNotNull null
        runCatching { data.kindOf(kind, group) }.getOrNull()?.takeIf { it.type.group == group }?.type?.copy(version = version)
      }
    val api = found.any { it.group == NetworkPolicies.CALICO }
    return found.filter { !(api && it.group == NetworkPolicies.CALICO_CRD) }
  }

  /**
   * The Jobs the CronJob [cronJob] of [namespace] started, each read by its name: their owners
   * come from the cluster's shared list when it is recent enough, else from a metadata list of
   * the namespace's Jobs, kept until a run may have been added ([CronJobRuns.holdsEveryRun]).
   */
  private suspend fun cronJobRuns(client: KubeClient, namespace: String, cronJob: JsonObject): List<JsonObject> = coroutineScope {
    val shared = data?.jobRuns?.last?.value?.let { l -> l.value?.let { Runs(it.cronJobs, l.fetchedAt) } }
    val owners =
      listOfNotNull(knownRuns, shared).firstOrNull { CronJobRuns.holdsEveryRun(it.owners, it.readAt, namespace, key.name, cronJob) }?.owners
        ?: client.jobRuns(namespace).cronJobs.also { knownRuns = Runs(it, System.currentTimeMillis()) }
    val path = "/apis/batch/v1/namespaces/" + java.net.URLEncoder.encode(namespace, "UTF-8") + "/jobs/"
    // A run the CronJob removed since its owners were listed is simply not found.
    CronJobRuns.names(owners, namespace, key.name, cronJob).map { name -> async { runCatching { client.raw(path + java.net.URLEncoder.encode(name, "UTF-8")) }.getOrNull() } }.awaitAll().filterNotNull()
  }

  /**
   * What the page of a Velero object lists beside it ([VeleroPages.related]): the volumes of a
   * backup or a restore, the backups of a schedule, each kind at the version Lookout knows. A
   * list that cannot be read leaves its part empty: the object's own status still tells.
   */
  private suspend fun veleroRelated(client: KubeClient, versionOf: VersionOf): VeleroPages.Related = coroutineScope {
    val ns = key.namespace ?: return@coroutineScope VeleroPages.Related()
    val lists =
      VeleroPages.related(key.kind, key.name)
        .map { (kind, plural, selector) ->
          async {
            val version = versionOf(VeleroPages.GROUP, kind) ?: return@async emptyList()
            val path = KubeClient.collection("/apis/${VeleroPages.GROUP}/$version", plural, ns) + "?labelSelector=" + java.net.URLEncoder.encode(selector, "UTF-8")
            // Items of a list may come without their kind, which the rows need to open them.
            items(runCatching { client.raw(path) }.getOrNull()).map { JsonObject(it + ("kind" to JsonPrimitive(kind))) }
          }
        }
        .awaitAll()
        .flatten()
    if (key.kind == "Schedule") VeleroPages.Related(backups = lists) else VeleroPages.Related(volumes = lists)
  }

  /**
   * What the page of a Kopiur object lists beside it: the Snapshots of a schedule or a policy
   * ([KopiurPages.snapshotsOf]) or of a repository ([kopiurHeld]), and whether the mover Job of a
   * Snapshot or a Restore is still there, which its link opens with its logs. A read that fails
   * leaves its part empty: the object's own status still tells.
   */
  private suspend fun kopiurRelated(client: KubeClient, versionOf: VersionOf, raw: JsonObject): KopiurPages.Related {
    if (key.kind == "Repository" || key.kind == "ClusterRepository") return KopiurPages.Related(held = kopiurHeld(client, versionOf, raw))
    val ns = key.namespace ?: return KopiurPages.Related()
    KopiurPages.job(key.kind, raw)?.let { job ->
      val there = runCatching { client.raw(ResourceTypes.forKind("Job")!!.path(job.namespace, job.name)) }.isSuccess
      return KopiurPages.Related(job = there)
    }
    val selector = KopiurPages.snapshotsOf(key.kind, key.name) ?: return KopiurPages.Related()
    val version = versionOf(KopiurPages.GROUP, "Snapshot") ?: return KopiurPages.Related()
    val path = KubeClient.collection("/apis/${KopiurPages.GROUP}/$version", "snapshots", ns) + "?labelSelector=" + java.net.URLEncoder.encode(selector, "UTF-8")
    // Items of a list may come without their kind, which the rows need to open them.
    return KopiurPages.Related(snapshots = items(runCatching { client.raw(path) }.getOrNull()).map { JsonObject(it + ("kind" to JsonPrimitive("Snapshot"))) })
  }

  /**
   * The Snapshots that go to the Repository or ClusterRepository [raw] ([KopiurPages.heldBy]),
   * with the SnapshotPolicies that name the repository of a snapshot that has not run yet. Both
   * are listed across the cluster, as a snapshot may name a repository of another namespace; where
   * that is refused, in [KopiurPages.namespacesOf]. Null when no list of snapshots could be read.
   */
  private suspend fun kopiurHeld(client: KubeClient, versionOf: VersionOf, raw: JsonObject): List<JsonObject>? = coroutineScope {
    val namespaces = KopiurPages.namespacesOf(key.kind, raw)
    suspend fun list(kind: String, plural: String): List<JsonObject>? {
      val version = versionOf(KopiurPages.GROUP, kind) ?: return null
      suspend fun read(ns: String?) = runCatching { client.raw(KubeClient.collection("/apis/${KopiurPages.GROUP}/$version", plural, ns)) }.getOrNull()
      // Items of a list may come without their kind, which the rows need to open them.
      val lists = read(null)?.let(::listOf) ?: namespaces.map { async { read(it) } }.awaitAll().filterNotNull().takeIf { it.isNotEmpty() } ?: return null
      return lists.flatMap(::items).map { JsonObject(it + ("kind" to JsonPrimitive(kind))) }
    }
    val snapshots = async { list("Snapshot", "snapshots") }
    val policies = async { list("SnapshotPolicy", "snapshotpolicies").orEmpty() }
    snapshots.await()?.let { KopiurPages.heldBy(key.kind, raw, it, policies.await()) }
  }

  /** The HorizontalPodAutoscalers of [namespace]; none where they cannot be listed. */
  private suspend fun hpas(client: KubeClient, namespace: String): List<JsonObject> = items(runCatching { client.raw("/apis/autoscaling/v2/namespaces/$namespace/horizontalpodautoscalers") }.getOrNull())

  /**
   * What the page of a monitoring kind reads around its object, with the pods of a server; null
   * for any other kind. A monitor reads what its selector picks and the targets of the scrapers;
   * a server the objects it may select, its pods and its claims; a VMAlertmanager the same; a VMAuth its VMUsers. A read
   * that fails leaves its part out.
   */
  private suspend fun monitoringContext(client: KubeClient, type: ResourceType, obj: JsonObject, found: List<Integration>, versionOf: VersionOf): Pair<MonitoringContext, WorkloadPods?>? = coroutineScope {
    val group = type.group
    val kind = key.kind
    val ns = key.namespace
    if (group != Monitoring.PROMETHEUS && group != Monitoring.VM) return@coroutineScope null
    if (Monitoring.SCRAPE_KINDS[group]?.contains(kind) == true) {
      val report = async { runCatching { MonitoringReads.report(client, MonitoringReads.scrapers(client, versionOf, found)) }.getOrNull() }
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
      val pods = async { if (ns == null) null else WorkloadPods.readOrNone { client.listPods(ns, selector).items } }
      val claims = async { if (ns == null) emptyList() else runCatching { MonitoringReads.selected(client, "/api/v1/namespaces/$ns/persistentvolumeclaims", selector).mapNotNull { it.path("metadata", "name")?.str() }.sorted() }.getOrDefault(emptyList()) }
      val namespaces = async { MonitoringReads.namespaceLabels(client) }
      val candidates = MonitoringPages.selectors(kind).map { (k, _, _) -> async { k to runCatching { MonitoringReads.list(client, versionOf, group, k) }.getOrDefault(emptyList()) } }.awaitAll().toMap()
      val running = pods.await()
      val version = running?.pods?.firstNotNullOfOrNull { it.metadata.labels["app.kubernetes.io/version"] }?.let { if (it.startsWith("v")) it else "v$it" }
      return@coroutineScope MonitoringContext(selections = MonitoringPages.selections(kind, obj, candidates, namespaces.await()), claims = claims.await(), runningVersion = version) to running
    }
    if (group == Monitoring.VM && kind == "VMAlertmanager") {
      val selector = MonitoringPages.vmAlertmanagerPods(obj)
      val pods = async { if (ns == null) null else WorkloadPods.readOrNone { client.listPods(ns, selector).items } }
      val claims = async { if (ns == null) emptyList() else runCatching { MonitoringReads.selected(client, "/api/v1/namespaces/$ns/persistentvolumeclaims", selector).mapNotNull { it.path("metadata", "name")?.str() }.sorted() }.getOrDefault(emptyList()) }
      val configs = async { runCatching { MonitoringReads.list(client, versionOf, group, "VMAlertmanagerConfig") }.getOrDefault(emptyList()) }
      val running = pods.await()
      val version = running?.pods?.firstNotNullOfOrNull { p -> p.spec.containers.firstOrNull { it.name == "alertmanager" }?.image?.substringAfterLast(':', "")?.ifEmpty { null } }
      return@coroutineScope MonitoringContext(selections = listOf(MonitoringPages.vmAlertmanagerSelection(obj, configs.await(), MonitoringReads.namespaceLabels(client))), claims = claims.await(), runningVersion = version) to running
    }
    if (group == Monitoring.VM && kind == "VMAuth") {
      val users = async { runCatching { MonitoringReads.list(client, versionOf, group, "VMUser") }.getOrDefault(emptyList()) }
      return@coroutineScope MonitoringContext(selections = listOf(MonitoringPages.vmAuthSelection(obj, users.await(), MonitoringReads.namespaceLabels(client)))) to null
    }
    if (MonitoringPages.of(group, kind, obj) != null) MonitoringContext() to null else null
  }

  companion object {
    /** The least time between two reads of a page whose rollout or Argo CD operation moves. */
    private const val LIVE_GAP = 5_000L

    /** The kinds whose pods write logs under a name a log store can be asked for. */
    private val LOGGED = setOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /** The kinds whose pods a webhook down may turn away: their page tells it on its Admission tab. */
    private val WORKLOADS = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job", "CronJob")

    /** The kinds whose Events tab holds the events of the pods they make too. */
    private val MAKES_PODS = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /** Up to this many pods of a workload have their events asked for one by one; more are found among those of the namespace. */
    private const val PODS_BY_NAME = 5

    /** The kinds whose page lists the pods their label selector picks; a budget lists them as its own entries. */
    private val SELECTED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job", "PodDisruptionBudget")

    /** The kinds whose page names the disruption budgets over their pods. */
    private val GUARDED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet")

    /** The kinds whose page names the VerticalPodAutoscaler that sizes their pods. */
    private val VPA_TARGETS = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet")

    /** The kinds whose page links the Services in front of their pods. */
    private val WITH_SERVICES = setOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /**
     * How many pods of a workload are ready, of how many it wants. During a surge more are ready
     * than wanted: the headline then says all are, and the rollout block tells new pods from old.
     */
    fun readyOf(ready: Int, want: Int): Txt = txt(R.string.object_ready_of, ready.coerceAtMost(want), want)

    /** A pod's headline: how many of its containers are ready, its sidecars counted as Kubernetes counts them. */
    fun containersReady(p: KubePod): Txt = p.readyContainers.let { (ready, of) -> txt(R.string.object_containers_ready, ready, of) }

    /** The Services of [list], a namespace's, whose selector matches [podLabels], as links. */
    fun services(list: List<ServiceSelector>?, namespace: String?, podLabels: Map<String, String>): List<Link> {
      if (list == null || namespace == null || podLabels.isEmpty()) return emptyList()
      return ServiceSelectors.matching(list, podLabels).map { Link(txt(R.string.link_svc), it, ObjectKey("Service", namespace, it)) }
    }

  }
}

private fun JsonObject.path(vararg keys: String): JsonElement? {
  var current: JsonElement = this
  for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
  return current
}

private fun JsonElement.str(): String? = (this as? JsonPrimitive)?.contentOrNull

/** The list of [type] in [namespace], or across the cluster for a kind of none. */
private fun listPath(type: ResourceType, namespace: String?): String {
  val prefix = if (type.group.isEmpty()) "/api/${type.version}" else "/apis/${type.group}/${type.version}"
  return if (type.namespaced && namespace != null) "$prefix/namespaces/$namespace/${type.plural}" else "$prefix/${type.plural}"
}

/** The items of a list as the API server answers it; none when it was not read. */
private fun items(list: JsonObject?): List<JsonObject> = (list?.get("items") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }

private fun JsonElement.int(): Int? = (this as? JsonPrimitive)?.intOrNull
