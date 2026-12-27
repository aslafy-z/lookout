package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.data.TalosAfter
import casa.nerds.lookout.kube.Made
import casa.nerds.lookout.kube.PersistentVolumes
import casa.nerds.lookout.kube.VolumeHold
import casa.nerds.lookout.kube.VolumeHolds
import casa.nerds.lookout.kube.VolumeSnapshots
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.data.Wait
import casa.nerds.lookout.data.Waiting
import casa.nerds.lookout.data.stronger
import casa.nerds.lookout.integrations.ModuleRead
import casa.nerds.lookout.integrations.WorkloadGuard
import casa.nerds.lookout.kube.ClaimReads
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.IngressPages
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.Claim
import casa.nerds.lookout.kube.ClaimGrowth
import casa.nerds.lookout.kube.ClusterClock
import casa.nerds.lookout.kube.ClusterPages
import casa.nerds.lookout.kube.DaemonNodes
import casa.nerds.lookout.kube.PodSpread
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.ImageBuilds
import casa.nerds.lookout.kube.Replicas
import casa.nerds.lookout.kube.RolloutPhase
import casa.nerds.lookout.kube.RolloutPods
import casa.nerds.lookout.kube.WorkloadPods
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.ui.components.pageScope
import casa.nerds.lookout.ui.integrations.DesignedPage
import casa.nerds.lookout.ui.logs.endedJobLogs
import casa.nerds.lookout.ui.integrations.MadeOf
import casa.nerds.lookout.ui.integrations.ModuleResources
import kotlin.coroutines.EmptyCoroutineContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Held
import casa.nerds.lookout.data.ReachState
import casa.nerds.lookout.data.Resource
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
import casa.nerds.lookout.data.heldIn
import casa.nerds.lookout.data.howItWent
import casa.nerds.lookout.data.WorkloadLive
import casa.nerds.lookout.integrations.Covered
import casa.nerds.lookout.integrations.Covers
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.integrations.DesignedObjects
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.LogQueries
import casa.nerds.lookout.integrations.MarkedObject
import casa.nerds.lookout.integrations.OwnerReads
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ApiServices
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.AdmissionTarget
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.kube.view
import casa.nerds.lookout.kube.AutoscalerHold
import casa.nerds.lookout.kube.Autoscalers
import casa.nerds.lookout.kube.Bindings
import casa.nerds.lookout.kube.Budgets
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.NamedBy
import casa.nerds.lookout.kube.Namespaces
import casa.nerds.lookout.kube.QuotaReads
import casa.nerds.lookout.kube.QuotaRefusal
import casa.nerds.lookout.kube.QuotaUse
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.VolumeFiles
import casa.nerds.lookout.kube.VolumeUser
import casa.nerds.lookout.kube.Condition
import casa.nerds.lookout.kube.ConfigChanges
import casa.nerds.lookout.kube.CrashedRun
import casa.nerds.lookout.kube.CustomKind
import casa.nerds.lookout.kube.CustomKinds
import casa.nerds.lookout.kube.KindSchemas
import casa.nerds.lookout.kube.SchemaVersion
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.Endpoint
import casa.nerds.lookout.kube.EndpointSlices
import casa.nerds.lookout.kube.ExternalNames
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.GatewayReads
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.kube.Evictions
import casa.nerds.lookout.kube.ForwardPorts
import casa.nerds.lookout.kube.ScaleUpEvents
import casa.nerds.lookout.kube.ScaleUpWord
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Jobs
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.Leases
import casa.nerds.lookout.kube.LoadBalancers
import casa.nerds.lookout.kube.MissingRef
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ContainerHooks
import casa.nerds.lookout.kube.CsiNodes
import casa.nerds.lookout.kube.PlainFields
import casa.nerds.lookout.kube.PodContainer
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.CronJobRuns
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.NetworkPolicies
import casa.nerds.lookout.kube.NodePorts
import casa.nerds.lookout.kube.PodInfo
import casa.nerds.lookout.kube.PodMachine
import casa.nerds.lookout.kube.PodNetwork
import casa.nerds.lookout.kube.PodPolicies
import casa.nerds.lookout.kube.Policy
import casa.nerds.lookout.kube.NetworkPolicyPages
import casa.nerds.lookout.kube.ServiceMakers
import casa.nerds.lookout.kube.ServiceSelector
import casa.nerds.lookout.kube.ServiceSelectors
import casa.nerds.lookout.kube.Services
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.SchemaFields
import casa.nerds.lookout.kube.WorkloadWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ObjectState
import casa.nerds.lookout.kube.ObjectStates
import casa.nerds.lookout.kube.SetClaims
import casa.nerds.lookout.kube.SigningRequests
import casa.nerds.lookout.kube.PodDeletion
import casa.nerds.lookout.kube.PodEnd
import casa.nerds.lookout.kube.PodEnds
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.DeviceGroup
import casa.nerds.lookout.kube.NodeResources
import casa.nerds.lookout.kube.NodeRoom
import casa.nerds.lookout.kube.PodAsks
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.kube.KubeletStops
import casa.nerds.lookout.kube.ReadyAgain
import casa.nerds.lookout.kube.ResourceUse
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.TemplateRefs
import casa.nerds.lookout.kube.UnseenChange
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.Rollouts
import casa.nerds.lookout.kube.RoutedBy
import casa.nerds.lookout.kube.ServedWith
import casa.nerds.lookout.kube.YamlView
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.builtIn
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.PageObject
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.GoneWays
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.kube.ReaderRestart
import casa.nerds.lookout.kube.Readers
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.store.DraftId
import casa.nerds.lookout.store.StoredCluster
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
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

/** A link from one object to another, shown as a chip. One with [check] shows only once that integration's read holds its [target]. */
data class Link(val label: Txt, val name: String, val target: NavKey, val check: IntegrationKind? = null)

private fun linkOf(link: Pair<Txt, Ref>): Link = link.let { (label, ref) -> Link(label, ref.name, ObjectKey(ref.kind, ref.namespace, ref.name, ref.group)) }

/**
 * [links], then the chip of [namespace], on every page of an object in one: last, as what is
 * around the object tells more of it. A link that opens the same page is left out.
 */
fun withNamespace(namespace: String?, links: List<Link>): List<Link> {
  val own = ObjectKey("Namespace", null, namespace ?: return links)
  return links.filter { it.target != own } + Link(txt(R.string.link_ns), namespace, own)
}

/** [links] with the one to [missing], which the cluster does not have, first and marked as missing. */
fun missingFirst(missing: Ref?, links: List<Link>): List<Link> {
  val link = missing?.let { m -> links.firstOrNull { it.target == ObjectKey(m.kind, m.namespace, m.name) } } ?: return links
  return listOf(link.copy(label = txt(R.string.link_missing, link.label))) + (links - link)
}

/** [links] with those to [changed] first, marked as changed since the containers that run read them. */
fun changedFirst(changed: Set<Ref>, links: List<Link>): List<Link> {
  val (marked, rest) = links.partition { l -> changed.any { l.target == ObjectKey(it.kind, it.namespace, it.name) } }
  return marked.map { it.copy(label = txt(R.string.link_changed, it.label)) } + rest
}

/** The ConfigMaps, Secrets and claims the pod spec of [obj] reads, the account its pods run as and the classes they name, as links to their pages. */
private fun templateLinks(obj: JsonObject, kind: String, namespace: String?): List<Link> {
  if (namespace == null) return emptyList()
  val spec = TemplateRefs.podSpec(obj, kind)
  val read =
    TemplateRefs.of(spec, namespace).map { r ->
      val label = when (r.kind) { "ConfigMap" -> R.string.link_cm; "Secret" -> R.string.link_secret; else -> R.string.link_pvc }
      Link(txt(label), r.name, ObjectKey(r.kind, r.namespace, r.name))
    }
  val account = TemplateRefs.account(spec)?.let { Link(txt(R.string.link_account), it, ObjectKey("ServiceAccount", namespace, it)) }
  val classes = TemplateRefs.classes(spec).map { linkOf(txt(if (it.kind == "PriorityClass") R.string.link_priority else R.string.link_runtime) to it) }
  return read + listOfNotNull(account) + classes
}

