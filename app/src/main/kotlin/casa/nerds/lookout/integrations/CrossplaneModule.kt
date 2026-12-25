package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.gone404
import casa.nerds.lookout.integrations.IntegrationReads.items
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.navigation.Owner
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * What Now reads of Crossplane, as JSON: its packages by kind, the composites of each kind the
 * cluster defines, and the managed resources of a few kinds no composite made
 * ([alone]), each with its state alone.
 */
class CrossplaneLists(
  val packages: List<Pair<String, List<JsonObject>>>,
  val composites: List<Pair<ResourceType, List<JsonObject>>>,
  val alone: List<Pair<ResourceType, List<JsonObject>>> = emptyList(),
)

/** The packages of Crossplane that are not healthy, and its composites of any kind and managed resources of a few that are not synced, not ready or paused for long. */
object CrossplaneModule : IntegrationModule<CrossplaneLists> {
  private const val DEFINITIONS = "compositeresourcedefinitions"

  /** The packages read, with their plurals. */
  private val PACKAGES = listOf("Provider" to "providers", "Function" to "functions", "Configuration" to "configurations")

  /**
   * The managed resources listed: those of the two providers that act on a cluster, a kind each.
   * The providers of clouds bring hundreds of kinds, too many to list at each read. One a
   * composite made is told by its composite.
   */
  private val PROVIDED =
    listOf(
      Known(Crossplane.OBJECTS, Crossplane.OBJECT, listOf("v1alpha1")),
      Known(Crossplane.CLUSTER_OBJECTS, Crossplane.OBJECT, listOf("v1alpha2", "v1alpha1")),
      Known(Crossplane.RELEASES, "Release", listOf("v1beta1")),
      Known(Crossplane.CLUSTER_RELEASES, "Release", listOf("v1beta1", "v1alpha1")),
    )

  /** The type of a kind of [PROVIDED] at [version]. */
  private fun provided(known: Known, version: String) =
    ResourceType(known.kind, known.group, version, known.kind.lowercase() + "s", namespaced = known.group == Crossplane.OBJECTS || known.group == Crossplane.RELEASES)

  override val kind = IntegrationKind.CROSSPLANE

  /** The v2 of a definition only adds the scope of its composites. */
  override val known =
    Known.each(CrossplanePages.API, listOf("v1"), "Composition", "CompositionRevision") +
      Known(CrossplanePages.API, "CompositeResourceDefinition", listOf("v2", "v1")) +
      CrossplanePages.PACKAGE_KINDS.map { Known(CrossplanePages.PACKAGES, it, listOf("v1")) } +
      PROVIDED

  /** The composites are of the cluster's own kinds: the definitions stand for them. */
  override val lists =
    (listOf(CrossplanePages.API to DEFINITIONS) + PACKAGES.map { CrossplanePages.PACKAGES to it.second }).map { (group, plural) -> Listed(group, plural, namespaced = false) }.toSet() +
      PROVIDED.map { Listed(provided(it, it.versions.first())) }

  override val watched = mapOf(CrossplanePages.PACKAGES to CrossplanePages.PACKAGE_KINDS.toSet())

  /**
   * The packages, and the composites of every kind a definition makes: the definitions say which
   * kinds those are, so only they are listed, not the hundreds a provider brings. The API server
   * leaves out the managed resources a composite made.
   */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): CrossplaneLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val packages = PACKAGES.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, CrossplanePages.PACKAGES, kind, plural, namespaced = false) } }
    val types = kept(kinds, kube, versionOf, CrossplanePages.API, "CompositeResourceDefinition", DEFINITIONS, namespaced = false).mapNotNull(Crossplane::type)
    val composites = types.map { type -> async { type to every(kinds, kube, type) } }
    val alone =
      PROVIDED.mapNotNull { known -> versionOf(known.group, known.kind)?.let { provided(known, it) } }
        .map { type -> async { type to every(kinds, kube, type, "!" + Crossplane.COMPOSITE).map(Crossplane::stateOf) } }
    CrossplaneLists(packages.awaitAll(), composites.awaitAll(), alone.awaitAll()).also { kinds.check() }
  }

  /** The objects of [type] the credentials may list, those the label [selector] picks when there is one; [kinds] keeps what happened. */
  private suspend fun every(kinds: IntegrationReads.Kinds, kube: KubeClient, type: ResourceType, selector: String? = null): List<JsonObject> {
    val query = selector?.let { "?labelSelector=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
    return try {
      gone404 { kube.access.list(Listed(type)) { namespace -> items(kube.raw(KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, namespace) + query)) }.also { kinds.answered = true } }
    } catch (e: ListRefusedException) {
      kinds.refusals += e
      emptyList()
    }
  }

  /** Failing first; of the same severity the packages, which every composite needs, then the composites and what none of them made. */
  override fun problems(read: CrossplaneLists, now: Instant): List<AttentionItem.OfModule> =
    (read.packages.flatMap { (kind, items) -> Attention.troubled(items) { CrossplanePages.packageTrouble(it, now) }.map { (_, name, t) -> AttentionItem.OfModule(this.kind, kind, CrossplanePages.PACKAGES, "", name, t.message, t.failing, Reason.PACKAGE) } } +
        (read.composites + read.alone).flatMap { (type, items) ->
          Attention.troubled(items) { CrossplanePages.trouble(it, now) }.map { (namespace, name, t) -> AttentionItem.OfModule(kind, type.kind, type.group, namespace, name, t.message, t.failing, if (t.failing) Reason.FAILING else Reason.DEGRADED) }
        })
      .sortedBy { it.severity }

  override suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? = runCatching { CrossplaneOwners.of(obj, reads) }.getOrNull()

  override fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> =
    if (group == Crossplane.OBJECTS || group == Crossplane.CLUSTER_OBJECTS) Crossplane.secretFields(obj) else emptyList()

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = CrossplaneWrites.actions(obj, path)

  override fun deletes(obj: JsonObject): ModuleDelete? = CrossplaneDeletes.of(obj)

  /** The claims, few and each made of much, then what the providers manage. A composite in a namespace is made of objects of that namespace only: they are counted themselves. */
  override fun reachingOf(kind: ApiKind): Reaching? =
    if (kind.categories.none { it in REACHING }) null else Reaching.each(kind.type.group, kind.kind, kind.type.plural, first = CLAIM in kind.categories) { obj, _ -> CrossplaneDeletes.of(obj)?.warning != null }

  /** The composites are read by their definitions, a claim is told by its composite, and the kinds of a provider are too many to read. */
  override fun tells(kind: ApiKind): Boolean = kind.categories.any { it in BROUGHT } || super.tells(kind)

  /** The categories of the kinds a definition or a provider brings. */
  private val BROUGHT = setOf("composite", "claim", "managed", "provider")

  /** The category Crossplane gives the claims it defines. */
  private const val CLAIM = "claim"

  /** With the one each provider gives what it manages. */
  private val REACHING = setOf(CLAIM, "managed")

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = CrossplanePages.of(group, kind, obj, now)

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.PACKAGE -> R.string.now_group_crossplane_packages
      Reason.FAILING -> R.string.now_group_crossplane_failing
      else -> R.string.now_group_crossplane_look
    }
}
