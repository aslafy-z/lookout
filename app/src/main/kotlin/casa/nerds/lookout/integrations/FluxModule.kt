package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The lists of Flux Now reads, as JSON: what it deploys, and by kind the [sources] it deploys from. */
data class FluxLists(val kustomizations: List<JsonObject>, val releases: List<JsonObject>, val sources: List<Pair<String, List<JsonObject>>>)

/** The Kustomizations, HelmReleases and sources whose reconciliation failed, or that have stayed suspended. */
object FluxModule : IntegrationModule<FluxLists> {
  private const val KUSTOMIZATION = "Kustomization"
  private const val RELEASE = "HelmRelease"
  private const val HELM_CHART = "HelmChart"

  /** The kinds of sources, with their plurals. */
  private val SOURCES = listOf("GitRepository" to "gitrepositories", "OCIRepository" to "ocirepositories", "Bucket" to "buckets", "HelmRepository" to "helmrepositories", HELM_CHART to "helmcharts")

  override val kind = IntegrationKind.FLUX

  /**
   * The sources keep the shape of their conditions from v1beta2 to v1. A HelmRelease has no history
   * at v2beta1: its page reads the last applied revision there.
   */
  override val known =
    listOf(Known(IntegrationPages.FLUX_KUSTOMIZE, KUSTOMIZATION, listOf("v1")), Known(IntegrationPages.FLUX_HELM, RELEASE, listOf("v2", "v2beta2", "v2beta1"))) +
      Known.each(IntegrationPages.FLUX_SOURCE, listOf("v1", "v1beta2"), "GitRepository", "OCIRepository", "Bucket", "HelmRepository", HELM_CHART)

  override val searched =
    listOf(
      ResourceType("Kustomization", IntegrationPages.FLUX_KUSTOMIZE, "v1", "kustomizations", namespaced = true),
      ResourceType("HelmRelease", IntegrationPages.FLUX_HELM, "v2", "helmreleases", namespaced = true),
      ResourceType("GitRepository", IntegrationPages.FLUX_SOURCE, "v1", "gitrepositories", namespaced = true),
      ResourceType("OCIRepository", IntegrationPages.FLUX_SOURCE, "v1", "ocirepositories", namespaced = true),
      ResourceType("Bucket", IntegrationPages.FLUX_SOURCE, "v1", "buckets", namespaced = true),
      ResourceType("HelmRepository", IntegrationPages.FLUX_SOURCE, "v1", "helmrepositories", namespaced = true),
    )

  override val lists = setOf(Listed(IntegrationPages.FLUX_KUSTOMIZE, "kustomizations"), Listed(IntegrationPages.FLUX_HELM, "helmreleases")) + SOURCES.map { Listed(IntegrationPages.FLUX_SOURCE, it.second) }

  override val watched = mapOf(IntegrationPages.FLUX_KUSTOMIZE to setOf(KUSTOMIZATION), IntegrationPages.FLUX_HELM to setOf(RELEASE), IntegrationPages.FLUX_SOURCE to SOURCES.map { it.first }.toSet())

  /** A deployment is followed as it goes. */
  override val pace = ReadPace.PODS

  override fun named(kind: String): Txt = raw("Flux $kind")

