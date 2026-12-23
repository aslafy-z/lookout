package casa.nerds.lookout.data

import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationReads
import casa.nerds.lookout.integrations.Operated
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.ScrapeReport
import casa.nerds.lookout.kube.Scraper
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The reads of the monitoring pages and of their Now items: objects of the Prometheus and
 * VictoriaMetrics operators at the versions Lookout knows ([VersionOf]), and the targets of the
 * scrapers they run, through the API server proxy. They run inside a [ClusterData] call.
 */
object MonitoringReads {

  /** How long a scraper has to answer for its targets. */
  private const val TIMEOUT_MS = 10_000L

  /** The plural of each kind read here, by kind. */
  val PLURALS =
    mapOf(
      "ServiceMonitor" to "servicemonitors", "PodMonitor" to "podmonitors", "Probe" to "probes", "ScrapeConfig" to "scrapeconfigs", "PrometheusRule" to "prometheusrules",
      "AlertmanagerConfig" to "alertmanagerconfigs", "Prometheus" to "prometheuses", "PrometheusAgent" to "prometheusagents",
      "VMServiceScrape" to "vmservicescrapes", "VMPodScrape" to "vmpodscrapes", "VMNodeScrape" to "vmnodescrapes", "VMProbe" to "vmprobes", "VMScrapeConfig" to "vmscrapeconfigs",
      "VMAgent" to "vmagents", "VMUser" to "vmusers", "VMAlertmanagerConfig" to "vmalertmanagerconfigs",
    )

  /**
   * Every object of [kind] in [group] the credentials may read, at the version [versionOf]
   * gives; none when the cluster serves it at no version Lookout knows, or no more (404).
   */
  suspend fun list(kube: KubeClient, versionOf: VersionOf, group: String, kind: String): List<JsonObject> {
    val plural = PLURALS[kind] ?: return emptyList()
    return try {
      IntegrationReads.listed(kube, versionOf, group, kind, plural)
    } catch (e: KubeApiException) {
      if (e.code == 404) emptyList() else throw e
    }
  }

  /** The objects of [path] (a collection) narrowed by [selector], a label selector query. */
  suspend fun selected(kube: KubeClient, path: String, selector: String?): List<JsonObject> =
    items(kube.raw(path + selector?.let { "?labelSelector=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()))

  /** The labels of every namespace by name; null when the credentials may not list namespaces. */
  suspend fun namespaceLabels(kube: KubeClient): Map<String, Map<String, String>>? =
    runCatching {
        items(kube.raw("/api/v1/namespaces")).associate { n ->
          val meta = n["metadata"] as? JsonObject
          (meta?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty() to (meta?.get("labels") as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() }
        }
      }
      .getOrNull()

  /**
   * The scrapers to ask for targets: the first replica of each shard of every Prometheus and
   * PrometheusAgent of the operator, every vmagent of the VictoriaMetrics operator, and the
   * Prometheus discovery found outside the operator ([found]).
   */
  suspend fun scrapers(kube: KubeClient, versionOf: VersionOf, found: List<Integration>): List<Scraper> = coroutineScope {
    val prometheus = async { runCatching { list(kube, versionOf, Monitoring.PROMETHEUS, "Prometheus") }.getOrDefault(emptyList()) }
    val agents = async { runCatching { list(kube, versionOf, Monitoring.PROMETHEUS, "PrometheusAgent") }.getOrDefault(emptyList()) }
    val vmagents = async { runCatching { list(kube, versionOf, Monitoring.VM, "VMAgent") }.getOrDefault(emptyList()) }
    val operated = prometheus.await().flatMap { shards(it, "prometheus", "Prometheus") } + agents.await().flatMap { shards(it, "prom-agent", "Prometheus agent") }
    val vm =
      vmagents.await().mapNotNull(::vmagent)
    // An operator's Prometheus is asked at its pods above; others are plain installs.
    val plain =
      found
        .filter { it.kind == IntegrationKind.PROMETHEUS && !it.operated && it.service != null && it.service.name != "prometheus-operated" && !it.service.name.endsWith("-operated") }
        .map { Scraper("Prometheus ${it.service!!.name}", it.service.proxyPath() + it.pathPrefix, vm = false) }
    operated + vm + plain
  }

  /** The vmagent of [obj], a VMAgent, at the port it names: its text goes into a path, so only a port number is taken, else the default one. */
  fun vmagent(obj: JsonObject): Scraper? {
    val ns = obj.str("metadata", "namespace") ?: return null
    val name = obj.str("metadata", "name") ?: return null
    val port = obj.str("spec", "port")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 8429
    return Scraper("vmagent $name", "/api/v1/namespaces/$ns/services/vmagent-$name:$port/proxy", vm = true)
  }

  /**
   * The first replica of each shard of [obj], a Prometheus or a PrometheusAgent whose pods the
   * operator names after [pods], asked at the prefix and over the scheme its object gives.
   */
  fun shards(obj: JsonObject, pods: String, title: String): List<Scraper> {
    val ns = obj.str("metadata", "namespace") ?: return emptyList()
    val name = obj.str("metadata", "name") ?: return emptyList()
    val count = obj.str("spec", "shards")?.toIntOrNull() ?: 1
    val scheme = if (Operated.https(obj)) "https:" else ""
    return (0 until count).map { s ->
      val pod = if (s == 0) "$pods-$name-0" else "$pods-$name-shard-$s-0"
      Scraper(if (count > 1) "$title $name ($s)" else "$title $name", "/api/v1/namespaces/$ns/pods/$scheme$pod:9090/proxy" + Operated.prefix(obj), vm = false)
    }
  }

  /** The active targets of each of [scrapers]; one that does not answer is told in [ScrapeReport.failed]. */
  suspend fun report(kube: KubeClient, scrapers: List<Scraper>): ScrapeReport = coroutineScope {
    val answers =
      scrapers.map { s ->
        async {
          s to runCatching { withTimeout(TIMEOUT_MS) { Monitoring.parseTargets(kube.raw(s.base + "/api/v1/targets?state=active"), s.name, s.vm) } }
        }
      }.awaitAll()
    ScrapeReport(
      scrapers,
      answers.flatMap { it.second.getOrDefault(emptyList()) },
      answers.mapNotNull { (s, r) -> r.exceptionOrNull()?.let { e -> s.name to if (e is kotlinx.coroutines.TimeoutCancellationException) txt(casa.nerds.lookout.R.string.mon_scraper_timeout) else casa.nerds.lookout.text.raw(e.message ?: e::class.simpleName.orEmpty()) } },
    )
  }

  private fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

  private fun JsonObject.str(vararg keys: String): String? {
    var current: kotlinx.serialization.json.JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return (current as? JsonPrimitive)?.contentOrNull
  }
}
