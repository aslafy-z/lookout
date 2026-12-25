package casa.nerds.lookout.integrations

import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.WorkloadLive
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Autoscalers
import casa.nerds.lookout.kube.Change
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.FormCustom
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Kept
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleObject
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.NamedBy
import casa.nerds.lookout.kube.Partial
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.PoolLabel
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ScaleUpWord
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.navigation.IntegrationScreen
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/**
 * What one integration brings to Now, the widget, the snapshot, the pins, the owner of an
 * object, its page, what can be done to it and the sheet of a delete, which ask [IntegrationModules] and
 * name none. It returns data, which the shared code draws. It is given a client by
 * [casa.nerds.lookout.data.ClusterData] for its reads only: a change it only describes
 * ([actions]), and ClusterData sends it. [R] is what one read brings back.
 */
interface IntegrationModule<R> {
  val kind: IntegrationKind

  /** The integrations it is read for, any of them found: more than its own [kind] when one read covers several. */
  val kinds: Set<IntegrationKind>
    get() = setOf(kind)

  /** The lists [read] makes, for Now to say when the credentials may not read one whole. */
  val lists: Set<Listed>

  /** The kinds whose trouble [problems] tells, by group: a pin of one with no item is known to be fine. */
  val watched: Map<String, Set<String>>

  /** Whether what Now says of the objects of [kind] is the module's own to tell: those it reads, and those it has a page for. */
  fun tells(kind: ApiKind): Boolean =
    kind.kind in watched[kind.type.group].orEmpty() || known.any { it.group == kind.type.group && it.kind == kind.kind } || lists.any { it.group == kind.type.group && it.resource == kind.type.plural }

  /** How often [read] is made while Now shows. */
  val pace: ReadPace
    get() = ReadPace.SLOW

  /** What the ids of its items end with. A snooze is stored by it, so it never changes. */
  val reasonClass: String
    get() = kind.name.lowercase()

  /** The same for an item of [kind], for a module whose kinds are not in the same sort of trouble. */
  fun reasonClass(kind: String): String = reasonClass

  /** Reads what [problems] is worked out from. */
  suspend fun read(kube: KubeClient, versionOf: VersionOf): R

  /** The same with the lists Lookout already holds, for a read that need not make them again. */
  suspend fun read(kube: KubeClient, versionOf: VersionOf, shared: SharedLists): R = read(kube, versionOf)

  /** How many entries of its lists [read] left out as they could not be read: the screen that shows the others counts them. */
  fun unread(read: R): Int = Kept.unread(read)

  /** What of [read] needs a person at [now], the worst first. */
  fun problems(read: R, now: Instant): List<AttentionItem.OfModule>

  /** Whether a row says the namespace of an item: not where all of them live in the integration's own. */
  val placed: Boolean
    get() = true

  /** What a row calls an item of [kind]: more than the kind for one that several integrations have (a Restore), empty for one whose name says it all. */
  fun named(kind: String): Txt = raw(kind)

  /** The same when the last read told [before], for an object whose state says nothing while it tries again. */
  fun problems(read: R, now: Instant, before: List<AttentionItem.OfModule>): List<AttentionItem.OfModule> = problems(read, now)

  /** Whether [others], what all the modules tell, already say what [item] does, and more: it is left out then. */
  fun toldBy(item: AttentionItem.OfModule, others: List<AttentionItem>): Boolean = false

  /** Whether [trouble] is about when something runs, not about how it went: it is snoozed on its own, so that a failure is still told. */
  fun timing(trouble: String): Boolean = false

  /** What of [read] runs soon after [now], for "Coming up"; null for an integration that schedules nothing. */
  fun runsAhead(read: R, now: Instant): List<ComingUp.Run>? = null

  /** What of [read] moves at [now] and needs no person yet, for Now to list after every item. */
  fun underWay(read: R, now: Instant): List<AttentionItem.OfModule> = emptyList()

  /** What [read] says changed lately at [now], for "Changed lately". */
  fun changes(read: R, now: Instant): List<Change> = emptyList()

