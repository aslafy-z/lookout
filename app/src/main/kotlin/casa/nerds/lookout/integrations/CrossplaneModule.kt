package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.gone404
import casa.nerds.lookout.integrations.IntegrationReads.items
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.CrossplanePages
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.navigation.Owner
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** What Now reads of Crossplane, as JSON: its packages by kind, and the composites of each kind the cluster defines. */
class CrossplaneLists(val packages: List<Pair<String, List<JsonObject>>>, val composites: List<Pair<ResourceType, List<JsonObject>>>)

/** The packages of Crossplane that are not healthy, and its composites of any kind that are not synced, not ready or paused for long. */
object CrossplaneModule : IntegrationModule<CrossplaneLists> {
  private const val DEFINITIONS = "compositeresourcedefinitions"

  /** The packages read, with their plurals. */
  private val PACKAGES = listOf("Provider" to "providers", "Function" to "functions", "Configuration" to "configurations")

  override val kind = IntegrationKind.CROSSPLANE

  /** The v2 of a definition only adds the scope of its composites. */
  override val known =
    Known.each(CrossplanePages.API, listOf("v1"), "Composition", "CompositionRevision") +
      Known(CrossplanePages.API, "CompositeResourceDefinition", listOf("v2", "v1")) +
      CrossplanePages.PACKAGE_KINDS.map { Known(CrossplanePages.PACKAGES, it, listOf("v1")) }

  /** The composites are of the cluster's own kinds: the definitions stand for them. */
  override val lists = (listOf(CrossplanePages.API to DEFINITIONS) + PACKAGES.map { CrossplanePages.PACKAGES to it.second }).map { (group, plural) -> Listed(group, plural, namespaced = false) }.toSet()

  override val watched = mapOf(CrossplanePages.PACKAGES to CrossplanePages.PACKAGE_KINDS.toSet())

  /**
   * The packages, and the composites of every kind a definition makes: the definitions say which
   * kinds those are, so only they are listed, not the hundreds a provider brings.
   */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): CrossplaneLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val packages = PACKAGES.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, CrossplanePages.PACKAGES, kind, plural, namespaced = false) } }
    val types = kept(kinds, kube, versionOf, CrossplanePages.API, "CompositeResourceDefinition", DEFINITIONS, namespaced = false).mapNotNull(Crossplane::type)
    val composites =
      types.map { type ->
        async {
          val items =
            try {
              gone404 { kube.access.list(Listed(type)) { namespace -> items(kube.raw(KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, namespace))) }.also { kinds.answered = true } }
            } catch (e: ListRefusedException) {
              kinds.refusals += e
              emptyList()
            }
          type to items
        }
      }
    CrossplaneLists(packages.awaitAll(), composites.awaitAll()).also { kinds.check() }
  }

  /** Failing first; of the same severity the packages, which every composite needs, then the composites. */
  override fun problems(read: CrossplaneLists, now: Instant): List<AttentionItem.OfModule> =
    (read.packages.flatMap { (kind, items) -> Attention.troubled(items) { CrossplanePages.packageTrouble(it, now) }.map { (_, name, t) -> AttentionItem.OfModule(this.kind, kind, CrossplanePages.PACKAGES, "", name, t.message, t.failing, Reason.PACKAGE) } } +
        read.composites.flatMap { (type, items) ->
          Attention.troubled(items) { CrossplanePages.compositeTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.OfModule(kind, type.kind, type.group, namespace, name, t.message, t.failing, if (t.failing) Reason.FAILING else Reason.DEGRADED) }
        })
      .sortedBy { it.severity }

  override suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? = runCatching { CrossplaneOwners.of(obj, reads) }.getOrNull()

  override fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> =
    if (group == Crossplane.OBJECTS || group == Crossplane.CLUSTER_OBJECTS) Crossplane.secretFields(obj) else emptyList()

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = CrossplaneWrites.actions(obj, path)

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = CrossplanePages.of(group, kind, obj, now)

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.PACKAGE -> R.string.now_group_crossplane_packages
      Reason.FAILING -> R.string.now_group_crossplane_failing
      else -> R.string.now_group_crossplane_look
    }
}
