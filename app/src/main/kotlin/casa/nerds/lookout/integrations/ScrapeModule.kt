package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Conditions
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The scrape objects of one [kind] of [group]. */
data class ScrapeObjects(val group: String, val kind: String, val items: List<JsonObject>)

/**
 * The scrape objects, the [targets] of the scrapers, and the namespace and labels of what a selector may pick, by kind; a kind not read is absent.
 * [refused] are the rules and the alert routes an operator refused, the others are not kept.
 */
data class ScrapeLists(
  val objects: List<ScrapeObjects>,
  val targets: ScrapeReport,
  val candidates: Map<String, List<Pair<String?, Map<String, String>>>>,
  val refused: List<ScrapeObjects> = emptyList(),
)

/**
 * The ServiceMonitors, PodMonitors, Probes, ScrapeConfigs and VM scrapes with targets down, from
 * the targets of every Prometheus, Prometheus agent and vmagent of the operators, those whose
 * selector picks nothing, and with the rules and the alert routes those an operator refused
 * ([MonitoringRefusals]). One read covers both operators, whichever is found.
 */
object ScrapeModule : IntegrationModule<ScrapeLists> {
  override val kind = IntegrationKind.PROMETHEUS_OPERATOR

  override val kinds = setOf(IntegrationKind.PROMETHEUS_OPERATOR, IntegrationKind.VM_OPERATOR)

  /** As the Prometheus operator v0.95 and the VictoriaMetrics operator v0.75 serve them, checked on kind. */
  override val known =
    Known.each(Monitoring.PROMETHEUS, listOf("v1"), "PrometheusRule", "ServiceMonitor", "PodMonitor", "Probe", "Prometheus", "Alertmanager", "ThanosRuler") +
      Known.each(Monitoring.PROMETHEUS, listOf("v1alpha1"), "ScrapeConfig", "PrometheusAgent", "AlertmanagerConfig") +
      Known.each(
        Monitoring.VM, listOf("v1beta1"), "VMSingle", "VMCluster", "VMAgent", "VMAlert", "VMRule", "VMServiceScrape", "VMPodScrape", "VMNodeScrape", "VMProbe",
        "VMScrapeConfig", "VMAlertmanager", "VMAlertmanagerConfig", "VMAuth", "VMUser",
      )

  /** The servers of the VictoriaMetrics operator that take a license key inline. */
  private val LICENSED = setOf("VMSingle", "VMCluster", "VMAgent", "VMAlert", "VMAlertmanager", "VMAuth")

  private const val USER = "VMUser"

  override val sensitive = LICENSED + USER

  /** The password and the bearer token of a VMUser, and the license key of a server. */
  override fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> =
    when {
      group != Monitoring.VM -> emptyList()
      kind == USER -> listOf(listOf("spec", "password"), listOf("spec", "bearerToken"))
      kind in LICENSED -> listOf(listOf("spec", "license", "key"))
      else -> emptyList()
    }

  /** The scrapes, their scrapers and the Services they pick, the rules and the alert routes. */
  override val lists =
    ((Monitoring.SCRAPE_KINDS.entries + MonitoringRefusals.KINDS.entries).flatMap { (group, kinds) -> kinds.map { group to it } } + listOf(Monitoring.PROMETHEUS to "Prometheus", Monitoring.PROMETHEUS to "PrometheusAgent", Monitoring.VM to "VMAgent"))
      .mapNotNull { (group, kind) -> MonitoringReads.PLURALS[kind]?.let { Listed(group, it) } }
      .toSet() + Listed.SERVICES

  override val watched = Monitoring.SCRAPE_KINDS.mapValues { (group, kinds) -> (kinds + MonitoringRefusals.KINDS[group].orEmpty()).toSet() }