  /** The workloads its objects manage, each with the object to open for it; null for an integration that manages none. */
  fun owners(read: R): Map<WorkloadRef, Owner>? = null

  /** [read] kept current between two reads by watches of its own while a screen shows it; [stale] asks for a new read. Null without any. */
  fun live(read: Flow<Loaded<R>>, objects: LiveObjects, stale: () -> Unit): Flow<Loaded<R>>? = null

  /** The time in ms between two reads after [read], for a list that costs more as it grows; null for that of [pace]. */
  fun every(read: R): Long? = null

  /** The certificates of [read] close to their end at [now] and not told by [problems], for "Coming up". */
  fun endsAhead(read: R, now: Instant): List<ComingUp.Certificate> = emptyList()

  /** The alerts [read] says are firing, with nothing told before the first one; null for an integration that alerts of nothing. */
  fun firing(read: R?): Firing? = null

  /** Its tile on Now from [read], null before the first one; none for a module without a tile, or with nothing to put on it. */
  fun tile(read: R?): ModuleTile? = null

  /** What its [tile] opens while Now lists [items] of it. */
  fun opens(tile: ModuleTile, items: List<AttentionItem.OfModule>): ModuleObject? = tile.opens

  /** The screen its tile opens, for a module that has one. */
  val screen: NavKey?
    get() = null

  /** The screen that shows the object at [key] in place of the object page; null for one the object page shows. */
  fun screenOf(key: ObjectKey): IntegrationScreen? = null

  /** The type of the Secrets that hold its own state: their pages offer no unpacked value, as its screens show what is in them. */
  val stateSecret: String?
    get() = null

  /** The annotation of a Secret whose certificate an object of this integration renews: that object knows when it is due, and tells when it is late. */
  val renews: String?
    get() = null

  /** The screen [item] opens, for one told on a screen and not on the page of an object. */
  fun target(item: AttentionItem.OfModule): NavKey? = null

  /** What the objects of [read] that do not work say of it in a word, by name, for their rows in Search. */
  fun states(read: R): Map<String, Txt> = emptyMap()

  /** The group and the kind of the objects [states] tells of; null when it tells of none. */
  val stated: Pair<String, String>?
    get() = null

  /** The versions of its kinds that Lookout's designed code knows ([casa.nerds.lookout.kube.KnownVersions]). */
  val known: List<Known>
    get() = emptyList()

  /** Its kinds whose objects Search finds by name, each at a version of [known]. */
  val searched: List<ResourceType>
    get() = emptyList()

  /** The short names people type in Search for its kinds, in lower case, each with its kind. */
  val words: Map<String, String>
    get() = emptyMap()

  /** Its kinds that the API server does not serve: Search lists their objects from [indexed]. */
  val unserved: Set<String>
    get() = emptySet()

  /** The objects of [read] of an [unserved] kind, as Search lists them. */
  fun indexed(read: R): List<IndexedObject> = emptyList()

  /** What manages [obj], by the marks this integration leaves on what it applies; null when it has none. */
  suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? = null

  /** Whether an [owner] is known whole only with what [read] brings back ([settled]). */
  val settles: Boolean
    get() = false

  /** [owner] with what [read] adds to it, null when that could not be read; null when it turns out to own nothing. */
  fun settled(owner: Owner, read: R?): Owner? = owner

  /** The object at [key] as an owner, for one kept from an earlier run; null for a kind that owns nothing. */
  fun ownerAt(key: ObjectKey): Owner? = null

  /** The page of [obj], a [kind] of [group], from the object alone; null for a kind without a page of its own. */
  fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = null

  /**
   * The same with what the page lists beside the object, for a kind that has more to read. Null
   * for any other kind, told before [PageObject.json] is waited for: every module is asked in turn.
   */
  suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = null

  /** What the page of a built-in object links to that this integration made or keeps for it. */
  suspend fun links(of: PageObject, kube: KubeClient, versionOf: VersionOf): List<Pair<Txt, Ref>> = emptyList()

