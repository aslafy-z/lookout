package casa.nerds.lookout.data

import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.KindVersions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Monitoring
import casa.nerds.lookout.kube.ScrapeReport
import casa.nerds.lookout.kube.Scraper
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
 * VictoriaMetrics operators in the versions [KindVersions] knows, and the targets of the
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
      "VMAgent" to "vmagents", "VMUser" to "vmusers",
    )

  /**
   * Every object of [kind] in [group] the credentials may read, in the version [KindVersions]
   * knows for it; none when the cluster does not serve that version (404).
   */
  suspend fun list(kube: KubeClient, group: String, kind: String): List<JsonObject> {
    val version = KindVersions.known(group, kind)?.first() ?: return emptyList()
    val plural = PLURALS[kind] ?: return emptyList()
    return try {
      kube.access.list(Listed(group, plural)) { ns -> items(kube.raw(KubeClient.collection("/apis/$group/$version", plural, ns))) }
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
  suspend fun scrapers(kube: KubeClient, found: List<Integration>): List<Scraper> = coroutineScope {
    val prometheus = async { runCatching { list(kube, Monitoring.PROMETHEUS, "Prometheus") }.getOrDefault(emptyList()) }
    val agents = async { runCatching { list(kube, Monitoring.PROMETHEUS, "PrometheusAgent") }.getOrDefault(emptyList()) }
    val vmagents = async { runCatching { list(kube, Monitoring.VM, "VMAgent") }.getOrDefault(emptyList()) }
    fun shards(obj: JsonObject, prefix: String, title: String): List<Scraper> {
      val ns = obj.str("metadata", "namespace") ?: return emptyList()
      val name = obj.str("metadata", "name") ?: return emptyList()
      val count = obj.str("spec", "shards")?.toIntOrNull() ?: 1
      return (0 until count).map { s ->
        val pod = if (s == 0) "$prefix-$name-0" else "$prefix-$name-shard-$s-0"
        Scraper(if (count > 1) "$title $name ($s)" else "$title $name", "/api/v1/namespaces/$ns/pods/$pod:9090/proxy", vm = false)
      }
    }
    val operated = prometheus.await().flatMap { shards(it, "prometheus", "Prometheus") } + agents.await().flatMap { shards(it, "prom-agent", "Prometheus agent") }
    val vm =
      vmagents.await().mapNotNull { a ->
        val ns = a.str("metadata", "namespace") ?: return@mapNotNull null
        val name = a.str("metadata", "name") ?: return@mapNotNull null
        Scraper("vmagent $name", "/api/v1/namespaces/$ns/services/vmagent-$name:${a.str("spec", "port") ?: "8429"}/proxy", vm = true)
      }
    // Discovery finds an operator's Prometheus by its "-operated" Service; others are plain installs.
    val plain =
      found
        .filter { it.kind == IntegrationKind.PROMETHEUS && it.service != null && it.service.name != "prometheus-operated" && !it.service.name.endsWith("-operated") }
        .map { Scraper("Prometheus ${it.service!!.name}", it.service.proxyPath() + it.pathPrefix, vm = false) }
    operated + vm + plain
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
