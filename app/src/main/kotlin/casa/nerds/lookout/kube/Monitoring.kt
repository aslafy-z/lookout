package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One target a scraper reports in its `/api/v1/targets`: a Prometheus, a Prometheus agent or a
 * vmagent. [pool] names the object it comes from (`serviceMonitor/<namespace>/<name>/<endpoint>`
 * for Prometheus, `serviceScrape/...` for vmagent); [vm] tells a vmagent's.
 */
data class ScrapeTarget(
  val pool: String,
  val scraper: String,
  val vm: Boolean,
  val url: String,
  val health: String,
  val lastError: String,
  val labels: Map<String, String>,
  val lastScrape: Instant? = null,
) {
  val up: Boolean
    get() = health == UP

  val down: Boolean
    get() = health == DOWN

  /** The address scraped, as its `instance` label names it. */
  val instance: String
    get() = labels["instance"] ?: url

  companion object {
    const val UP = "up"
    const val DOWN = "down"
  }
}

/** A scraper that could be asked for its targets: its name as people know it, and the API server proxy path it answers under. */
data class Scraper(val name: String, val base: String, val vm: Boolean)

/** What the scrapers answered: their [targets], and those that could not be asked, with why. */
data class ScrapeReport(val scrapers: List<Scraper>, val targets: List<ScrapeTarget>, val failed: List<Pair<String, Txt>> = emptyList())

/** Where a monitor looks for what it selects: its own namespace, any, or the ones it names. */
sealed interface NamespaceScope {
  fun holds(namespace: String?): Boolean

  data class Own(val namespace: String?) : NamespaceScope {
    override fun holds(namespace: String?) = namespace == this.namespace
  }

  data object Any : NamespaceScope {
    override fun holds(namespace: String?) = true
  }

  data class Named(val names: List<String>) : NamespaceScope {
    override fun holds(namespace: String?) = namespace in names
  }
}

/**
 * The rules the Prometheus and VictoriaMetrics operators follow to pick objects: label selectors,
 * the namespaces a monitor looks in, and the scrape pools their scrapers name after the objects
 * they come from. Pure, for the pages and for Now.
 */
object Monitoring {
  const val PROMETHEUS = IntegrationPages.PROMETHEUS
  const val VM = IntegrationPages.VICTORIA_METRICS

  /** The kinds that tell a scraper what to scrape, by group. */
  val SCRAPE_KINDS: Map<String, List<String>> =
    mapOf(
      PROMETHEUS to listOf("ServiceMonitor", "PodMonitor", "Probe", "ScrapeConfig"),
      VM to listOf("VMServiceScrape", "VMPodScrape", "VMNodeScrape", "VMProbe", "VMScrapeConfig"),
    )

  /** What a scrape kind selects with its selector: Services, Pods or Nodes; null for one that names its targets. */
  fun selects(kind: String): String? =
    when (kind) {
      "ServiceMonitor", "VMServiceScrape" -> "Service"
      "PodMonitor", "VMPodScrape" -> "Pod"
      "VMNodeScrape" -> "Node"
      else -> null
    }

  /** The first segment of the scrape pools of [kind]: what Prometheus and vmagent name its jobs after. */
  fun poolPrefixes(group: String, kind: String): Set<String> =
    when (group to kind) {
      // The VictoriaMetrics operator turns Prometheus operator objects into its own, which vmagent then names.
      PROMETHEUS to "ServiceMonitor" -> setOf("serviceMonitor", "serviceScrape")
      PROMETHEUS to "PodMonitor" -> setOf("podMonitor", "podScrape")
      PROMETHEUS to "Probe" -> setOf("probe")
      PROMETHEUS to "ScrapeConfig" -> setOf("scrapeConfig")
      VM to "VMServiceScrape" -> setOf("serviceScrape")
      VM to "VMPodScrape" -> setOf("podScrape")
      VM to "VMNodeScrape" -> setOf("nodeScrape")
      VM to "VMProbe" -> setOf("probe")
      VM to "VMScrapeConfig" -> setOf("scrapeConfig")
      else -> emptySet()
    }

  /**
   * The targets of [report] that come from the object [kind] [namespace]/[name] of [group]. A
   * VictoriaMetrics object is scraped by vmagent only; a Prometheus operator one by Prometheus,
   * or by vmagent once the VictoriaMetrics operator converted it under the same name.
   */
  fun targetsOf(report: ScrapeReport, group: String, kind: String, namespace: String?, name: String): List<ScrapeTarget> {
    val prefixes = poolPrefixes(group, kind)
    return report.targets.filter { t ->
      if (group == VM && !t.vm) return@filter false
      val parts = t.pool.split('/')
      parts.size >= 3 && parts[0] in prefixes && parts[1] == namespace.orEmpty() && parts[2] == name
    }
  }