  /**
   * Each kind is read on its own: a cluster may run Flux without its helm-controller, and a
   * kind gone since discovery (404) leaves the others.
   */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): FluxLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val kustomizations = async { kept(kinds, kube, versionOf, IntegrationPages.FLUX_KUSTOMIZE, KUSTOMIZATION, "kustomizations") }
    val releases = async { kept(kinds, kube, versionOf, IntegrationPages.FLUX_HELM, RELEASE, "helmreleases") }
    val sources = SOURCES.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, IntegrationPages.FLUX_SOURCE, kind, plural) } }
    FluxLists(kustomizations.await(), releases.await(), sources.awaitAll()).also { kinds.check() }
  }

  override fun problems(read: FluxLists, now: Instant): List<AttentionItem.OfModule> = problems(read, now, emptyList())

  /**
   * Failing first; of the same severity the sources, as one that fails holds back all it feeds.
   * One item by cause: each says how many others it holds back ([byCause]).
   */
  override fun problems(read: FluxLists, now: Instant, before: List<AttentionItem.OfModule>): List<AttentionItem.OfModule> {
    val deployed = of(KUSTOMIZATION, read.kustomizations, now, before) + of(RELEASE, read.releases, now, before)
    return byCause(ofSources(read.sources, deployed, now, before) + deployed, read).sortedBy { it.severity }
  }

  private fun AttentionItem.OfModule.subject() = Subject(kind, namespace, name)

  /**
   * [items] without those that stopped at a source which is itself listed as failing, each of
   * the rest with the count of what waits for it: through `dependsOn`, and for a source what is
   * made from it, which gets no change. What is suspended waits for nothing, and what has an
   * item of its own is not counted. The source stands for those left out.
   */
  private fun byCause(items: List<AttentionItem.OfModule>, read: FluxLists): List<AttentionItem.OfModule> {
    if (items.isEmpty()) return items
    fun byName(kind: String, objects: List<JsonObject>) = objects.associateBy { o -> Attention.named(o).let { (namespace, name) -> Subject(kind, namespace, name) } }
    val charts = byName(HELM_CHART, read.sources.filter { it.first == HELM_CHART }.flatMap { it.second })
    val deployed = byName(KUSTOMIZATION, read.kustomizations) + byName(RELEASE, read.releases)
    // The chart a release names, and the source of that chart.
    val sources =
      deployed.mapValues { (_, o) ->
        val from = IntegrationPages.fluxReads(o)?.let { Subject(it.kind, it.namespace.orEmpty(), it.name) } ?: return@mapValues emptyList<Subject>()
        listOf(from) + listOfNotNull(charts[from]?.let(IntegrationPages::chartSource)?.let { (kind, name) -> Subject(kind, from.namespace, name) })
      }
    val failing = items.filter { it.failing && it.kind != KUSTOMIZATION && it.kind != RELEASE }.mapTo(HashSet()) { it.subject() }
    val stopped = items.map { it.subject() }.filterTo(HashSet()) { s -> deployed[s]?.let(IntegrationPages::fluxLacksSource) == true && sources[s].orEmpty().any { it in failing } }
    val kept = items.filter { it.subject() !in stopped }
    val own = kept.mapTo(HashSet()) { it.subject() }
    val waiting = HashMap<Subject, MutableList<Subject>>()
    for ((s, o) in deployed) {
      if (s in own || IntegrationPages.fluxSuspended(o)) continue
      val on = if (IntegrationPages.fluxWaits(o)) IntegrationPages.fluxDependsOn(o).map { (namespace, name) -> Subject(s.kind, namespace, name) } else emptyList()
      (on + sources[s].orEmpty()).forEach { waiting.getOrPut(it) { mutableListOf() } += s }
    }
    return kept.map { item ->
      val held = LinkedHashSet<Subject>()
      val next = ArrayDeque(listOf(item.subject()))
      while (next.isNotEmpty()) waiting[next.removeFirst()].orEmpty().forEach { if (held.add(it)) next += it }
      item.copy(holds = held.size, standsFor = held.filter { it in stopped })
    }
  }

  internal fun item(kind: String, namespace: String, name: String, message: Txt, failing: Boolean) =
    AttentionItem.OfModule(this.kind, kind, IntegrationPages.fluxGroup(kind), namespace, name, message, failing, if (failing) Reason.FAILING else Reason.SUSPENDED)

  /**
   * The Flux objects of [kind] (Kustomization, HelmRelease, a source) of a list answer (its
   * `items`) that need a person, failing first. One that [before], the last read, listed as
   * failing stays as it was while it tries again: it neither healed nor failed since. One that
   * waits for another that is listed, or that waits itself, is left out: that one says why.
   */
  internal fun of(kind: String, items: List<JsonObject>, now: Instant, before: List<AttentionItem.OfModule> = emptyList()): List<AttentionItem.OfModule> {
    val failed = before.filter { it.kind == kind && it.failing }.associateBy { it.namespace to it.name }
    val trying = if (failed.isEmpty()) emptyList() else items.filter(IntegrationPages::fluxReconciling).mapNotNull { failed[Attention.named(it)] }
    val held = trying.mapTo(HashSet()) { it.namespace to it.name }
    val troubles = items.filter { IntegrationPages.fluxWaits(it) || (Attention.named(it) !in held && IntegrationPages.fluxTrouble(it, now) != null) }.mapTo(HashSet(), Attention::named) + held
    val told = items.filter { IntegrationPages.fluxWaits(it) && IntegrationPages.fluxDependsOn(it).any { on -> on in troubles } }.mapTo(HashSet(), Attention::named)
    val found = Attention.troubled(items.filter { Attention.named(it) !in held && Attention.named(it) !in told }) { IntegrationPages.fluxTrouble(it, now) }.map { (namespace, name, t) -> item(kind, namespace, name, t.message, t.failing) }
    return (trying + found).sortedWith(compareBy({ !it.failing }, { it.namespace }, { it.name }))
  }

  /**
   * The Flux [sources], by kind, that need a person: what they feed stays Ready at the revision
   * it has, so nothing else tells that no change is deployed any more. A HelmRepository of type
   * `oci` has no state of its own, and a HelmChart is left out when its HelmRelease, in
   * [deployed], or the source it is read from says why already.
   */
  internal fun ofSources(sources: List<Pair<String, List<JsonObject>>>, deployed: List<AttentionItem.OfModule>, now: Instant, before: List<AttentionItem.OfModule> = emptyList()): List<AttentionItem.OfModule> {
    val (charts, others) = sources.partition { it.first == HELM_CHART }
    val listed = others.flatMap { (kind, items) -> of(kind, items.filter { ((it["spec"] as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull != "oci" }, now, before) }
    val told = listed.filter { it.failing }.mapTo(HashSet()) { Triple(it.kind, it.namespace, it.name) }
    // The helm-controller names the chart it makes after the namespace and the name of its release.
    val releases = deployed.filter { it.kind == RELEASE }.mapTo(HashSet()) { "${it.namespace}-${it.name}" }
    val own =
      charts.flatMap { it.second }.filter { chart ->
        val (namespace, name) = Attention.named(chart)
        name !in releases && IntegrationPages.chartSource(chart)?.let { (kind, source) -> Triple(kind, namespace, source) in told } != true
      }
    return listed + of(HELM_CHART, own, now, before)
  }

  /** Whether [item] is a HelmRelease of Flux: a failed upgrade of it fails its release of Helm too. */
  fun release(item: AttentionItem): Boolean = item is AttentionItem.OfModule && item.integration == kind && item.kind == RELEASE

  override suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? = FluxOwners.of(obj, reads)

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> =
    when (group to kind) {
      IntegrationPages.FLUX_KUSTOMIZE to "Kustomization" -> FluxWrites.actions(obj, path, helm = false)
      IntegrationPages.FLUX_HELM to "HelmRelease" -> FluxWrites.actions(obj, path, helm = true)
      else -> emptyList()
    }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when (group to kind) {
      IntegrationPages.FLUX_KUSTOMIZE to "Kustomization" -> IntegrationPages.kustomization(obj)
      IntegrationPages.FLUX_HELM to "HelmRelease" -> IntegrationPages.helmRelease(obj)
      else -> null
    }

  override fun groupTitle(trouble: String): Int = if (trouble == Reason.FAILING) R.string.now_group_flux_failing else R.string.now_group_flux_suspended
}