data class ObjectDetail(
  val key: ObjectKey,
  val headline: Txt,
  val problem: Txt?,
  /** What Lookout found out of [problem] beyond what the cluster says of it: where what it waits for is, and the way out; with no problem, what it just came back from ([ReadyAgain]). */
  val found: Txt? = null,
  /** The state of the object when it is not as expected: its glyph stands beside the name. */
  val health: PageHealth? = null,
  /** Who owns the object, named by the banner at the top of its page, which opens it. */
  val owner: Owner? = null,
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
  /** The one of [pods] that leads the others ([Leases.leader]). */
  val leader: String? = null,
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
  /** When the object was created. */
  val created: Instant? = null,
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
  /** The object as read when it names what it is made of, with the module that fills its Resources tab; null for any other. */
  val madeOf: MadeOf? = null,
  /** The rollout of a Deployment, a StatefulSet or a DaemonSet, as this read found it. */
  val rollout: Rollout? = null,
  /** What the pods of this read tell of it. */
  val rolloutPods: RolloutPods? = null,
  /** The Deployment that owns a ReplicaSet: changes are made there, and the page offers none. */
  val managedBy: Ref? = null,
  /** The newest Job a CronJob started, whose log its page opens. */
  val latestRun: String? = null,
  /** The pod whose failure is the trouble of a CronJob, whose page lists no pod. */
  val blamed: KubePod? = null,
  /** The run whose log tells why a container of the page fails again and again, while it runs in between. */
  val crashed: CrashedRun? = null,
  /** What a log store may hold of a Job that ended and has no pod left. */
  val endedLog: LogsKey? = null,
  /** The probe that stopped the container a pod of the page fails by, by the name of the pod. */
  val kubeletStops: Map<String, Txt> = emptyMap(),
  /** Why the last run of a CronJob failed, as its Job tells it. */
  val runFailure: Txt? = null,
  /** The volume a PersistentVolumeClaim is bound to, and the pods whose node holds its files now. */
  val volume: ClaimVolume? = null,
  /** A claim that no volume will come to as it is, and that holds nothing: it may be made again with another class ([casa.nerds.lookout.kube.ClaimWait.remake]). */
  val remake: Boolean = false,
  /** Where the object is read and deleted, and its uid, which holds a delete to it. */
  val path: String = "",
  val uid: String = "",
  /** Set once the object is asked to go: when its grace period ends (`metadata.deletionTimestamp`). */
  val deleting: String? = null,
  /** What an integration that knows the object by its shape says goes with it. */
  val goes: ModuleDelete? = null,
  /** The autoscalers and the disruption budgets of a workload, one row each, opening their pages. */
  val guards: List<Entry> = emptyList(),
  /**
   * The HorizontalPodAutoscaler that sets the replicas of a workload, which a scale fights; on
   * the page of an autoscaler, the autoscaler itself, whose range the page offers to change.
   */
  val autoscaler: AutoscalerHold? = null,
  /** The pods of a namespace that fail. */
  val failing: List<KubePod> = emptyList(),
  /** The pods the selector of a Service picks; those of a workload are its [pods]. */
  val picksPods: List<KubePod> = emptyList(),
  /** What a namespace's ResourceQuotas let it use, and how much of it is used. */
  val quotas: List<QuotaUse> = emptyList(),
  /** Lookout has a designed page for the kind, but not at the version the cluster serves: the page is the generic one, and says so. */
  val versionNote: Txt? = null,
  /** What the integrations have about a built-in object: the scrapes that pick a Service or a Pod. */
  val about: List<EntryList> = emptyList(),
  /** An object of an integration whose Overview Lookout designed ([DesignedObject]), as read. */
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
   * typed and not sent, still kept. [covers] lists the backups that cover it, the newest first.
   * [end] is why the cluster put a pod out, when it did.
   */
  data class Gone(
    val logs: LogsKey?,
    val store: String?,
    val logged: Boolean,
    val deleted: Boolean = false,
    val ways: List<Link> = emptyList(),
    val typed: DraftId? = null,
    val covers: EntryList? = null,
    val end: PodEnd? = null,
  ) : ObjectUiState {
    /** The newest of [covers], as a chip of a page that keeps the last state of its object. */
    val cover: Link?
      get() = covers?.entries?.firstOrNull()?.let { e -> e.target?.let { Link(txt(R.string.link_cover), e.title, ObjectKey(it.kind, it.namespace, it.name, it.group)) } }
  }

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

/** Whether this page is held for a page opened again: not a Secret's, nor one of an object holding a credential in clear ([maskedYaml], [YamlView.hides]). */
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

  /** Whether what [screen] shows was read lately enough to be shown without a new request. */
  fun holds(screen: NavKey): Boolean = data?.holds(screen) == true

  /** What a delete of this object takes with it, for its sheet; a failed read throws it put in its kind. */
  suspend fun deleteScope(d: ObjectDetail): DeleteScope {
    val data = data ?: throw TxtException(txt(R.string.error_no_cluster))
    return try {
      // What the page of a ConfigMap or a Secret tells that uses it.
      val lists = (d.page?.lists.orEmpty() + d.about).filter { it.key == Readers.KEY || it.key == ServedWith.KEY }
      val pods = if (key.builtIn in READ_BY_PODS && d.podsRefused != null) listOf("Pod") else emptyList()
      val users = NamedBy.Found(lists.flatMap { it.entries }, pods + lists.flatMap { it.unread })
      data.deleteScope(key.kind, key.group, key.namespace, key.name, d.uid, d.path, d.goes, users)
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

  private val configChanges = ConfigChanges()

  /**
   * The label selector of the workload or Service shown, as the last read found it: the next one asks for
   * its pods, ReplicaSets and revisions along with the object, and again when the
   * object came with another selector.
   */
  @Volatile private var knownSelector: Selector? = null

  /** A label selector as a query, null when it narrows nothing. */
  private data class Selector(val query: String?)

  /** The query for the pods [obj] picks: a Service writes labels where a workload writes a selector. */
  private fun selectorOf(obj: JsonObject): String? = if (key.builtIn == "Service") ForwardPorts.selector(obj) else LabelSelectors.query(obj.path("spec", "selector"))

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

  /** What the last action of the page answered. */
  val last = LastAction()

  /**
   * A change of the object was accepted, as [done] says: the page is read again, and tells of a
   * workload what that read finds ([LastAction.sent]). One with a [follow] is told as it goes, then
   * as it ended, on the object it [made] if any.
   */
  fun changed(done: String, follow: WriteFollow? = null, made: Made? = null) {
    if (follow != null) return followed(done, follow, made)
    val sentAt = Instant.ofEpochMilli(System.currentTimeMillis())
    val workload = (_state.value as? ObjectUiState.Ready)?.detail?.rollout != null
    val before = specGeneration()
    if (!workload) last.told(ActionNotices.done(raw(done)))
    refresh()
    if (workload)
      viewModelScope.launch {
        last.sent(done) {
          state.first { it is ObjectUiState.Ready && it.problem == null && it.since?.isBefore(sentAt) == false }
          // A change of its labels leaves the generation as it is: the rollout beside it is not of that change.
          rolling.value && (before == null || specGeneration() != before)
        }
      }
  }

  private fun followed(done: String, follow: WriteFollow, made: Made?) {
    val page = watched()
    refresh()
    viewModelScope.launch {
      last.until(ActionNotices.info(follow.going), made) { say ->
        val watch = if (made == null) page else watched(made.key)
        val went =
          watch?.let { changes ->
            howItWent(follow, { changes }) { on ->
              on?.let(say)
              if (System.currentTimeMillis() - readAt >= LIVE_GAP) poll()
            }
          }
        refresh()
        went ?: ActionNotices.done(raw(done))
      }
    }
  }

  private val _rebooted = MutableStateFlow(false)

  /** Whether the machine of the page was rebooted from it: [last] tells how that ends. */
  val rebooted: StateFlow<Boolean> = _rebooted.asStateFlow()

  /** The Talos machine of the page took [op], as [said] tells: how the machine ended up is told once it has settled. */
  fun sent(op: TalosOp, said: Notice) {
    val data = data ?: return last.told(said)
    if (op is TalosOp.Reboot) _rebooted.value = true
    refresh()
    viewModelScope.launch {
      last.until(said) { data.talosEnd(op)?.let { TalosAfter.told(op, key.name, it) } ?: said }
      refresh()
    }
  }

  /** The generation of the object as last read, which a change of its spec moves; null where the page cannot tell. */
  private fun specGeneration(): JsonElement? = (_state.value as? ObjectUiState.Ready)?.detail?.edits?.obj.at("metadata", "generation")

  /** The type the page was last read at: an object whose changes take time is watched at it. */
  @Volatile private var servedType: ResourceType? = null

  /** The kind of the object, once the cluster told it. */
  @Volatile private var servedKind: ApiKind? = null

  /** The object of the page as it changes; null before the page was read. */
  private fun watched(): Flow<WorkloadLive>? {
    val data = data ?: return null
    return data.workloadWatch(servedType ?: return null, key.namespace ?: return null, key.name)
  }

  /** The object [made] from the page as it changes; null when its kind cannot be told. */
  private suspend fun watched(made: ObjectKey): Flow<WorkloadLive>? {
    val data = data ?: return null
    val type =
      try {
        data.kindOf(made.kind, made.group)?.type
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
    return data.workloadWatch(type ?: return null, made.namespace ?: return null, made.name)
  }

  /** What its integration gives the page, and follows on it: a change asked here, an operation that runs. */
  val integrationPage =
    DesignedPage(
      viewModelScope,
      watch = ::watched,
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

  private val _growing = MutableStateFlow(false)

  /** Whether the claim of the page grows, which takes its driver a few seconds: the page on screen reads it again sooner. */
  val growing: StateFlow<Boolean> = _growing.asStateFlow()

  /** The claim has grown: how full it is, is read again at once, and once the kubelet has measured it anew. */
  private suspend fun measured() {
    val use = data?.volumeUse ?: return
    use.stale()
    delay(KUBELET_MEASURES)
    use.stale()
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
          val known = data.kindOf(key.kind, key.group) ?: throw notServed()
          servedKind = known
          val at = KnownVersions.pageRead(known.type, data::versionOf)
          draft = DraftId(stored.key, at.type.path(key.namespace, key.name))
          val found = app.integrations.found.value
          val policyTypes = if ((key.kind == "Pod" || key.kind == "Namespace") && key.group.isNullOrEmpty()) data.policyTypes() else emptyList()
          // The policies of a pod read the catalog right before.
          val resizes = key.builtIn == "Pod" && data.catalog.last.value.value?.find("Pod", "")?.resizes == true
          // The Services come from a read of their own, outside the page's turn of the queue: it takes one.
          val services = async { services(data)?.let { runCatching { it.current() }.getOrNull() } }
          // So do the admission checks of the cluster, shared by every object's page. An admission object's own page waits
          // for them; any other page shows those held and takes a newer read once it comes, without waiting for it.
          val ownAdmission = AdmissionPages.designs(at.type.group, key.kind)
          val admission = if (ownAdmission) async { runCatching { data.admission.current(priority) }.getOrNull() } else null
          val heldAdmission = data.admission.last.value.value
          // A namespace counts what it holds from Search's index, read first when no screen read it yet.
          val index = if (key.kind == "Namespace" && at.type.group.isEmpty()) data.metadata.last.value.value ?: data.metadata.refresh(priority).await().let { data.metadata.last.value.value } else null
          val call: suspend () -> Read = { data.call(priority) { withContext(Dispatchers.Default) { load(it, at.type, at.designed, data::versionOf, index, found, policyTypes, resizes) } } }
          // A held page older than a poll says it is read again, as a shared read's page does.
          val overdue = heldAt != null && System.currentTimeMillis() - heldAt >= Resource.POLL + Resource.OVERDUE_SLACK && currentCoroutineContext()[Waiting] == null
          val read = if (overdue) withContext(Waiting(Wait.OVERDUE)) { call() } else call()
          val detail =
            admitted(read.detail.copy(links = read.detail.links.toMutableList().apply { addAll(read.servicesAt, services(services.await(), key.namespace, read.podLabels.orEmpty())) }, versionNote = at.note), read.admissionObject, admission?.await() ?: heldAdmission, at.type, data.catalog.last.value.value, read.podLabels.takeIf { key.builtIn in WORKLOADS }.also { admissionPods = it }, read.creates.also { admissionCreates = it })
          val moduleRead: suspend (IntegrationKind) -> ModuleRead? = { kind -> data.moduleTrouble.getValue(kind).let { it.last.value.value ?: it.current() } }
          // Who manages the object, whole with what its integration reads (the shared read, made here when no screen has):
          // the banner opens its page and says what becomes of a change.
          val owner = detail.owner?.let { o -> IntegrationModules.settled(o, moduleRead) }
          // What an integration's mark names is linked while its shared read holds it, made here when no screen has.
          val links = detail.links.filter { l -> l.check == null || IntegrationModules.holds(l.check, l.target, moduleRead) }
          rolling.value = detail.rollout?.running == true
          servedType = at.type
          integrationPage.saw(detail.designed)
          val shown =
            detail.copy(
              // The banner is the link to the owner: no chip repeats it.
              links = links.filter { it.target != owner?.target },
              owner = owner,
              schemaEpoch = schemaEpoch,
              page = detail.page?.let { p -> if (key.builtIn in COVERED) p.copy(lists = p.lists + listOfNotNull(covers(data, detail.labels, detail.created))) else p },
            )
          if (shown.holdable) data.pages.keep(key.toString(), shown, startedAt)
          if (!ownAdmission) follow = { followAdmission(data, heldAdmission, at.type) }
          ObjectUiState.Ready(since = Instant.ofEpochMilli(startedAt), detail = shown)
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: KubeApiException) {
          // A 404 that names no object is of the path: the definition of the kind went, and nothing is said of the object.
          if (e.missing) _state.value.goneWith(gone().copy(typed = draft?.takeIf { withContext(Dispatchers.IO) { YamlDrafts.typed(it) != null } }))
          else _state.value.failedWith(app.failure(if (e.code == 404 && key.group != null) notServed() else e))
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
        if (_state.value === shown) _state.value = shown.copy(detail = refusedBy(shown.detail.copy(admission = view), fresh))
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
    return refusedBy(detail.copy(admission = read?.let { admissionView(it, type, detail.labels, catalog, podLabels, creates) }), read)
  }

  /** [detail] with a link to the webhook configuration or the policy that what is wrong names ([saidWrong]), as [read] has them. */
  private fun refusedBy(detail: ObjectDetail, read: AdmissionRead?): ObjectDetail {
    val refusers =
      detail.saidWrong?.let { Admission.refusers(it, read) }.orEmpty().map {
        Link(txt(if (it.kind in AdmissionPages.POLICY_KINDS) R.string.link_policy else R.string.link_webhook), it.name, ObjectKey(it.kind, it.namespace, it.name, it.group))
      }
    return if (refusers.isEmpty()) detail else detail.copy(links = detail.links.filter { l -> refusers.none { it.target == l.target } } + refusers)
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

  private fun notServed() = TxtException(key.group?.let { txt(R.string.error_kind_not_served_in, key.kind, it) } ?: txt(R.string.error_kind_not_served, key.kind))

  /**
   * What is left of an object the API server no longer has: for a pod or a workload, its lines in
   * the log store, and for any the ways to what is still there. A rollout or an operation that was
   * followed on it ends here.
   */
  private suspend fun gone(): ObjectUiState.Gone {
    data?.pages?.take(key.toString())
    rolling.value = false
    integrationPage.ended()
    knownSelector = null
    val ns = key.namespace
    val logged = ns != null && key.group.isNullOrEmpty() && key.kind in LOGGED
    val store = if (logged) runCatching { data?.logStore() }.getOrNull()?.kind?.title else null
    val shown = (_state.value as? ObjectUiState.Ready)?.detail
    val covers = data?.takeIf { servedKind?.type?.let(Covers::tells) == true }?.let { covers(it, shown?.labels, shown?.created) }
    val ways = goneWays()
    val end = if (ns != null && key.builtIn == "Pod" && !deleted) podEnd(ns, shown?.uid) else null
    val room = end?.by?.let { Link(txt(R.string.link_made_room), it.name, ObjectKey("Pod", it.namespace, it.name)) }
    return ObjectUiState.Gone(if (store != null && ns != null) LogsKey(ns, key.name, kind = key.kind, history = true) else null, store, logged, deleted, listOfNotNull(room) + ways, covers = covers, end = end)
  }

  /** Why the cluster put out the pod of [ns] this page is about, with [uid] when the page showed it; null when it did not, or when the events cannot be read. */
  private suspend fun podEnd(ns: String, uid: String?): PodEnd? {
    val data = data ?: return null
    val events = kept { data.call(priority) { it.eventsAbout(ns, "Pod", key.name).items } }.getOrNull() ?: return null
    return PodEnds.of(events, uid, heldPods())
  }

  /** The pods of the cluster as they were last read, without asking for them. */
  private fun heldPods(): List<PodMeta> = data?.pods?.last?.value?.value.orEmpty().map { it.meta }

  /**
   * The backups that cover the object, with its [labels] when they are known, among what the
   * integrations hold: nothing is asked or waited for. The catalog knows the short names of a kind.
   */
  private fun covers(data: ClusterData, labels: Map<String, String>?, created: Instant?): EntryList? {
    val kind = servedKind?.let { k -> data.catalog.last.value.value?.find(k.kind, k.type.group) ?: k } ?: return null
    val now = Instant.now()
    val all = IntegrationModules.covers(Covered(kind, key.namespace, key.name, labels), now, { app.integrations.active(it) != null }) { data.moduleTrouble.getValue(it).last.value.value }
    return Covers.list(all, created, now)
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
      links += IntegrationModules.makers(key.kind, ns, key.name, { app.integrations.active(it) != null }) { data.moduleTrouble.getValue(it).last.value.value }.map { Link(it.said, it.name, it.target) }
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
   * [found] are the integrations of the cluster, null until they were read.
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

  /** What the integrations may read to tell who manages the object. */
  private fun ownerReads(client: KubeClient, served: VersionOf): OwnerReads =
    object : OwnerReads {
      override val kube = client
      override val versionOf = served

      override fun on(kind: IntegrationKind) = app.integrations.active(kind) != null

      override suspend fun typeOf(kind: String, group: String) = data?.kindOf(kind, group)?.type

      override suspend fun pageOf(owner: ObjectFacts.Owner) = ownerKey(owner)
    }

  private suspend fun load(client: KubeClient, type: ResourceType, designed: Boolean, versionOf: VersionOf, index: MetadataIndex?, found: List<Integration>?, policyTypes: List<ResourceType>, resizes: Boolean): Read = coroutineScope {
    val ns = key.namespace
    // The policies that could pick a pod: of its namespace, and those of the whole cluster. A namespace's page lists its own.
    val ofNamespace = key.kind == "Namespace" && type.group.isEmpty()
    val policyLists =
      policyTypes.filter { !ofNamespace || it.namespaced }.map { t ->
        async { runCatching { client.raw(listPath(t, if (ofNamespace) key.name else ns)) }.getOrNull()?.let { list -> items(list).mapNotNull { NetworkPolicies.read(t.group, t.kind, it) } } }
      }
    val podNamespace = async { if (ns != null && policyTypes.any { it.group != NetworkPolicies.KUBERNETES }) runCatching { client.raw("/api/v1/namespaces/$ns") }.getOrNull() else null }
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
          else -> selectorOf(objectRead.await())
        }
      }
    val selectorNow = async { if (key.builtIn in SELECTED) selectorOf(objectRead.await()).also { knownSelector = Selector(it) } else null }
    suspend fun <T> selected(read: suspend (String?) -> T): T {
      val asked = selector.await()
      val answer = read(asked)
      val now = selectorNow.await()
      return if (now == asked) answer else read(now)
    }
    val bySelector: (String?) -> String = { s -> s?.let { "?labelSelector=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty() }
    val workloadPods = async { if (ns != null && key.builtIn in SELECTED) selected { by -> by?.let { s -> if (key.builtIn == "Service") WorkloadPods.readOrFailure { client.listPods(ns, s).items } else WorkloadPods.read { client.listPods(ns, s).items } } } else null }
    val replicaSetList = async { if (ns != null && key.builtIn == "Deployment") runCatching { selected { client.raw("/apis/apps/v1/namespaces/$ns/replicasets" + bySelector(it)) } }.getOrNull() else null }
    val revisionList = async { if (ns != null && (key.builtIn == "StatefulSet" || key.builtIn == "DaemonSet")) runCatching { selected { client.raw("/apis/apps/v1/namespaces/$ns/controllerrevisions" + bySelector(it)) } }.getOrNull() else null }
    val eventRead = async { runCatching { client.eventsAbout(ns, key.kind, key.name).items } }
    val eventsTab = async { tabEvents(client, objectRead, eventRead, workloadPods, replicaSetList) }
    // The autoscaler of a workload and the budgets over its pods; a cluster that does not let them be listed leaves them out.
    val autoscalerList = async { if (ns != null && key.kind in KubeWrites.SCALABLE && type.group == "apps") items(runCatching { client.raw("/apis/autoscaling/v2/namespaces/$ns/horizontalpodautoscalers") }.getOrNull()) else emptyList() }
    val budgetList = async { if (ns != null && key.kind in GUARDED && type.group == "apps") items(runCatching { client.raw("/apis/policy/v1/namespaces/$ns/poddisruptionbudgets") }.getOrNull()) else emptyList() }
    // Which of several pods leads is told by the leases of their namespace.
    val leaseList =
      async {
        val several = ns != null && key.kind in GUARDED && type.group == "apps" && workloadPods.await()?.pods.orEmpty().size > 1
        if (several) runCatching { client.rawAt("/apis/${Leases.GROUP}/v1/namespaces/$ns/leases") }.getOrNull() else null
      }
    // A namespace's own page reads its pods, quotas and limit ranges.
    val namespaced = key.kind == "Namespace" && type.group.isEmpty()
    val namespacePodList = async { if (namespaced) WorkloadPods.readOrFailure { client.listPods(key.name).items } else null }
    val quotaList = async { if (namespaced) items(runCatching { client.raw("/api/v1/namespaces/${key.name}/resourcequotas") }.getOrNull()) else emptyList() }
    val limitRangeList = async { if (namespaced) items(runCatching { client.raw("/api/v1/namespaces/${key.name}/limitranges") }.getOrNull()) else emptyList() }
    // Whether a claim may grow is its StorageClass's to say, named on the claim.
    val expansion =
      async {
        if (key.kind != "PersistentVolumeClaim" || type.group.isNotEmpty()) return@async null
        val name = objectRead.await().path("spec", "storageClassName")?.str()
        val storageClass = if (name.isNullOrEmpty()) null else runCatching { client.raw("/apis/storage.k8s.io/v1/storageclasses/" + java.net.URLEncoder.encode(name, "UTF-8")) }.getOrNull()
        ObjectEdits.Expansion(name, storageClass?.let { (it.path("allowVolumeExpansion") as? JsonPrimitive)?.booleanOrNull ?: false })
      }
    val setClaims =
      async {
        if (key.builtIn != "StatefulSet" || ns == null || SetClaims.templates(objectRead.await()).isEmpty()) null
        else runCatching { items(client.raw("/api/v1/namespaces/$ns/persistentvolumeclaims")) }.getOrNull()
      }
    val namespacePods = async { if (key.builtIn in LISTS_USERS && ns != null) WorkloadPods.readOrFailure { client.listPods(ns).items } else null }
    val readerPods = async { if (key.builtIn in READ_BY_PODS && ns != null) Readers.pods { items(client.raw("/api/v1/namespaces/$ns/pods")) } else null }
    val pageObject = PageObject(type.group, key.kind, ns, key.name, found.orEmpty(), discovered = found != null) { objectRead.await() }
    // A kind of an integration has the page of its module, and so has a ConfigMap one keeps its state in: each module says
    // by the group and the kind whether the object is its own. A built-in kind links what an integration made of it, and a
    // workload lists what one does to its pods.
    val modulePage = async { if (designed) IntegrationModules.page(pageObject, client, versionOf) else null }
    val moduleLinks = async { if (key.builtIn != null) IntegrationModules.links(pageObject, client, versionOf) else emptyList() }
    val moduleGuards = async { if (key.builtIn != null) IntegrationModules.guards(pageObject, client, versionOf) else emptyList() }
    val moduleLists = async { if (key.builtIn != null || type.group == GatewayPages.GROUP) IntegrationModules.about(pageObject, client, versionOf) else emptyList() }
    val routedBy = async { if (key.builtIn == "Service") RoutedBy.read(client, pageObject, versionOf) else null }
    val servedWith = async { if (key.builtIn == "Secret") ServedWith.read(client, pageObject, versionOf) else null }
    val jobList = async { if (key.builtIn == "CronJob" && ns != null) cronJobRuns(client, ns, objectRead.await()) else null }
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
    val marked = MarkedObject(raw, key.kind, ns, key.name, labels, annotations)
    val ownerRead = async { IntegrationModules.owner(marked, ownerReads(client, versionOf)) }

    // By the kind and its group: a custom kind named as a built-in one is read as the other custom kinds are.
    val family =
      when (key.builtIn) {
        "Pod" -> ofPod(client, raw, eventRead, policyLists, podNamespace)
        "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job" -> ofWorkload(client, type, raw, workloadPods, eventRead, replicaSetList, revisionList, autoscalerList, moduleGuards, budgetList, setClaims)
        "PersistentVolumeClaim" -> ofClaim(client, raw, namespacePods, eventRead)
        "ServiceAccount" -> ofAccount(client, raw, namespacePods)
        "CronJob" -> ofCronJob(client, raw, jobList)
        "Service" -> ofService(client, raw, endpointSlices, workloadPods, eventRead)
        "Node" -> ofNode(raw)
        "HorizontalPodAutoscaler", "PodDisruptionBudget", "Namespace" -> ofNamespaced(client, type, raw, index, workloadPods, eventRead, namespacePodList, quotaList, limitRangeList, policyLists)
        "ConfigMap" -> ofRead(client, raw, modulePage.await() ?: KindPages.configMap(raw), readerPods, used = false)
        "Secret" -> ofRead(client, raw, KindPages.secret(raw), readerPods, used = servedWith.await()?.entries?.isNotEmpty() == true)
        "Ingress" -> ofPage(IngressPages.page(raw, IngressPages.related(client, raw, versionOf)))
        else -> ofCustom(client, type, raw, designed, versionOf, modulePage)
      }
    val links = family.links
    links += moduleLinks.await().map(::linkOf)
    val pods = family.pods
    val page = family.page
    var headline = family.headline
    var problem = family.problem
    var health = family.health
    var underWay = family.underWay
    val lists = moduleLists.await()
    lists.firstNotNullOfOrNull { it.problem }?.let { said ->
      problem = listOfNotNull(problem, said).joined("\n")
      health = PageHealth.FAIL
    }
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
    val conditions = ObjectFacts.conditions(raw)
    // What made the object and keeps it (a claim of a database): a pod names its workload, a managed ReplicaSet has its banner.
    val owner = ownerRead.await()
    val held = { of: IntegrationKind -> data?.moduleTrouble?.getValue(of)?.state?.value?.value }
    links += IntegrationModules.marked(marked, type.group, { app.integrations.active(it) != null }, held).map { Link(it.said, it.name, it.target, it.check) }
    if (key.builtIn != "Pod" && managedBy == null && owner?.made != true) {
      ObjectFacts.controller(raw)?.takeIf { o -> links.none { l -> (l.target as? ObjectKey)?.let { it.kind == o.kind && it.name == o.name } == true } }?.let { o ->
        links.add(0, Link(raw(o.kind.lowercase()), o.name, ownerKey(o)))
      }
    }

    val actions =
      WorkloadWrites.actions(type.group, key.kind, raw, family.revisions) +
        listOfNotNull(family.ofSet.takeIf { key.builtIn == "StatefulSet" }, family.readerRestart) +
        if (designed) IntegrationModules.actions(type.group, key.kind, raw, type.path(key.namespace, key.name)) else emptyList()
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
    val back = if (problem == null && health == null && !underWay) ReadyAgain.of(pods + listOfNotNull(family.pod), told.about, named = family.pod == null, java.time.Instant.now()) else null
    if (back != null) health = PageHealth.WARN
    val detail = ObjectDetail(
      key = key,
      headline = headline,
      problem = problem,
      found = family.found ?: back,
      health = PageHealth.of(health, problem, underWay),
      owner = owner,
      links = links,
      pod = family.pod,
      containers = family.containers,
      pods = pods,
      asks = key.builtIn?.takeIf { it == "Pod" || it in WORKLOADS }?.let { ResourceUse.asks(raw, it) },
      devices = deviceReads.await().groups(pods.mapTo(HashSet()) { it.metadata.name }),
      room = raw.takeIf { key.builtIn == "Node" }?.let(NodeResources::room),
      podsRefused = family.podsRefused,
      leader = leaseList.await()?.let { (leases, at) -> Leases.leader(items(leases), pods.map { it.metadata.name }, at) },
      endpointsUnread = family.endpointsUnread,
      latestRun = family.latestRun,
      blamed = family.blamed,
      crashed = family.crashed.takeIf { problem == family.problem },
      endedLog = family.endedLog,
      kubeletStops = KubeletStops.of(pods + listOfNotNull(family.pod), told.about),
      runFailure = family.runFailure,
      replicas = family.replicas,
      volume = family.volume,
      remake = family.remake,
      events = told.rows,
      eventsFailure = told.failure,
      // The credentials an object holds in clear are masked until a person asks for the whole YAML.
      yaml = YamlView.render(raw, redact = !YamlView.hides(raw)),
      maskedYaml = if (YamlView.hides(raw)) YamlView.render(raw) else null,
      facts = family.facts + ObjectFacts.general(raw, headline = headline, containerRows = family.containers.any { it.status != null }, phaseTold = page?.phaseTold == true && deleting == null, linked = links.mapNotNullTo(HashSet()) { l -> (l.target as? ObjectKey)?.let { "${it.kind}/${it.name}" } }),
      conditions = conditions,
      toldConditions = ConditionReadings.told(conditions, problem?.let(Words::say), headline = health != null || underWay, rollout = rollout?.said != null, pod = key.builtIn == "Pod"),
      labels = ObjectFacts.labels(raw),
      created = raw.path("metadata", "creationTimestamp")?.str()?.let { runCatching { Instant.parse(it) }.getOrNull() },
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
      rolloutPods = rollout?.let { RolloutPods.of(key.kind, raw, family.revisions, pods, java.time.Instant.now(), told.about) },
      path = type.path(key.namespace, key.name),
      uid = uid,
      deleting = deleting,
      goes = if (key.builtIn == null) IntegrationModules.deletes(raw) else null,
      policies = family.policies,
      designed = family.designedObject,
      guards = family.guards,
      autoscaler = family.autoscaler,
      failing = family.failing,
      picksPods = family.picksPods,
      quotas = family.quotas,
      managedBy = managedBy,
      actions = actions,
      about = listOfNotNull(routedBy.await(), servedWith.await()) + lists.filterNot { it.entries.isEmpty() && it.empty == null && it.unread.isEmpty() },
      edits =
        raw.takeIf { managedBy == null && it.path("metadata", "resourceVersion") != null }?.let {
          ObjectEdits.Source(type.path(key.namespace, key.name), it, ObjectEdits.kinds(type.group, key.kind, resizes), type, SchemaFields.taken(actions, type.group, key.kind), expansion.await(), family.ofSet.takeIf { key.builtIn == "PersistentVolumeClaim" })
        },
      madeOf = ModuleResources.of(type.group, key.kind, raw),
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
    var found: Txt? = null
    var health: PageHealth? = null
    var underWay = false
    var facts: List<Pair<Txt, Txt>> = emptyList()
    var page: KindPage? = null
    var replicas: Int? = null
    var replicaSets: List<JsonObject> = emptyList()
    var revisions: List<JsonObject> = emptyList()
    var guards: List<Entry> = emptyList()
    var autoscaler: AutoscalerHold? = null
    var volume: ClaimVolume? = null
    var remake = false
    var latestRun: String? = null
    var blamed: KubePod? = null
    var crashed: CrashedRun? = null
    var endedLog: LogsKey? = null
    var runFailure: Txt? = null
    var endpoints: List<Endpoint>? = null
    var endpointsUnread: ReadFailure? = null
    var urls: Map<Txt, String> = emptyMap()
    var forwardBlock: Txt? = null
    var policies: PodPolicies? = null
    var failing: List<KubePod> = emptyList()
    var picksPods: List<KubePod> = emptyList()
    var quotas: List<QuotaUse> = emptyList()
    var designedObject: DesignedObject? = null

    /** More room for the claims a StatefulSet made: on its own page, and on that of one of them. */
    var ofSet: SetClaims.Grow? = null

    /** The restart of what still runs with what a ConfigMap or a Secret held before. */
    var readerRestart: ReaderRestart? = null

    /** The labels the Services in front of the pods are found by, and where among [links] those go. */
    var podLabels: Map<String, String>? = null
    var servicesAt = 0
  }

  private suspend fun ofPod(client: KubeClient, raw: JsonObject, eventRead: Deferred<Result<List<KubeEvent>>>, policyLists: List<Deferred<List<Policy>?>>, podNamespace: Deferred<JsonObject?>): Family {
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
      facts = facts + listOfNotNull(PodNetwork.address(raw)) + PodNetwork.rows(raw.path("spec")) + listOfNotNull(ContainerHooks.timeToStop(raw.path("spec")))
      val now = Instant.now()
      headline = PodDeletion.said(p, now) ?: if (p.replaced) PodTrouble.ending(p) else PodTrouble.stopped(p) ?: ObjectStates.containersReady(p)
      underWay = PageHealth.underWay(p, now)
      val state = ObjectStates.pod(p, about, now)
      if ((p.starting != null || p.notReadySince != null || p.unseenBy != null || problem == null) && state.health == PageHealth.WARN) problem = state.problem
      crashed = state.crashed
      if (p.metadata.deletionTimestamp != null) problem = PodDeletion.refused(p, about)
      // The event of a volume that does not attach names no machine: the page says where it is.
      val holds = VolumeHolds.waited(p, about)?.let { VolumeHolds.read(client, it, p.spec.nodeName) }.orEmpty()
      found = joined("\n", PodMachine.said(client, p, now), *holds.flatMap { listOfNotNull(it.said(now), it.way) }.toTypedArray())
      // A pod an autoscaler makes room for waits: its scheduler's words say why, under a ring. One that fails
      // is told by its problem ([PageHealth.of]).
      health = PageHealth.PENDING.takeIf { coming && !PodDeletion.stuck(p, now) } ?: state.health.takeIf { it != PageHealth.FAIL }
      val w = p.workload
      if (w.kind != "Pod") links += Link(raw(w.kind.lowercase()), w.name, ObjectKey(w.kind, w.namespace, w.name))
      p.spec.nodeName?.let { links += Link(txt(R.string.link_on), it, ObjectKey("Node", null, it)) }
      links += holds.flatMap(VolumeHold::links).map(::linkOf)
      links += readLinks(client, raw, listOf(p))
      val ordered = missingFirst(MissingRef.of(p, about)?.takeUnless { MissingRef.isThere(client, it) }, links)
      links.clear()
      links += ordered
      podLabels = p.metadata.labels
      servicesAt = links.size
      val read = policyLists.map { it.await() }
      if (ns != null && read.any { it != null }) {
        val nsLabels = podNamespace.await()?.let { (it.path("metadata", "labels") as? JsonObject)?.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() } }.orEmpty()
        PodInfo.one(raw)?.let { info -> policies = NetworkPolicyPages.forPod(read.filterNotNull().flatten(), info, nsLabels).copy(onHost = PodNetwork.onHost(raw.path("spec"))) }
      }
    }
  }

  /** What the pod spec of [raw] reads, first the ConfigMaps and Secrets that changed since the containers of [pods] read them. */
  private suspend fun readLinks(client: KubeClient, raw: JsonObject, pods: List<KubePod>): List<Link> {
    val ns = key.namespace ?: return emptyList()
    return changedFirst(configChanges.since(client, TemplateRefs.podSpec(raw, key.kind), ns, pods), templateLinks(raw, key.kind, ns))
  }

  private suspend fun ofWorkload(
    client: KubeClient,
    type: ResourceType,
    raw: JsonObject,
    workloadPods: Deferred<WorkloadPods?>,
    eventRead: Deferred<Result<List<KubeEvent>>>,
    replicaSetList: Deferred<JsonObject?>,
    revisionList: Deferred<JsonObject?>,
    autoscalerList: Deferred<List<JsonObject>>,
    moduleGuards: Deferred<List<WorkloadGuard>>,
    budgetList: Deferred<List<JsonObject>>,
    setClaims: Deferred<List<JsonObject>?>,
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
      var scaleUp: ScaleUpWord? = null
      if (problem == null) {
        val now = Instant.now()
        val count = if (type.group == "apps") Replicas.of(key.kind, raw) else if (key.kind == "Job") Jobs.count(raw) else null
        val about = EventFold.about(eventRead.await().getOrDefault(emptyList()), uid)
        val lasting = ObjectStates.lasting(pods, count, about, now)
        val state = lasting ?: ObjectStates.unscheduled(pods, now)
        state?.let {
          problem = it.problem
          health = it.health
          crashed = it.crashed
        }
        // What a node autoscaler did about a pod that waits is written on that pod, and told as on its page.
        if (state?.waits == true) scaleUp = pods.firstOrNull { it.isUnschedulable }?.let { ScaleUpEvents.read(client, it) }
        scaleUp?.let { word -> if (!word.coming) problem = problem?.let { it + "\n" + word.said } ?: word.said else if (ObjectStates.onlyWaits(pods, about, now)) health = PageHealth.PENDING }
        // The machine that was short when it evicted the last of them.
        val evicted = Evictions.ofDay(pods, now).firstOrNull()?.takeIf { lasting?.problem == Evictions.said(pods, now) }
        evicted?.spec?.nodeName?.let { links += Link(txt(R.string.link_evicted_from), it, ObjectKey("Node", null, it)) }
        // The quota that refuses its pods, with what fills it: what there is to change.
        val refusal = (lasting?.problem as? Txt.Raw)?.let { QuotaRefusal.of(it.value) }
        if (refusal != null && ns != null) {
          links += Link(txt(R.string.link_quota), refusal.quota, ObjectKey("ResourceQuota", ns, refusal.quota))
          quotas = QuotaRefusal.uses(client, ns, refusal)
        }
      }
      underWay = ready < want
      // A Job is no number of pods to be ready: its headline is how it ended, or what it does.
      if (key.kind == "Job") {
        val ended = Jobs.ended(raw)
        headline = Jobs.headline(raw)
        // A suspended Job waits for a person, not for itself: no ring.
        underWay = ended == null && raw.path("spec", "suspend")?.str() != "true"
        if (ended != null && ns != null && selected?.isEmpty() == true) endedLog = endedJobLogs(ns, key.name, Jobs.finishedAt(raw), java.time.Instant.now())
        when (ended?.path("type")?.str()) {
          // A try that failed before the one that completed is no problem of the Job any more.
          Jobs.COMPLETE -> problem = null
          Jobs.FAILED -> {
            health = PageHealth.FAIL
            problem = problem ?: Jobs.why(raw)
          }
        }
      }
      // The revisions it can go back to, and the one it is at.
      replicaSets = items(replicaSetList.await())
      revisions = replicaSets.ifEmpty { items(revisionList.await()) }
      page = when (key.kind) {
        "Job" -> KindPages.job(raw)
        "ReplicaSet" -> KindPages.replicaSet(raw)
        else -> KindPages.workload(raw, key.kind, revisions).also { facts = it.details }
      }.let { it.copy(entries = ImageBuilds.told(it.entries, pods, data?.nodes?.last?.value?.value.orEmpty())) }
      scaleUp?.takeIf { it.coming }?.let { facts = listOf(txt(R.string.label_node_autoscaler) to it.said) + facts }
      setClaims.await()?.let { claims ->
        page = page?.let { it.copy(lists = it.lists + listOfNotNull(SetClaims.list(raw, claims, data?.volumeUse?.last?.value?.value))) }
        ofSet = SetClaims.grow(raw, claims)
      }
      val nodes = data?.nodes?.last?.value?.value.orEmpty()
      if (key.kind in PodSpread.KINDS) {
        PodSpread.of(pods, nodes)?.let { spread ->
          val line = txt(R.string.label_runs_on) to spread.said
          // A detail, unless the loss of one machine or one zone takes every copy.
          if (spread.narrow) page = page?.let { it.copy(rows = it.rows + line) } else facts = facts + line
        }
      }
      if (key.kind == "DaemonSet" && podsRefused == null) {
        val leftOut = DaemonNodes.leftOut(raw, nodes, pods)
        page = page?.let { it.copy(lists = it.lists + listOfNotNull(leftOut)) }
      }
      links += readLinks(client, raw, pods)
      if (type.group == "apps") {
        val hpa = Autoscalers.targeting(autoscalerList.await(), key.kind, key.name)
        autoscaler = hpa?.let(Autoscalers::hold)
        val templateLabels = raw.path("spec", "template", "metadata", "labels")?.jsonObject?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
        guards = IntegrationModules.guardRows(hpa, moduleGuards.await(), pods, autoscalerList.await()) + Budgets.rows(Budgets.covering(budgetList.await(), templateLabels))
      }
    }
  }

  private suspend fun ofClaim(client: KubeClient, raw: JsonObject, namespacePods: Deferred<WorkloadPods?>, eventRead: Deferred<Result<List<KubeEvent>>>): Family {
    val ns = key.namespace
    val uid = raw.path("metadata", "uid")?.str().orEmpty()
    return Family(raw(key.kind)).apply {
      val read = namespacePods.await()
      podsRefused = read?.refused
      val users = read?.pods.orEmpty().filter { p -> p.spec.volumes.any { it.persistentVolumeClaim?.claimName == key.name } }
      users.forEach { links += Link(txt(R.string.link_pod), it.metadata.name, ObjectKey("Pod", ns, it.metadata.name)) }
      // A claim one replica of a StatefulSet mounts has others like it, which fill the same way.
      val mounts = users.firstOrNull { it.workload.kind == "StatefulSet" }
      if (mounts != null && ns != null)
        ofSet =
          runCatching {
              coroutineScope {
                val set = async { client.raw("/apis/apps/v1/namespaces/$ns/statefulsets/${mounts.workload.name}") }
                val others = items(client.raw("/api/v1/namespaces/$ns/persistentvolumeclaims"))
                SetClaims.beside(key.name, mounts.metadata.name, set.await(), others)
              }
            }
            .getOrNull()
      val named = if (read != null && read.refused == null && users.isEmpty()) NamedBy.read(client, Ref("PersistentVolumeClaim", ns, key.name)) else null
      val claim = KindPages.pvc(raw, users.map { it.metadata.name }.takeIf { read?.refused == null }, named)
      volume = ClaimVolume(raw.path("spec", "volumeName")?.str()?.ifEmpty { null }, VolumeFiles.users(key.name, users).takeIf { read?.refused == null })
      page = claim
      links += claim.links.map(::linkOf)
      headline = claim.stats.first().value
      if (raw.path("status", "phase")?.str() != "Bound") {
        val unbound = KubeClient.json.decodeFromJsonElement(Claim.serializer(), raw)
        val wait = ClaimReads.wait(client, unbound, users.takeIf { read != null && read.refused == null }, ClaimGrowth.setBy(raw)?.let { "${it.kind} ${it.name}" })
        ObjectStates.unbound(unbound, EventFold.about(eventRead.await().getOrDefault(emptyList()), uid), data?.pendingClaims?.last?.value?.value, java.time.Instant.now(), wait).let {
          problem = it.problem
          health = it.health
          remake = wait != null && wait.remake && (wait.noClass || it.health == PageHealth.WARN)
        }
      } else if (ns != null) {
        val growth = ClaimGrowth.of(raw)
        val filling = ObjectStates.filling(data?.volumeUse?.last?.value?.value?.of(ns, key.name))
        ObjectStates.bound(growth, users.isNotEmpty().takeIf { read != null && read.refused == null }, filling, EventFold.about(eventRead.await().getOrDefault(emptyList()), uid))?.let {
          headline = it.headline ?: headline
          problem = it.problem
          health = it.health
        }
        if (_growing.getAndUpdate { growth != null } && growth == null) viewModelScope.launch { measured() }
      }
      // While it is being deleted, the loss of its data comes first: until it goes, the data can be saved.
      if (raw.path("metadata", "deletionTimestamp") != null) {
        val policy = ClaimReads.policy(client, raw.path("spec", "volumeName")?.str())
        problem = if (policy == "Delete") ObjectStates.fate(policy) else problem ?: ObjectStates.fate(policy)
      }
    }
  }

  /** The pod a [line] of the shared list tells, with its containers named and how they ended; null when it is gone, not readable, or fails no more. */
  private suspend fun whole(client: KubeClient, line: KubePod): KubePod? =
    try {
      client.getPod(line.metadata.namespace.orEmpty(), line.metadata.name).takeIf { it.problem != null }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  private suspend fun ofCronJob(client: KubeClient, raw: JsonObject, jobList: Deferred<CronJobRuns.Read?>): Family {
    val ns = key.namespace
    return Family(raw(key.kind)).apply {
      val read = jobList.await()
      val listed = read?.jobs.orEmpty().sortedByDescending { it.path("metadata", "creationTimestamp")?.str() }
      page = KindPages.cronJob(raw, listed, failed = read?.failure?.let { app.failure(it) })
      // With a run not read, the last of the others is not the last: how it went tells nothing of the CronJob.
      val jobs = listed.takeIf { read?.failure == null }.orEmpty()
      latestRun = jobs.firstOrNull()?.path("metadata", "name")?.str()
      val runs = data?.pods?.last?.value?.value.orEmpty().filter { it.namespace == ns }.map { it.asPod() }
      blamed = ObjectStates.cronJobBlames(jobs, runs)?.let { line -> whole(client, line) ?: line }
      runFailure = ObjectStates.cronJobWhy(jobs)
      ObjectStates.cronJob(raw, jobs, java.time.Instant.now(), runs).let { state ->
        headline = state.headline ?: headline
        problem = state.problem
        health = state.health
      }
      podLabels = TemplateRefs.podLabels(raw, key.kind)
      servicesAt = links.size
      links += templateLinks(raw, key.kind, ns)
    }
  }

  private suspend fun ofService(client: KubeClient, raw: JsonObject, endpointSlices: Deferred<Result<JsonObject?>?>, workloadPods: Deferred<WorkloadPods?>, eventRead: Deferred<Result<List<KubeEvent>>>): Family =
    Family(raw(key.kind)).apply {
      forwardBlock = ForwardPorts.serviceBlock(raw)
      val read = endpointSlices.await()
      val slices = read?.getOrNull()
      if (raw.path("spec", "type")?.str() != Services.EXTERNAL_NAME) endpointsUnread = read?.exceptionOrNull()?.let { if (it is CancellationException) throw it else app.failure(it) }
      val picked = workloadPods.await()
      podsRefused = picked?.refused
      picksPods = ObjectLists.pods(picked?.pods.orEmpty())
      val machines = NodePorts.urls(raw, picksPods, data?.nodes?.last?.value?.value.orEmpty())
      urls = ObjectFacts.serviceUrls(raw) + machines.mapNotNull { (at, url) -> url?.let { at to it } }
      facts = ObjectFacts.service(raw, picksPods, machines.keys)
      Services.workloads(picksPods).forEach { w -> links += Link(raw(w.kind.lowercase()), w.name, ObjectKey(w.kind, w.namespace, w.name)) }
      Services.state(raw, slices, picked?.pods).let { state ->
        headline = state.headline ?: headline
        problem = state.problem
        health = state.health
      }
      if (raw.path("spec", "type")?.str() == Services.EXTERNAL_NAME) {
        val named = ExternalNames.read(client, raw)
        named.service?.let { links += linkOf(txt(R.string.link_svc) to it) }
        problem = named.problem
        health = named.health
      }
      if (problem != null && picked?.pods?.isEmpty() == true)
        // The closest is told only among all of them: one kind that could not be read may hold it.
        NamedBy.workloads(client, key.namespace).takeIf { null !in it }?.let { ServiceMakers.of(raw, it.filterNotNull().flatten()) }?.let { maker ->
          links += Link(raw(maker.workload.kind.lowercase()), maker.workload.name, ObjectKey(maker.workload.kind, key.namespace, maker.workload.name))
          problem = if (maker.off) maker.said else listOfNotNull(problem, maker.said).joined("\n")
        }
      if (problem == null && LoadBalancers.isStuck(raw, java.time.Instant.now())) {
        problem = listOfNotNull(txt(R.string.service_no_address), LoadBalancers.why(raw) { eventRead.await().getOrNull().orEmpty() }?.let { raw(it) }).joined("\n")
        health = PageHealth.WARN
      }
      // The table of every endpoint is on the page of its slice: the Service lists its pods, its slices, and the endpoints not ready that are none of these pods.
      val listed = picksPods.mapTo(HashSet()) { it.metadata.name }
      endpoints = slices?.let { ObjectFacts.endpoints(it) }.orEmpty().filter { !it.ready && it.pod !in listed }
      page = KindPage(listTitle = txt(R.string.list_endpoint_slices), entries = slices?.let { EndpointSlices.rows(it, needPort = Services.declaresPorts(raw)) }.orEmpty())
    }

  private fun ofNode(raw: JsonObject): Family =
    Family(raw(key.kind)).apply {
      // The page of a machine shows it: as kubectl words its state, with what the kubelet last said when it is not ready.
      page = KindPages.node(raw)
      val ready = (raw.path("status", "conditions") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.path("type")?.str() == "Ready" }
      val isReady = ready?.path("status")?.str() == "True"
      val cordoned = raw.path("spec", "unschedulable")?.str() == "true"
      val now = Instant.now()
      val node = KubeClient.json.decodeFromJsonElement(KubeNode.serializer(), raw)
      val joins = node.joiningSince(now) != null
      val closed = node.leftClosed(now)
      headline = listOfNotNull(raw(if (isReady) "Ready" else "NotReady"), txt(R.string.page_joining).takeIf { joins }, txt(R.string.page_cordoned).takeIf { cordoned }, txt(R.string.page_closed).takeIf { closed != null }).joined(" · ")
      if (!isReady) problem = listOfNotNull(ready?.path("reason")?.str(), ready?.path("message")?.str()).joinToString(": ").ifEmpty { null }?.let(::raw)
      if (closed != null) problem = txt(R.string.page_closed_by, closed.taint, ObjectFacts.age(Duration.between(closed.since, now)))
      health = if (joins) PageHealth.PENDING else if (!isReady) PageHealth.FAIL else PageHealth.WARN.takeIf { cordoned || closed != null }
    }

  /** An autoscaler, a budget over pods, or a namespace. */
  private suspend fun ofNamespaced(
    client: KubeClient,
    type: ResourceType,
    raw: JsonObject,
    index: MetadataIndex?,
    workloadPods: Deferred<WorkloadPods?>,
    eventRead: Deferred<Result<List<KubeEvent>>>,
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
          key.kind == "HorizontalPodAutoscaler" && type.group == "autoscaling" -> Autoscalers.page(raw, events = eventRead.await().getOrNull().orEmpty()).also { autoscaler = Autoscalers.hold(raw) }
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
            quotas = QuotaReads.uses(client, key.name, quotaList.await(), nsPods)
            val policies = NetworkPolicyPages.namespaceList(policyLists.awaitAll().filterNotNull().flatten())
            Namespaces.page(raw, nsPods, index.heldIn(key.name), limitRangeList.await()).let { p -> if (policies == null) p else p.copy(lists = p.lists + policies) }
          }
          else -> null
        }
      own?.let {
        page = it
        it.headline?.let { h -> headline = h }
        problem = it.problem
        found = it.found
        health = it.health
        links += it.links.map(::linkOf)
      }
    }
  }

  /** The [page] of a ConfigMap or a Secret, with who reads it; that no pod does is left out when something else is known to need it ([used]). */
  private suspend fun ofRead(client: KubeClient, raw: JsonObject, page: KindPage, readerPods: Deferred<Readers.Pods?>, used: Boolean): Family {
    val pods = readerPods.await()
    suspend fun named() = NamedBy.read(client, Ref(key.kind, key.namespace, key.name))
    val read = pods?.items?.let { Readers.list(raw, key.kind, it) }
    val readers =
      when {
        read == null -> if (pods?.items != null && Readers.aside(raw, key.kind)) Readers.named(named()) else null
        read.entries.isEmpty() -> Readers.unread(read, named())
        else -> read
      }
    return ofPage(page.copy(lists = page.lists + listOfNotNull(readers?.takeUnless { used && it.entries.isEmpty() && it.unread.isEmpty() }))).apply {
      podsRefused = pods?.refused
      readerRestart = read?.let { ReaderRestart.of(key.namespace.orEmpty(), key.name, it) }
    }
  }

  /** A kind whose [own] page says all there is to say of it, its state and what it points at included. */
  private fun ofPage(own: KindPage): Family =
    Family(raw(key.kind)).apply {
      val shown = own.withoutLinked(Words::say)
      page = shown
      headline = own.headline ?: headline
      problem = own.problem
      health = own.health
      links += shown.links.map(::linkOf)
    }

  private suspend fun ofAccount(client: KubeClient, raw: JsonObject, namespacePods: Deferred<WorkloadPods?>): Family {
    val bindings = Bindings.everywhere(client, key.namespace)
    val allowed = Bindings.allowed(client, key.namespace.orEmpty(), key.name, bindings.bindings)
    val read = namespacePods.await()
    val account = Bindings.account(raw, bindings, read?.pods, bindings.failure?.let { app.failure(it).sentence }, allowed)
    return Family(raw(key.kind)).apply {
      page = account
      podsRefused = read?.refused
      links += account.links.map(::linkOf)
    }
  }

  /** [page], the rules of a role, with who the bindings give it to: a Role's are in its namespace. */
  private suspend fun withHolders(client: KubeClient, page: KindPage): KindPage {
    val ns = key.namespace
    val bindings = if (ns != null) Bindings.ofNamespace(client, ns) else Bindings.everywhere(client)
    return Bindings.held(page, key.kind, ns, key.name, bindings, bindings.failure?.let { app.failure(it).sentence })
  }

  /** Any kind without a reading of its own above, those of the integrations included: [designed] when Lookout has a page for it. */
  private suspend fun ofCustom(
    client: KubeClient,
    type: ResourceType,
    raw: JsonObject,
    designed: Boolean,
    versionOf: VersionOf,
    modulePage: Deferred<KindPage?>,
  ): Family {
    val ns = key.namespace
    return Family(raw(key.kind)).apply {
      // Any other kind, CRDs included, as the list of its kind reads it.
      ObjectStates.custom(raw).let { state ->
        headline = state.headline ?: headline
        problem = state.problem
        health = state.health
      }
      val policy = if (designed) NetworkPolicies.read(type.group, key.kind, raw) else null
      // Kinds of the integrations without a screen get their own page, with its reading of the state.
      val designedPage =
        when {
          !designed -> null
          type.group == EndpointSlices.GROUP && key.kind == "EndpointSlice" -> EndpointSlices.page(raw)
          type.group == Leases.GROUP && key.kind == Leases.KIND -> Leases.read(client, raw, ClusterClock.now(client))
          type.group == SigningRequests.GROUP && key.kind == SigningRequests.KIND -> SigningRequests.page(client, raw, java.time.Instant.now())
          type.group == ApiServices.GROUP && key.kind == ApiServices.KIND -> ApiServices.page(client, raw, java.time.Instant.now())
          type.group == CsiNodes.GROUP && key.kind == CsiNodes.KIND -> CsiNodes.read(client, raw)
          type.group.isEmpty() && key.kind == "PersistentVolume" -> PersistentVolumes.read(client, raw, java.time.Instant.now())
          type.group == VolumeSnapshots.GROUP && key.kind == "VolumeSnapshot" -> VolumeSnapshots.read(client, raw)
          type.group == GatewayPages.GROUP -> {
            val related = GatewayReads.related(client, key.kind, raw, versionOf)
            // A Gateway a route names that could not be read is told in a row: the route's own status still says whether it took the route.
            val unread = related.unread.map { (name, e) -> txt(R.string.label_gateway) to txt(R.string.intg_gateway_unread, name, app.failure(e).sentence) }
            GatewayPages.of(key.kind, raw, related)?.let { it.copy(rows = it.rows + unread) }
          }
          policy != null -> policyPage(client, policy)
          type.group == Bindings.GROUP && key.kind in Bindings.ROLES -> ClusterPages.of(type.group, key.kind, raw)?.let { withHolders(client, it) }
          else -> ClusterPages.of(type.group, key.kind, raw) ?: modulePage.await()
        }
      if (key.builtIn == "ResourceQuota" && ns != null) quotas = QuotaReads.uses(client, ns, listOf(raw), WorkloadPods.readOrFailure { client.listPods(ns).items }.pods)
      // A legacy Endpoints object opens on the plain page; its Service lists the slices that replace it.
      if (key.kind == "Endpoints" && type.group.isEmpty()) links += Link(txt(R.string.link_svc), key.name, ObjectKey("Service", ns, key.name))
      designedPage?.withoutLinked(Words::say)?.let {
        page = it
        ObjectStates.designed(ObjectState(headline, problem, health), it).let { state ->
          headline = state.headline ?: headline
          problem = state.problem
          health = state.health
        }
        found = joined("\n", found, it.found)
        facts = facts + it.details
        links += it.links.map(::linkOf)
        it.pods?.let { running -> pods = ObjectLists.pods(running) }
        podsRefused = it.podsRefused ?: podsRefused
      }
      designedObject = if (designed) DesignedObjects.of(type.group, key.kind, raw) else null
      designedObject?.headline?.let {
        headline = it
        health = designedObject?.health
      }
      if (designedObject == null) page = page ?: PlainFields.page(raw)
      if (designedPage?.stopped == null)
        UnseenChange.told(ObjectState(headline, problem, health), raw, java.time.Instant.now()).let { state ->
          problem = state.problem
          health = state.health
        }
    }
  }

  /** What the Events tab shows, and why it may miss some. */
  private class TabEvents(val about: List<KubeEvent>, val rows: List<EventRow>, val failure: ReadFailure?)

  /**
   * The events about the object ([own]) and, for a workload, about its [pods] and the ReplicaSets
   * of a Deployment ([sets]): what happens to a workload is told on them. Those that say why the
   * cluster put out a pod that is gone are found by the name its controller gave it.
   */
  private suspend fun tabEvents(client: KubeClient, read: Deferred<JsonObject>, own: Deferred<Result<List<KubeEvent>>>, pods: Deferred<WorkloadPods?>, sets: Deferred<JsonObject?>): TabEvents {
    val ns = key.namespace
    val made = if (ns != null && key.builtIn in MAKES_PODS) pods.await()?.pods.orEmpty() else emptyList()
    val ofMade = runCatching { if (ns != null && key.builtIn in MAKES_PODS) eventsOf(client, ns, made) else emptyList() }
    val events = (own.await().getOrDefault(emptyList()) + ofMade.getOrDefault(emptyList())).distinctBy { it.metadata.uid.ifEmpty { it.metadata.name } }
    val failure = (own.await().exceptionOrNull() ?: ofMade.exceptionOrNull())?.let { if (it is CancellationException) throw it else ReadFailure.of(it) }
    val uids = madeUids(read.await().path("metadata", "uid")?.str().orEmpty(), made, items(sets.await()))
    val ends = if (ns != null && key.builtIn in MAKES_PODS) PodEnds.among(events, Regex(LogQueries.podPattern(key.kind, key.name)), uids) else emptyList()
    val held = heldPods()
    val about = (EventFold.about(events, uids) + ends).map { PodEnds.named(it, held) }
    return TabEvents(about, EventFold.rows(about, warningsOnly = false, foldRepeats = true), failure)
  }

  /** The events about [pods], among others when they are many, those that say why others of [ns] are gone, and for a Deployment those about its ReplicaSets. */
  private suspend fun eventsOf(client: KubeClient, ns: String, pods: List<KubePod>): List<KubeEvent> = coroutineScope {
    val ofSets = async { if (key.kind == "Deployment") client.listEvents(ns, "ReplicaSet").items else emptyList() }
    // A few pods are asked for by name: a busy namespace holds thousands of events of other pods.
    val many = pods.size > PODS_BY_NAME
    val ofEnds = if (many || !PodEnds.recent(pods, Instant.now())) emptyList() else PodEnds.ASKED.map { async { client.podEvents(ns, it) } }
    val ofPods = if (many) client.listEvents(ns, "Pod").items else pods.map { async { client.eventsAbout(ns, "Pod", it.metadata.name).items } }.awaitAll().flatten()
    ofSets.await() + ofPods + ofEnds.awaitAll().flatten()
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
   * The Jobs the CronJob [cronJob] of [namespace] started, each read by its name: their owners
   * come from the cluster's shared list when it is recent enough, else from a metadata list of
   * the namespace's Jobs, kept until a run may have been added ([CronJobRuns.holdsEveryRun]).
   */
  private suspend fun cronJobRuns(client: KubeClient, namespace: String, cronJob: JsonObject): CronJobRuns.Read {
    val shared = data?.jobRuns?.last?.value?.let { l -> l.value?.let { Runs(it.cronJobs, l.fetchedAt) } }
    val owners =
      listOfNotNull(knownRuns, shared).firstOrNull { CronJobRuns.holdsEveryRun(it.owners, it.readAt, namespace, key.name, cronJob) }?.owners
        ?: try {
          client.jobRuns(namespace).cronJobs.also { knownRuns = Runs(it, System.currentTimeMillis()) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          return CronJobRuns.Read(emptyList(), e)
        }
    val path = "/apis/batch/v1/namespaces/" + java.net.URLEncoder.encode(namespace, "UTF-8") + "/jobs/"
    return CronJobRuns.read(CronJobRuns.names(owners, namespace, key.name, cronJob)) { name -> client.raw(path + java.net.URLEncoder.encode(name, "UTF-8")) }
  }

  /** The HorizontalPodAutoscalers of [namespace]; none where they cannot be listed. */
  companion object {
    /** The least time between two reads of a page whose rollout or operation moves. */
    private const val LIVE_GAP = 5_000L

    /** How often a kubelet measures its volumes, with a little more for the read to come after it. */
    private const val KUBELET_MEASURES = 75_000L

    /** The kinds whose page lists the backups that cover the object while it is there. */
    private val COVERED = setOf("PersistentVolumeClaim", "Namespace")

    /** The kinds whose pods write logs under a name a log store can be asked for. */
    private val LOGGED = setOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /** The kinds whose pods a webhook down may turn away: their page tells it on its Admission tab. */
    private val WORKLOADS = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job", "CronJob")

    /** The kinds whose page lists the pods of its namespace that use the object. */
    private val LISTS_USERS = setOf("PersistentVolumeClaim", "ServiceAccount")

    /** The kinds whose page lists the workloads that read the object. */
    private val READ_BY_PODS = setOf("ConfigMap", "Secret")

    /** The kinds whose Events tab holds the events of the pods they make too. */
    private val MAKES_PODS = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /** Up to this many pods of a workload have their events asked for one by one; more are found among those of the namespace. */
    private const val PODS_BY_NAME = 5

    /** The kinds whose page lists the pods their label selector picks; a budget lists them as its own entries. */
    private val SELECTED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job", "PodDisruptionBudget", "Service")

    /** The kinds whose page names the disruption budgets over their pods. */
    private val GUARDED = setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet")

    /** The kinds whose page names the VerticalPodAutoscaler that sizes their pods. */

    /** The kinds whose page links the Services in front of their pods. */
    private val WITH_SERVICES = setOf("Pod", "Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Job")

    /**
     * How many pods of a workload are ready, of how many it wants. During a surge more are ready
     * than wanted: the headline then says all are, and the rollout block tells new pods from old.
     */
    fun readyOf(ready: Int, want: Int): Txt = txt(R.string.object_ready_of, ready.coerceAtMost(want), want)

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
