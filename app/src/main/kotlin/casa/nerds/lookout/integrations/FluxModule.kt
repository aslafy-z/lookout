package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Change
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The lists of Flux Now reads, as JSON: what it deploys, and by kind the [sources] it deploys from and what brings new [images] to Git. */
data class FluxLists(val kustomizations: List<JsonObject>, val releases: List<JsonObject>, val sources: List<Pair<String, List<JsonObject>>>, val images: List<Pair<String, List<JsonObject>>> = emptyList())

/** The Kustomizations, HelmReleases, sources and image objects whose reconciliation failed, or that have stayed suspended. */
object FluxModule : IntegrationModule<FluxLists> {
  private const val KUSTOMIZATION = "Kustomization"
  private const val RELEASE = "HelmRelease"

  /** The kinds of sources, with their plurals. */
  internal val SOURCES = mapOf(FluxSources.GIT to "gitrepositories", FluxSources.OCI to "ocirepositories", FluxSources.BUCKET to "buckets", FluxSources.HELM_REPOSITORY to "helmrepositories", FluxSources.HELM_CHART to "helmcharts")

  override val kind = IntegrationKind.FLUX

  /**
   * The sources keep the shape of their conditions from v1beta2 to v1. A HelmRelease has no history
   * at v2beta1: its page reads the last applied revision there. An ImagePolicy may name its image
   * as one text at v1beta2.
   */
  override val known =
    listOf(Known(FluxPages.KUSTOMIZE, KUSTOMIZATION, listOf("v1")), Known(FluxPages.HELM, RELEASE, listOf("v2", "v2beta2", "v2beta1"))) +
      Known.each(FluxPages.SOURCE, listOf("v1", "v1beta2"), *SOURCES.keys.toTypedArray()) +
      Known.each(FluxImages.GROUP, listOf("v1", "v1beta2"), *FluxImages.KINDS.keys.toTypedArray())

  override val searched =
    listOf(
      ResourceType("Kustomization", FluxPages.KUSTOMIZE, "v1", "kustomizations", namespaced = true),
      ResourceType("HelmRelease", FluxPages.HELM, "v2", "helmreleases", namespaced = true),
      ResourceType("GitRepository", FluxPages.SOURCE, "v1", "gitrepositories", namespaced = true),
      ResourceType("OCIRepository", FluxPages.SOURCE, "v1", "ocirepositories", namespaced = true),
      ResourceType("Bucket", FluxPages.SOURCE, "v1", "buckets", namespaced = true),
      ResourceType("HelmRepository", FluxPages.SOURCE, "v1", "helmrepositories", namespaced = true),
    ) + FluxImages.KINDS.map { (kind, plural) -> ResourceType(kind, FluxImages.GROUP, "v1", plural, namespaced = true) }

  override val lists = setOf(Listed(FluxPages.KUSTOMIZE, "kustomizations"), Listed(FluxPages.HELM, "helmreleases")) + SOURCES.values.map { Listed(FluxPages.SOURCE, it) } + FluxImages.KINDS.values.map { Listed(FluxImages.GROUP, it) }

  override val watched = mapOf(FluxPages.KUSTOMIZE to setOf(KUSTOMIZATION), FluxPages.HELM to setOf(RELEASE), FluxPages.SOURCE to SOURCES.keys, FluxImages.GROUP to FluxImages.KINDS.keys)

  /** A deployment is followed as it goes. */
  override val pace = ReadPace.PODS

  override fun named(kind: String): Txt = raw("Flux $kind")