  /** What this integration has about [of], a built-in object or one of the Gateway API, listed at the end of its page; null for nothing. */
  suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): EntryList? = null

  /** The objects of this integration that send traffic to the Service [of], a line each, and its kinds that may and could not be read ([casa.nerds.lookout.kube.RoutedBy]). */
  suspend fun routes(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found = NamedBy.Found()

  /** The objects of this integration that need the Secret [of] or copy it out of the cluster, a line each, and its kinds that may and could not be read ([casa.nerds.lookout.kube.ServedWith]). */
  suspend fun needing(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found = NamedBy.Found()

  /** The object of this integration that changes the pods of the workload [of], listed on its page with the other guards; null without one. */
  suspend fun guard(of: PageObject, kube: KubeClient, versionOf: VersionOf): WorkloadGuard? = null

  /**
   * What the marks of [obj], an object of any kind in [group], link it to. [read] is what the
   * module holds now, null before its first read: nothing is waited for. [on] tells whether an
   * integration is found and not turned off.
   */
  fun marked(obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: R?): List<ModuleLink> = emptyList()

  /**
   * What of this integration is to make the object [name] of [namespace], a [kind] of no API group
   * that the cluster lacks, as far as [read], what the module holds, tells it.
   */
  fun makers(kind: String, namespace: String, name: String, read: R?): List<ModuleLink> = emptyList()

  /** The backups among what the module holds ([read], null before its first read) that cover [of] at [now], in any order. */
  fun covers(of: Covered, read: R?, now: Instant): List<Cover> = emptyList()

  /** Whether [read] holds what a link to check ([ModuleLink.check]) opens at [target]; null when it could not be read. */
  fun holds(target: NavKey, read: R?): Boolean = true

  /** What its event [reason] with [message] on a pod that waits for a node says, for a node autoscaler; null for any other event. */
  fun scaleUp(reason: String, message: String): ScaleUpWord? = null

  /** The taint it puts on a node before it takes it away, for a node autoscaler. */
  val removalTaint: String?
    get() = null

  /** The labels it puts on a node to name its pool, in the order they are tried. */
  val poolLabels: List<PoolLabel>
    get() = emptyList()

  /** What the form of a new [kind] of [group], one of its own, has over the one its schema gives; null for nothing. */
  fun form(group: String, kind: String): FormCustom? = null

  /** The paths, as keys from the root of [obj], a [kind] of [group], and the index of an item in a list, of the fields that may hold a credential in clear: they are masked wherever the object shows. */
  fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> = emptyList()

  /** The kinds with [credentials] of their own: a YAML being typed that names one is not kept in clear, and an address their status or their events tell stops at its host. */
  val sensitive: Set<String>
    get() = emptySet()

  /** What a person can do to [obj], a [kind] of [group] served at [path], given its state. */
  fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = emptyList()

  /** Whether a [kind] of [group] is deleted as any object is; false for one that one of its [actions] deletes with what it holds outside the cluster. */
  fun deletable(kind: String, group: String?): Boolean = true

  /** What is said of the delete of a [kind] of [group] until [deleted] answers, or when it fails; null for a kind whose delete is like any other. A null group is one not known. */
  fun deletes(kind: String, group: String?): ModuleDelete? = null

  /** What goes with [obj], for the kinds of each cluster's own, which an integration knows by their shape alone; null when it is not the integration's. */
  fun deletes(obj: JsonObject): ModuleDelete? = null

  /** What goes with the object of [uid] at [path], of a [kind] that [deletes] knows, read now; null when it is not the integration's after all. */
  suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? = deletes(kind, group)

  /** What an object of this integration does elsewhere once [of], an object of Kubernetes, is gone, read now; null when none does anything. What it cannot read is said, not thrown: other modules answer too. */
  suspend fun followed(of: Ref, kube: KubeClient, versionOf: VersionOf): ModuleDelete? = null

  /** The kinds whose objects take more with them than the cluster deletes itself: the sheets of a Namespace and of a CustomResourceDefinition say so. */
  val reaching: List<Reaching>
    get() = emptyList()

  /** The same of a [kind] of the cluster's own, by what discovery says of it; null when it is not the integration's, or its objects take nothing more. */
  fun reachingOf(kind: ApiKind): Reaching? = null

  /** The title of a card of several items in the same [trouble]; it takes their count, then [trouble]. Null keeps each a card of its own. */
  @StringRes fun groupTitle(trouble: String): Int?
}

/**
 * The object a page shows, in a cluster whose integrations are [found]; not [discovered] when they were
 * not read yet, or could not be. Its [json] is read with what a module needs beside it, not before: [json] waits for it.
 */
class PageObject(
  val group: String,
  val kind: String,
  val namespace: String?,
  val name: String,
  val found: List<Integration> = emptyList(),
  private val discovered: Boolean = true,
  val json: suspend () -> JsonObject,
) {
  /**
   * What [read] finds among the [kinds] of the integration [of], in its API [group]: nothing where the
   * cluster has no such integration. Where that is not known, the kinds it serves tell. They are told
   * as not read when those could not be read, or when it serves them at no version Lookout knows.
   */
  suspend fun among(of: IntegrationKind, group: String, kinds: List<String>, versionOf: VersionOf, read: suspend () -> NamedBy.Found): NamedBy.Found {
    val there = found.filter { it.kind == of }
    return when {
      there.any { !it.unread } -> read()
      there.isNotEmpty() -> NamedBy.Found(unread = kinds)
      discovered -> NamedBy.Found()
      // Asked once: each kind would wait for the same answer in its turn.
      runCatching { versionOf(group, kinds.first()) }.isFailure -> NamedBy.Found(unread = kinds)
      else -> read()
    }
  }
}

/** The [row] of an object that changes the pods of a workload, given these pods and the HorizontalPodAutoscalers of its namespace. */
fun interface WorkloadGuard {
  fun row(pods: List<KubePod>, autoscalers: List<JsonObject>): Entry

  /** The name of the HorizontalPodAutoscaler this object made for the workload, whose state its own [row] tells. */
  val autoscaler: String?
    get() = null
}

/** A chip of an object's page: [name], said to be [said], opens [target]. With [check], it shows only once the read of that module holds its target ([IntegrationModule.holds]): the marks of an object may outlive what they name. */
class ModuleLink(val said: Txt, val name: String, val target: NavKey, val check: IntegrationKind? = null)

/** How often a module is read while Now shows: as the pods, as the counts of the workloads, or every five minutes. */
enum class ReadPace {
  PODS,
  WORKLOADS,
  SLOW,
}

/** What Lookout holds of the cluster as a module reads; a list not read yet is null. */
interface SharedLists {
  val pods: List<PodSummary>?
    get() = null

  val nodes: List<KubeNode>?
    get() = null

  /** The integrations found in the cluster. */
  suspend fun found(): List<Integration> = emptyList()

  /** The one of [kind] in use, null when none is found or it is turned off. */
  suspend fun active(kind: IntegrationKind): Integration? = null

  /** Nothing held. */
  object None : SharedLists
}

/** How many alerts fire ([count], null until read), how many of them are [critical], and those as Now's [items]. [machines] names the critical ones about a machine, by its Node's name or the host they were read from. */
data class Firing(val count: Int? = null, val critical: Int = 0, val items: List<AttentionItem.Alert> = emptyList(), val machines: Map<String, List<String>> = emptyMap())

/** What a module may watch of the cluster ([IntegrationModule.live]). */
interface LiveObjects {
  suspend fun versionOf(group: String, kind: String): String?

  /** The object [name] of [type] as it changes. */
  fun watch(type: ResourceType, namespace: String, name: String): Flow<WorkloadLive>
}

/**
 * One read of a module as Now takes it: what it brought back ([of]), what needs a
 * person ([trouble]) or moves ([underWay]), the certificates close to their end ([endsAhead]), what it
 * changed lately ([changes]), the workloads it manages ([owners]), the alerts [firing], its [tile],
 * the [states] of its objects, those that Search lists from it ([indexed]), how many entries it left out ([unread]), and what runs soon after an instant, null when it schedules nothing.
 */
class ModuleRead(
  private val read: Any?,
  val trouble: List<AttentionItem.OfModule>,
  val underWay: List<AttentionItem.OfModule>,
  val endsAhead: List<ComingUp.Certificate>,
  val changes: List<Change>,
  val owners: Map<WorkloadRef, Owner>?,
  val firing: Firing?,
  val tile: ModuleTile?,
  val states: Map<String, Txt>,
  val indexed: List<IndexedObject>,
  override val unread: Int,
  val runsAhead: (Instant) -> List<ComingUp.Run>?,
) : Partial {
  /** What the read of [module] brought back, for a screen that shows it whole; this must be a read of that module. */
  @Suppress("UNCHECKED_CAST") fun <R> of(module: IntegrationModule<R>): R = read as R

  companion object {
    /** What [module] tells of [read] at [now], after it told [before]. */
    fun <R> of(module: IntegrationModule<R>, read: R, now: Instant, before: List<AttentionItem.OfModule> = emptyList()): ModuleRead =
      ModuleRead(read, module.problems(read, now, before), module.underWay(read, now), module.endsAhead(read, now), module.changes(read, now), module.owners(read), module.firing(read), module.tile(read), module.states(read), module.indexed(read), module.unread(read)) { module.runsAhead(read, it) }
  }
}

object IntegrationModules {
  /** In the order Now lists their items of the same severity. */
  val all: List<IntegrationModule<*>> = listOf(ArgoModule, ArgoRolloutsModule, RookCephModule, LonghornModule, KarpenterModule, ClusterAutoscalerModule, VpaModule, KedaModule, ScrapeModule, CloudNativePgModule, FluxModule, GatewayApiModule, EnvoyGatewayModule, TraefikModule, AddressPoolsModule, KueueModule, CertManagerModule, ExternalSecretsModule, SealedSecretsModule, PolicyReportsModule, VeleroModule, KopiurModule, CrossplaneModule, HelmModule, AlertmanagerModule)

  /** Those that tell of alerts. */
  val alerting: List<IntegrationModule<*>> = all.filter { it.firing(null) != null }

  /** The versions of the kinds of every module ([IntegrationModule.known]). */
  val known: List<Known>
    get() = all.flatMap { it.known }

  /** The kinds of every module that Search finds the objects of ([IntegrationModule.searched]). */
  val searched: List<ResourceType>
    get() = all.flatMap { it.searched }

  /** What a node autoscaler says of a pod by its event [reason] with [message] ([IntegrationModule.scaleUp]). */
  fun scaleUp(reason: String, message: String): ScaleUpWord? = all.firstNotNullOfOrNull { it.scaleUp(reason, message) }

  /** The node autoscaler that takes a node with [taints] away ([IntegrationModule.removalTaint]). */
  fun removing(taints: Collection<String>): IntegrationKind? = all.firstOrNull { it.removalTaint in taints }?.kind

  /** The labels that name the pool of a node, of every module ([IntegrationModule.poolLabels]). */
  val poolLabels: List<PoolLabel>
    get() = all.flatMap { it.poolLabels }

  /** What a module gives the form of a [kind] of [group] ([IntegrationModule.form]). */
  fun form(group: String, kind: String): FormCustom? = all.firstNotNullOfOrNull { it.form(group, kind) }

  /** The fields of [obj], a [kind] of [group], that may hold a credential in clear, of every module ([IntegrationModule.credentials]). */
  fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> = all.flatMap { it.credentials(group, kind, obj) }

  /** The kinds of every module whose fields may hold a credential ([IntegrationModule.sensitive]). */
  val sensitive: Set<String>
    get() = all.flatMapTo(LinkedHashSet()) { it.sensitive }

  /** The screen that a module shows the object at [key] on ([IntegrationModule.screenOf]). */
  fun screenOf(key: ObjectKey): IntegrationScreen? = all.firstNotNullOfOrNull { it.screenOf(key) }

  /** Whether a Secret of [type] holds the state of an integration ([IntegrationModule.stateSecret]). */
  fun keepsState(type: String): Boolean = all.any { it.stateSecret == type }

  /** Whether an object of an integration renews the certificate of the Secret with [annotations] ([IntegrationModule.renews]). */
  fun renews(annotations: Set<String>): Boolean = all.any { it.renews in annotations }

  /** The short names of the kinds of every module ([IntegrationModule.words]). */
  val words: Map<String, String> by lazy { all.fold(emptyMap()) { words, module -> module.words + words } }

  /** Whether [kind] is one that a module lists and the API server does not serve. */
  fun unserved(kind: String): Boolean = all.any { kind in it.unserved }

  /** The module that says in a word what is wrong with the objects [kind] of [group]. */
  fun stating(group: String, kind: String): IntegrationModule<*>? = all.firstOrNull { it.stated == group to kind }

  /** The module that tells of the objects [kind] of [group]. */
  fun watching(group: String?, kind: String): IntegrationModule<*>? = all.firstOrNull { kind in it.watched[group].orEmpty() }

  fun of(kind: IntegrationKind): IntegrationModule<*>? = all.firstOrNull { kind in it.kinds }

  /** What manages [obj]: that of the first module, in the order of [all], that finds its marks on it. */
  suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? = all.firstNotNullOfOrNull { it.owner(obj, reads) }

  /** [owner] settled with what its module read, which [read] gives; not asked for an owner with no page to open. */
  suspend fun settled(owner: Owner, read: suspend (IntegrationKind) -> ModuleRead?): Owner? = of(owner.by)?.takeIf { it.settles && owner.target != null }.let { if (it == null) owner else settled(it, owner, read(it.kind)) }

  private fun <R> settled(module: IntegrationModule<R>, owner: Owner, read: ModuleRead?): Owner? = module.settled(owner, read?.of(module))

  /** The object at [key] as an owner. */
  fun ownerAt(key: ObjectKey): Owner? = all.firstNotNullOfOrNull { it.ownerAt(key) }

  /** The page of the object [of]: that of the first module, in the order of [all], that has one for it. */
  suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? =
    all.firstNotNullOfOrNull { it.page(of, kube, versionOf) } ?: page(of.group, of.kind, of.json(), Instant.now())

  /** The same from the object alone. */
  fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = all.firstNotNullOfOrNull { it.page(group, kind, obj, now) }

  /** What the page of [of] links to, of every module. */
  suspend fun links(of: PageObject, kube: KubeClient, versionOf: VersionOf): List<Pair<Txt, Ref>> = all.flatMap { it.links(of, kube, versionOf) }

  /** What the modules have about [of], a list each. */
  suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): List<EntryList> = all.mapNotNull { it.about(of, kube, versionOf) }

  /** What sends traffic to the Service [of], of every module. */
  suspend fun routes(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found = all.fold(NamedBy.Found()) { found, module -> found + module.routes(of, kube, versionOf) }

  /** What needs the Secret [of], of every module. */
  suspend fun needing(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found = all.fold(NamedBy.Found()) { found, module -> found + module.needing(of, kube, versionOf) }

  /** What changes the pods of the workload [of], of every module. */
  suspend fun guards(of: PageObject, kube: KubeClient, versionOf: VersionOf): List<WorkloadGuard> = all.mapNotNull { it.guard(of, kube, versionOf) }

  /** The rows of [guards] and of [hpa], the one of [autoscalers] that scales the workload: first what scales it, in a single row when one of [guards] made [hpa]. */
  fun guardRows(hpa: JsonObject?, guards: List<WorkloadGuard>, pods: List<KubePod>, autoscalers: List<JsonObject>): List<Entry> {
    val name = hpa?.text("metadata", "name")
    val (makers, others) = guards.partition { name != null && it.autoscaler == name }
    return listOfNotNull(hpa?.takeIf { makers.isEmpty() }?.let(Autoscalers::row)) + (makers + others).map { it.row(pods, autoscalers) }
  }

  /** What the marks of [obj], in [group], link it to, of every module; [read] gives what a module holds now. */
  fun marked(obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: (IntegrationKind) -> ModuleRead?): List<ModuleLink> = all.flatMap { marked(it, obj, group, on, read(it.kind)) }

  private fun <R> marked(module: IntegrationModule<R>, obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: ModuleRead?): List<ModuleLink> = module.marked(obj, group, on, read?.of(module))

  /** What is to make the object [name] of [namespace], a [kind] of no API group that the cluster lacks, of every module that is [on]; [read] gives what a module holds now. */
  fun makers(kind: String, namespace: String, name: String, on: (IntegrationKind) -> Boolean, read: (IntegrationKind) -> ModuleRead?): List<ModuleLink> =
    all.filter { on(it.kind) }.flatMap { makers(it, kind, namespace, name, read(it.kind)) }

  private fun <R> makers(module: IntegrationModule<R>, kind: String, namespace: String, name: String, read: ModuleRead?): List<ModuleLink> = module.makers(kind, namespace, name, read?.of(module))

  /** The backups that cover [of] at [now], the newest first, of every module that is [on]; [read] gives what a module holds now. */
  fun covers(of: Covered, now: Instant, on: (IntegrationKind) -> Boolean, read: (IntegrationKind) -> ModuleRead?): List<Cover> =
    all.filter { on(it.kind) }.flatMap { covers(it, of, now, read(it.kind)) }.sortedByDescending { it.at }

  private fun <R> covers(module: IntegrationModule<R>, of: Covered, now: Instant, read: ModuleRead?): List<Cover> = module.covers(of, read?.of(module), now)

  /** Whether the module of [kind] holds [target], once [read] brought back what it reads. */
  suspend fun holds(kind: IntegrationKind, target: NavKey, read: suspend (IntegrationKind) -> ModuleRead?): Boolean = of(kind)?.let { holds(it, target, read(it.kind)) } ?: true

  private fun <R> holds(module: IntegrationModule<R>, target: NavKey, read: ModuleRead?): Boolean = module.holds(target, read?.of(module))

  /** What a person can do to [obj]: the changes of the first module that has some for it. */
  fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = all.firstNotNullOfOrNull { it.actions(group, kind, obj, path).ifEmpty { null } }.orEmpty()

  /** Whether the page of a [kind] of [group] offers the delete every object has. */
  fun deletable(kind: String, group: String?): Boolean = all.all { it.deletable(kind, group) }

  /** [IntegrationModule.deletes] of the module that knows [kind] of [group]. */
  fun deletes(kind: String, group: String?): ModuleDelete? = all.firstNotNullOfOrNull { it.deletes(kind, group) }

  /** Whether a module tells of the objects of [kind] ([IntegrationModule.tells]). */
  fun tells(kind: ApiKind): Boolean = all.any { it.tells(kind) }

  /** [IntegrationModule.reachingOf] of the module that knows [kind] by what discovery says of it. */
  fun reachingOf(kind: ApiKind): Reaching? = all.firstNotNullOfOrNull { it.reachingOf(kind) }

  /** [IntegrationModule.deletes] of the module that knows [obj] by its shape. */
  fun deletes(obj: JsonObject): ModuleDelete? = all.firstNotNullOfOrNull { it.deletes(obj) }

  /** [IntegrationModule.deleted] of the module that knows [kind] of [group]. */
  suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? =
    all.firstOrNull { it.deletes(kind, group) != null }?.deleted(kube, kind, group, uid, path)

  /** [IntegrationModule.followed] of every module that has something to say of [of], together. */
  suspend fun followed(of: Ref, kube: KubeClient, versionOf: VersionOf): ModuleDelete? = all.mapNotNull { it.followed(of, kube, versionOf) }.reduceOrNull { said, more -> said + more }

  /** What the modules [told], each trouble once, in the order of [all]: not in that of their answers. */
  fun items(told: Map<IntegrationKind, List<AttentionItem>>): List<AttentionItem> {
    val items = all.flatMap { told[it.kind].orEmpty() }
    return items.filterNot { it is AttentionItem.OfModule && of(it.integration)?.toldBy(it, items) == true }
  }
}