  override val reasonClass = "scrape"

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): ScrapeLists = read(kube, versionOf, SharedLists.None)

  /** Services are read for the selectors; Pods and Nodes are the [shared] ones. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf, shared: SharedLists): ScrapeLists = coroutineScope {
    val objects =
      // A kind refused across the cluster reads as none here; the access keeps the refusal, and Now counts these scrapes as read in part.
      Monitoring.SCRAPE_KINDS.flatMap { (group, kinds) -> kinds.map { k -> async { ScrapeObjects(group, k, runCatching { MonitoringReads.list(kube, versionOf, group, k) }.getOrDefault(emptyList())) } } }.awaitAll()
    val now = Instant.now()
    val refused =
      MonitoringRefusals.KINDS.flatMap { (group, kinds) ->
        kinds.map { k -> async { ScrapeObjects(group, k, runCatching { MonitoringReads.list(kube, versionOf, group, k) }.getOrDefault(emptyList()).filter { MonitoringRefusals.of(it, now) != null }) } }
      }.awaitAll()
    if (objects.all { it.items.isEmpty() }) return@coroutineScope ScrapeLists(emptyList(), ScrapeReport(emptyList(), emptyList()), emptyMap(), refused)
    val report = async { MonitoringReads.report(kube, MonitoringReads.scrapers(kube, versionOf, shared.found())) }
    val candidates = mutableMapOf<String, List<Pair<String?, Map<String, String>>>>()
    if (objects.any { Monitoring.selects(it.kind) == "Service" && it.items.isNotEmpty() })
      runCatching { kube.access.list(Listed.SERVICES) { kube.listMetadata(ResourceTypes.forKind("Service")!!, it) } }.getOrNull()?.let { s -> candidates["Service"] = s.map { it.namespace to it.labels } }
    shared.pods?.let { p -> candidates["Pod"] = p.map { it.namespace to it.meta.labels } }
    shared.nodes?.let { n -> candidates["Node"] = n.map { null to it.metadata.labels } }
    ScrapeLists(objects, report.await(), candidates, refused)
  }

  /** A VM scrape the VictoriaMetrics operator converted from a Prometheus operator object of the same name is told on that object's item. */
  override fun problems(read: ScrapeLists, now: Instant): List<AttentionItem.OfModule> {
    val items =
      read.objects.flatMap { (group, kind, objects) ->
        objects.mapNotNull { o ->
          val (namespace, name) = Attention.named(o)
          refusal(group, kind, o, now)?.let { return@mapNotNull it }
          val picked = Monitoring.selects(kind)?.let { read.candidates[it] }?.let { MonitoringPages.pickedCount(o, kind, it) }
          val targets = Monitoring.targetsOf(read.targets, group, kind, namespace, name)
          MonitoringPages.scrapeTrouble(o, group, kind, picked, targets, now)?.let { item(group, kind, namespace, name, it, empty = targets.none { t -> t.down }) }
        }
      } + read.refused.flatMap { (group, kind, objects) -> objects.mapNotNull { refusal(group, kind, it, now) } }
    val prometheus = items.filter { it.group == Monitoring.PROMETHEUS }.map { Triple(it.kind, it.namespace, it.name) }.toSet()
    return items
      .filterNot { it.group == Monitoring.VM && MonitoringPages.CONVERTED[it.kind]?.let { k -> Triple(k, it.namespace, it.name) in prometheus } == true }
      .sortedWith(compareBy({ !it.failing }, { it.namespace }, { it.name }))
  }

  /** The item of an object of [kind] that no server took; null when one did, and for an object made just now, whose Secret may still come. */
  private fun refusal(group: String, kind: String, obj: JsonObject, now: Instant): AttentionItem.OfModule? {
    val refusal = MonitoringRefusals.of(obj, now)?.takeIf { it.everywhere && !Conditions.settingUp(obj, now) } ?: return null
    val (namespace, name) = Attention.named(obj)
    return AttentionItem.OfModule(this.kind, kind, group, namespace, name, MonitoringRefusals.said(refusal, kind), failing = false, Reason.REFUSED)
  }

  /** The item of a scrape object in [trouble], its selector picking nothing when [empty], else with targets down. */
  internal fun item(group: String, kind: String, namespace: String, name: String, trouble: ScrapeTrouble, empty: Boolean): AttentionItem.OfModule =
    AttentionItem.OfModule(
      this.kind,
      kind,
      group,
      namespace,
      name,
      trouble.message,
      trouble.failing,
      if (empty) Reason.SELECTS_NOTHING else if (trouble.failing) Reason.FAILING else Reason.DOWN,
      about = trouble.subjects,
    )

  /** A scrape with what it picks and its targets, a server with what it selects and its pods ([MonitoringAround]). */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? {
    if (of.group != Monitoring.PROMETHEUS && of.group != Monitoring.VM) return null
    val obj = of.json()
    val around = MonitoringAround.read(of, obj, kube, versionOf)
    return MonitoringPages.of(of.group, of.kind, obj, around.context)?.copy(pods = around.pods?.pods, podsRefused = around.pods?.refused)
  }

  /** The scrapes that pick a Service or a Pod, where either operator runs. */
  override suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): EntryList? = coroutineScope {
    if (of.group.isNotEmpty() || (of.kind != "Service" && of.kind != "Pod") || of.found.none { !it.unread && it.kind in kinds }) return@coroutineScope null
    val scrapes =
      Monitoring.SCRAPE_KINDS.flatMap { (group, kinds) -> kinds.filter { Monitoring.selects(it) == of.kind }.map { group to it } }
        .map { (group, kind) -> async { runCatching { MonitoringReads.list(kube, versionOf, group, kind).map { kind to it } }.getOrDefault(emptyList()) } }
        .awaitAll()
        .flatten()
    MonitoringPages.scrapedBy(of.json(), of.kind, scrapes).takeIf { it.isNotEmpty() }?.let { EntryList("scraped-by", txt(R.string.mon_scraped_by), it) }
  }

  /** The rules and the other servers of either operator. */
  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group == Monitoring.VM && kind in SERVERS -> MetricsPages.metricsComponent(obj, kind)
      (group == Monitoring.VM && kind == "VMRule") || (group == Monitoring.PROMETHEUS && kind == "PrometheusRule") -> MetricsPages.rules(obj, now)
      else -> null
    }

  private val SERVERS = setOf("VMSingle", "VMCluster", "VMAgent", "VMAlert")

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.SELECTS_NOTHING -> R.string.now_group_scrapes_nothing
      Reason.FAILING -> R.string.now_group_scrapes_failing
      Reason.REFUSED -> R.string.now_group_mon_refused
      else -> R.string.now_group_scrapes_down
    }
}