  /**
   * Each kind is read on its own: a cluster may run Flux without its helm-controller, and a
   * kind gone since discovery (404) leaves the others.
   */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): FluxLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val kustomizations = async { kept(kinds, kube, versionOf, FluxPages.KUSTOMIZE, KUSTOMIZATION, "kustomizations") }
    val releases = async { kept(kinds, kube, versionOf, FluxPages.HELM, RELEASE, "helmreleases") }
    val sources = SOURCES.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, FluxPages.SOURCE, kind, plural) } }
    val images = FluxImages.KINDS.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, FluxImages.GROUP, kind, plural) } }
    FluxLists(kustomizations.await(), releases.await(), sources.awaitAll(), images.awaitAll()).also { kinds.check() }
  }

  override fun problems(read: FluxLists, now: Instant): List<AttentionItem.OfModule> = problems(read, now, emptyList())

  /**
   * Failing first; of the same severity the sources, as one that fails holds back all it feeds.
   * One item by cause: each says how many others it holds back ([byCause]).
   */
  override fun problems(read: FluxLists, now: Instant, before: List<AttentionItem.OfModule>): List<AttentionItem.OfModule> {
    val deployed = of(KUSTOMIZATION, read.kustomizations, now, before) + of(RELEASE, read.releases, now, before)
    val images = read.images.flatMap { (kind, items) -> of(kind, items, now, before) }
    return byCause(ofSources(read.sources, deployed, now, before) + deployed + images, read).sortedBy { it.severity }
  }

  /** What the Kustomizations applied lately. A release is told by Helm. */
  override fun changes(read: FluxLists, now: Instant): List<Change> =
    read.kustomizations.flatMap { obj ->
      val (namespace, name) = Attention.named(obj)
      FluxPages.changes(obj).filter { QuietNow.recent(it, now) }.map { Change(KUSTOMIZATION, FluxPages.KUSTOMIZE, namespace, name, txt(R.string.now_change_flux), it) }
    }

  private fun AttentionItem.OfModule.subject() = Subject(kind, namespace, name)

  /**
   * [items] without those that stopped at a source which is itself listed as failing, each of
   * the rest with the count of what waits for it: through `dependsOn`, and for a source what is
   * made from it, which gets no change. An image policy or automation stops at what it reads
   * whatever it says of it. What is suspended waits for nothing, and what has an item of its own
   * is not counted. The source stands for those left out.
   */
  private fun byCause(items: List<AttentionItem.OfModule>, read: FluxLists): List<AttentionItem.OfModule> {
    if (items.isEmpty()) return items
    fun byName(kind: String, objects: List<JsonObject>) = objects.associateBy { o -> Attention.named(o).let { (namespace, name) -> Subject(kind, namespace, name) } }
    val charts = byName(FluxSources.HELM_CHART, read.sources.filter { it.first == FluxSources.HELM_CHART }.flatMap { it.second })
    val deployed = byName(KUSTOMIZATION, read.kustomizations) + byName(RELEASE, read.releases)
    val images = read.images.map { (kind, objects) -> byName(kind, objects) }.fold(emptyMap<Subject, JsonObject>()) { all, some -> all + some }
    // The chart a release names, and the source of that chart.
    val sources =
      deployed.mapValues { (_, o) ->
        val from = FluxPages.fluxReads(o)?.let { Subject(it.kind, it.namespace.orEmpty(), it.name) } ?: return@mapValues emptyList<Subject>()
        listOf(from) + listOfNotNull(charts[from]?.let(FluxPages::chartSource)?.let { (kind, name) -> Subject(kind, from.namespace, name) })
      } + images.mapValues { (_, o) -> listOfNotNull(FluxImages.reads(o)?.let { Subject(it.kind, it.namespace.orEmpty(), it.name) }) }
    val failing = items.filter { it.failing && it.kind != KUSTOMIZATION && it.kind != RELEASE }.mapTo(HashSet()) { it.subject() }
    val stopped = items.map { it.subject() }.filterTo(HashSet()) { s -> (images[s]?.let(FluxPages::fluxSuspended) == false || deployed[s]?.let(FluxPages::fluxLacksSource) == true) && sources[s].orEmpty().any { it in failing } }
    val kept = items.filter { it.subject() !in stopped }
    val own = kept.mapTo(HashSet()) { it.subject() }
    val waiting = HashMap<Subject, MutableList<Subject>>()
    for ((s, o) in deployed + images) {
      if (s in own || FluxPages.fluxSuspended(o)) continue
      val on = if (FluxPages.fluxWaits(o)) FluxPages.fluxDependsOn(o).map { (namespace, name) -> Subject(s.kind, namespace, name) } else emptyList()
      (on + sources[s].orEmpty()).forEach { waiting.getOrPut(it) { mutableListOf() } += s }
    }
    return kept.map { item ->
      val held = LinkedHashSet<Subject>()
      val next = ArrayDeque(listOf(item.subject()))
      while (next.isNotEmpty()) waiting[next.removeFirst()].orEmpty().forEach { if (held.add(it)) next += it }
      item.copy(holds = held.size, standsFor = held.filter { it in stopped })
    }
  }

  internal fun item(kind: String, namespace: String, name: String, message: Txt, failing: Boolean, waiting: Boolean = false) =
    AttentionItem.OfModule(this.kind, kind, FluxPages.fluxGroup(kind), namespace, name, message, failing, if (failing) Reason.FAILING else if (waiting) Reason.PENDING else Reason.SUSPENDED)

  /**
   * The Flux objects of [kind] (Kustomization, HelmRelease, a source, an image kind) of a list
   * answer (its `items`) that need a person, failing first. One that [before], the last read,
   * listed as failing stays as it was while it tries again: it neither healed nor failed since.
   * One that waits for another that is listed, or that waits itself, is left out: that one says why.
   * Those that wait for each other in a loop have none that does, and are listed as they are.
   */
  internal fun of(kind: String, items: List<JsonObject>, now: Instant, before: List<AttentionItem.OfModule> = emptyList()): List<AttentionItem.OfModule> {
    val failed = before.filter { it.kind == kind && it.failing }.associateBy { it.namespace to it.name }
    val trying = if (failed.isEmpty()) emptyList() else items.filter(FluxPages::fluxReconciling).mapNotNull { failed[Attention.named(it)] }
    val held = trying.mapTo(HashSet()) { it.namespace to it.name }
    val waits = items.filter(FluxPages::fluxWaits).associate { Attention.named(it) to FluxPages.fluxDependsOn(it) }
    val troubles = items.filter { Attention.named(it) in waits || (Attention.named(it) !in held && FluxPages.fluxTrouble(it, now) != null) }.mapTo(HashSet(), Attention::named) + held
    fun waitsForTrouble(name: Pair<String, String>) = waits[name].orEmpty().any { it in troubles }
    val told =
      waits.keys.filterTo(HashSet()) { name ->
        // All it waits for, through others too.
        val chain = LinkedHashSet<Pair<String, String>>()
        val next = ArrayDeque(listOf(name))
        while (next.isNotEmpty()) waits[next.removeFirst()].orEmpty().forEach { if (chain.add(it)) next += it }
        waitsForTrouble(name) && (name !in chain || chain.any { it in held || (it in troubles && !waitsForTrouble(it)) })
      }
    val waiting = items.filter { FluxPages.fluxWaits(it) && !FluxPages.fluxSuspended(it) }.mapTo(HashSet(), Attention::named)
    val found = Attention.troubled(items.filter { Attention.named(it) !in held && Attention.named(it) !in told }) { FluxPages.fluxTrouble(it, now) }.map { (namespace, name, t) -> item(kind, namespace, name, t.message, t.failing, waiting = namespace to name in waiting) }
    return (trying + found).sortedWith(compareBy({ !it.failing }, { it.namespace }, { it.name }))
  }

  /**
   * The Flux [sources], by kind, that need a person: what they feed stays Ready at the revision
   * it has, so nothing else tells that no change is deployed any more. A HelmRepository of type
   * `oci` has no state of its own, and a HelmChart is left out when its HelmRelease, in
   * [deployed], or the source it is read from says why already.
   */
  internal fun ofSources(sources: List<Pair<String, List<JsonObject>>>, deployed: List<AttentionItem.OfModule>, now: Instant, before: List<AttentionItem.OfModule> = emptyList()): List<AttentionItem.OfModule> {
    val (charts, others) = sources.partition { it.first == FluxSources.HELM_CHART }
    val listed = others.flatMap { (kind, items) -> of(kind, items.filter { ((it["spec"] as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull != "oci" }, now, before) }
    val told = listed.filter { it.failing }.mapTo(HashSet()) { Triple(it.kind, it.namespace, it.name) }
    // The helm-controller names the chart it makes after the namespace and the name of its release.
    val releases = deployed.filter { it.kind == RELEASE }.mapTo(HashSet()) { "${it.namespace}-${it.name}" }
    val own =
      charts.flatMap { it.second }.filter { chart ->
        val (namespace, name) = Attention.named(chart)
        name !in releases && FluxPages.chartSource(chart)?.let { (kind, source) -> Triple(kind, namespace, source) in told } != true
      }
    return listed + of(FluxSources.HELM_CHART, own, now, before)
  }

  /** Whether [item] is a HelmRelease of Flux: a failed upgrade of it fails its release of Helm too. */
  fun release(item: AttentionItem): Boolean = item is AttentionItem.OfModule && item.integration == kind && item.kind == RELEASE

  override suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? = FluxOwners.of(obj, reads)

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> =
    when (group to kind) {
      FluxPages.KUSTOMIZE to "Kustomization" -> FluxWrites.actions(obj, path, FluxWrites.Of.KUSTOMIZATION)
      FluxPages.HELM to "HelmRelease" -> FluxWrites.actions(obj, path, FluxWrites.Of.RELEASE)
      // A policy picks again at each scan of its repository, and cannot be suspended at v1beta2.
      FluxImages.GROUP to FluxImages.REPOSITORY -> FluxWrites.actions(obj, path, FluxWrites.Of.IMAGE_REPOSITORY)
      FluxImages.GROUP to FluxImages.AUTOMATION -> FluxWrites.actions(obj, path, FluxWrites.Of.IMAGE_AUTOMATION)
      else -> if (group == FluxPages.SOURCE && kind in SOURCES) FluxWrites.actions(obj, path, FluxWrites.Of.SOURCE) else emptyList()
    }

  override fun deletes(kind: String, group: String?): ModuleDelete? = FluxDeletes.unread(kind, group)

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? = FluxDeletes.read(kube, kind, path)

  override val reaching: List<Reaching> =
    listOf(Reaching.each(FluxPages.KUSTOMIZE, KUSTOMIZATION, "kustomizations", takes = FluxDeletes::reaches), Reaching.each(FluxPages.HELM, "HelmRelease", "helmreleases", takes = FluxDeletes::reaches))

  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? =
    when {
      of.group == FluxPages.KUSTOMIZE && of.kind == KUSTOMIZATION -> kustomization(of.json(), kube, versionOf)
      of.group == FluxPages.SOURCE && of.kind in SOURCES -> source(of, kube, versionOf)
      else -> null
    }

  /** A Kustomization is read with its Git repository, which says where its commits are; without it, they are text. */
  private suspend fun kustomization(obj: JsonObject, kube: KubeClient, versionOf: VersionOf): KindPage {
    val source = FluxPages.fluxReads(obj)?.takeIf { it.kind == FluxSources.GIT }
    val version = source?.let { versionOf(FluxPages.SOURCE, FluxSources.GIT) }
    val repository =
      if (source == null || version == null) null
      else orNone { kube.raw(KubeClient.collection("/apis/${FluxPages.SOURCE}/$version", SOURCES.getValue(FluxSources.GIT), source.namespace) + "/${ApiPath.segment(source.name)}") }
    return FluxPages.kustomization(obj, repository)
  }

  /** A source is read with what Flux may make from it, in any namespace. A Kustomization is made from no chart. */
  private suspend fun source(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage = coroutineScope {
    val charts = of.kind == FluxSources.HELM_CHART || of.kind == FluxSources.HELM_REPOSITORY
    val releases = async { orNone { IntegrationReads.listed(kube, versionOf, FluxPages.HELM, RELEASE, "helmreleases") } }
    val kustomizations = async { if (charts) emptyList() else orNone { IntegrationReads.listed(kube, versionOf, FluxPages.KUSTOMIZE, KUSTOMIZATION, "kustomizations") } }
    val obj = of.json()
    val deployed = listOf(KUSTOMIZATION to kustomizations.await(), RELEASE to releases.await())
    FluxSources.page(of.kind, obj, deployed.flatMap { (kind, items) -> items.orEmpty().map { FluxSources.User(kind, it) } }, complete = deployed.none { it.second == null }, Instant.now())
  }

  /** What [read] gives, null when it failed: a page goes without it. */
  private suspend fun <T> orNone(read: suspend () -> T): T? =
    try {
      read()
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when (group to kind) {
      FluxPages.KUSTOMIZE to KUSTOMIZATION -> FluxPages.kustomization(obj)
      FluxPages.HELM to "HelmRelease" -> FluxPages.helmRelease(obj)
      else ->
        when {
          group == FluxPages.SOURCE && kind in SOURCES -> FluxSources.page(kind, obj, emptyList(), complete = false, now)
          group == FluxImages.GROUP -> FluxImages.page(kind, obj, now)
          else -> null
        }
    }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.FAILING -> R.string.now_group_flux_failing
      Reason.PENDING -> R.string.now_group_flux_waiting
      else -> R.string.now_group_flux_suspended
    }
}