  /** The targets of a `/api/v1/targets` answer, which Prometheus and vmagent give in one shape. */
  fun parseTargets(body: JsonObject, scraper: String, vm: Boolean): List<ScrapeTarget> =
    ((body["data"] as? JsonObject)?.get("activeTargets") as? JsonArray).orEmpty().mapNotNull { e ->
      val t = e as? JsonObject ?: return@mapNotNull null
      ScrapeTarget(
        pool = t.str("scrapePool") ?: return@mapNotNull null,
        scraper = scraper,
        vm = vm,
        url = t.str("scrapeUrl").orEmpty(),
        health = t.str("health").orEmpty(),
        lastError = t.str("lastError").orEmpty(),
        labels = (t["labels"] as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() },
        lastScrape = t.str("lastScrape")?.let { runCatching { Instant.parse(it) }.getOrNull() },
      )
    }

  /**
   * Whether [selector] (`matchLabels`, `matchExpressions`) picks an object of [labels]. An absent or
   * empty selector picks everything: what an absent one means is the caller's to say.
   */
  fun matches(selector: JsonElement?, labels: Map<String, String>): Boolean {
    val obj = selector as? JsonObject ?: return true
    val wanted = (obj["matchLabels"] as? JsonObject).orEmpty()
    if (wanted.any { (k, v) -> labels[k] != (v as? JsonPrimitive)?.contentOrNull }) return false
    return (obj["matchExpressions"] as? JsonArray).orEmpty().all { e ->
      val o = e as? JsonObject ?: return@all false
      val key = o.str("key") ?: return@all false
      val values = (o["values"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
      when (o.str("operator")) {
        "In" -> labels[key] in values
        "NotIn" -> labels[key] !in values
        "Exists" -> key in labels
        "DoesNotExist" -> key !in labels
        else -> false
      }
    }
  }

  /** The namespaces a ServiceMonitor, PodMonitor or VM scrape looks in: `namespaceSelector` with `any` or `matchNames`, else its own. */
  fun scope(obj: JsonObject): NamespaceScope {
    val own = obj.at("metadata", "namespace")?.str()
    val selector = obj.at("spec", "namespaceSelector") as? JsonObject ?: return NamespaceScope.Own(own)
    if (selector.str("any") == "true") return NamespaceScope.Any
    val names = (selector["matchNames"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    return if (names.isEmpty()) NamespaceScope.Own(own) else NamespaceScope.Named(names)
  }

  /** [scope] in words: the namespace, "any namespace", or the names. */
  fun scopeText(scope: NamespaceScope): Txt =
    when (scope) {
      is NamespaceScope.Own -> raw(scope.namespace.orEmpty())
      NamespaceScope.Any -> txt(R.string.mon_any_namespace)
      is NamespaceScope.Named -> raw(scope.names.joinToString(", "))
    }

  /** [selector] as people write it: `team=web, app in (shop)`; null when it picks everything. */
  fun selectorText(selector: JsonElement?): String? {
    val obj = selector as? JsonObject ?: return null
    val labels = (obj["matchLabels"] as? JsonObject).orEmpty().map { (k, v) -> "$k=${(v as? JsonPrimitive)?.contentOrNull.orEmpty()}" }
    val expressions =
      (obj["matchExpressions"] as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val key = o.str("key") ?: return@mapNotNull null
        val values = (o["values"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ")
        when (o.str("operator")) {
          "In" -> "$key in ($values)"
          "NotIn" -> "$key notin ($values)"
          "Exists" -> key
          "DoesNotExist" -> "!$key"
          else -> null
        }
      }
    return (labels + expressions).joinToString(", ").ifEmpty { null }
  }

  /** The labels of [selector] when it is made of `matchLabels` alone, as Search takes them; null otherwise. */
  fun plainLabels(selector: JsonElement?): Map<String, String>? {
    val obj = selector as? JsonObject ?: return emptyMap()
    if ((obj["matchExpressions"] as? JsonArray).orEmpty().isNotEmpty()) return null
    return (obj["matchLabels"] as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull ?: return null }
  }

  /**
   * The last error of a scrape in plain words, for the most common causes; null when Lookout
   * has no words for it, and the scraper's own words are shown.
   */
  fun plainError(error: String): Txt? {
    val e = error.lowercase()
    return when {
      e.isBlank() -> null
      "connection refused" in e -> txt(R.string.mon_err_refused)
      "no such host" in e || "server misbehaving" in e -> txt(R.string.mon_err_no_host)
      "context deadline exceeded" in e || "timeout" in e || "i/o timeout" in e -> txt(R.string.mon_err_timeout)
      "no route to host" in e || "network is unreachable" in e -> txt(R.string.mon_err_unreachable)
      "x509" in e || "certificate" in e -> txt(R.string.mon_err_certificate)
      "server gave http response to https client" in e -> txt(R.string.mon_err_https_to_http)
      Regex("\\b(401|403)\\b").containsMatchIn(e) -> txt(R.string.mon_err_denied)
      Regex("\\b404\\b").containsMatchIn(e) -> txt(R.string.mon_err_not_found)
      Regex("\\b5\\d\\d\\b").containsMatchIn(e) -> txt(R.string.mon_err_server)
      "body size limit" in e || "sample limit" in e || "label limit" in e -> txt(R.string.mon_err_limit)
      else -> null
    }
  }

  /** What a target's row says of its error: Lookout's plain words, or the scraper's. */
  fun errorText(error: String): Txt = plainError(error) ?: raw(error)

  private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

  private fun JsonElement.str(): String? = (this as? JsonPrimitive)?.contentOrNull

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }
}
