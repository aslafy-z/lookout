package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.failedStat
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Logins
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a server or a VMAuth selects of one kind: the objects, null when they could not be read, and the Search query that lists them when Search can. */
data class Selection(val kind: String, val group: String, val items: List<Ref>?, val search: String?)

/**
 * What a monitoring page reads around its object. [picked] are the Services, Pods or Nodes a
 * monitor's selector picks (null when not read); [report] what the scrapers answered;
 * [selections] what a server selects, kind by kind; [claims] the claims of its pods;
 * [runningVersion] the version its pods run, for a server whose spec names none.
 */
data class MonitoringContext(
  val picked: List<JsonObject>? = null,
  val report: ScrapeReport? = null,
  val selections: List<Selection> = emptyList(),
  val claims: List<String> = emptyList(),
  val runningVersion: String? = null,
)

/** Why a scrape object is on Now: its targets down, or a selector that picks nothing. [subjects] are what its down targets scrape. */
data class ScrapeTrouble(val message: Txt, val failing: Boolean, val subjects: List<Subject>)

/**
 * Designed pages for the kinds of the Prometheus and VictoriaMetrics operators that tell what to
 * scrape (ServiceMonitor, PodMonitor, Probe, ScrapeConfig and the VM scrapes), the Prometheus
 * operator's servers (Prometheus, PrometheusAgent, Alertmanager, ThanosRuler), the
 * Alertmanager configurations of both, and VMAuth and VMUser. Each reads one object's JSON in a
 * version [KnownVersions] knows, and what was read around it.
 */
object MonitoringPages {

  /** The Prometheus operator kinds that run a server, with the selectors each one has. */
  private val SERVERS = setOf("Prometheus", "PrometheusAgent", "Alertmanager", "ThanosRuler")

  /** The page of [kind] in [group], or null when this file has none for it. */
  fun of(group: String, kind: String, obj: JsonObject, ctx: MonitoringContext = MonitoringContext(), now: Instant = Instant.now()): KindPage? =
    when {
      Monitoring.SCRAPE_KINDS[group]?.contains(kind) == true -> scrape(obj, group, kind, ctx, now)
      group == Monitoring.PROMETHEUS && kind in SERVERS -> server(obj, kind, ctx)
      group == Monitoring.PROMETHEUS && kind == "AlertmanagerConfig" -> alertmanagerConfig(obj, vm = false, now)
      group == Monitoring.VM && kind == "VMAlertmanagerConfig" -> alertmanagerConfig(obj, vm = true, now)
      group == Monitoring.VM && kind == "VMAuth" -> vmAuth(obj, ctx)
      group == Monitoring.VM && kind == "VMAlertmanager" -> vmAlertmanager(obj, ctx)
      group == Monitoring.VM && kind == "VMUser" -> vmUser(obj, now)
      else -> null
    }

  // What to scrape

  /** A ServiceMonitor, PodMonitor, Probe, ScrapeConfig or VM scrape: what it selects, how, and its targets. */
  fun scrape(obj: JsonObject, group: String, kind: String, ctx: MonitoringContext, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val name = obj.name()
    val spec = obj.at("spec")
    val vm = group == Monitoring.VM
    val selects = Monitoring.selects(kind)
    val scope = Monitoring.scope(obj)
    val selector = spec?.at("selector")
    val rows = mutableListOf<Pair<Txt, Txt>>()
    val sections = mutableListOf<EntryList>()
    val stats = mutableListOf<Stat>()
    val endpoints = endpoints(kind, spec, vm)

    if (selects != null) {
      if (selects != "Node") rows += row(R.string.mon_label_namespaces, Monitoring.scopeText(scope))
      rows += row(R.string.label_selector, LabelSelectors.text(selector)?.let(::raw) ?: txt(R.string.mon_everything))
      spec?.at("jobLabel")?.text()?.let { rows += row(R.string.mon_label_job_label, it) }
    }
    val picked = ctx.picked?.takeIf { selects != null }
    if (picked != null && selects != null) {
      val wanted = endpoints.mapNotNull { it.port }
      val entries = picked.map { pickedEntry(selects, it, ns, wanted) }.sortedBy { it.ok != false }
      stats += stat("${picked.size}", R.string.mon_stat_selected, picked.isEmpty())
      sections +=
        EntryList(
          "selects",
          txt(
            when (selects) {
              "Service" -> R.string.mon_list_services
              "Pod" -> R.string.mon_list_pods
              else -> R.string.mon_list_nodes
            }
          ),
          entries,
          search = pickedSearch(selects, selector, scope),
          // The selector and the namespaces are rows above: the list does not say them again.
          empty = txt(R.string.mon_selects_none),
        )
    }
    if (endpoints.isNotEmpty() && selects != null) {
      stats += countStat(endpoints.size, R.plurals.mon_stat_endpoints)
      sections += EntryList("endpoints", txt(R.string.mon_list_endpoints), endpoints.map { it.entry })
    }

    // Probes and scrape configs name their targets.
    val probeSpec = if (kind == "VMProbe") spec?.at("vmProberSpec") else spec?.at("prober")
    if (kind == "Probe" || kind == "VMProbe") {
      probeSpec?.at("url")?.text()?.let { rows += row(R.string.mon_label_prober, listOfNotNull(probeSpec.at("scheme")?.text()?.let { "$it://" }, it, probeSpec.at("path")?.text()).joinToString("")) }
      spec?.at("module")?.text()?.let { rows += row(R.string.mon_label_module, it) }
      spec?.at("interval")?.text()?.let { rows += row(R.string.label_interval, it) }
      spec?.at("targets", "ingress")?.let { ing -> rows += row(R.string.mon_label_ingresses, LabelSelectors.text(ing.at("selector"))?.let(::raw) ?: txt(R.string.mon_everything)) }
    }
    if (kind == "ScrapeConfig" || kind == "VMScrapeConfig") {
      (spec?.at("scrapeInterval") ?: spec?.at("scrape_interval"))?.text()?.let { rows += row(R.string.label_interval, it) }
      (spec?.at("metricsPath") ?: spec?.at("path"))?.text()?.let { rows += row(R.string.label_path, it) }
      spec?.at("scheme")?.text()?.let { rows += row(R.string.mon_label_scheme, it) }
      val discovery = (spec as? JsonObject).orEmpty().filter { (k, v) -> k.endsWith("SDConfigs") && v is JsonArray && v.isNotEmpty() }.map { (k, v) -> "${k.removeSuffix("SDConfigs")} ×${(v as JsonArray).size}" }
      if (discovery.isNotEmpty()) rows += row(R.string.mon_label_discovery, discovery.joinToString(", "))
    }
    val static = staticTargets(kind, spec)
    if (static.isNotEmpty()) sections += EntryList("static", txt(R.string.mon_list_static), static.map { Entry(it) })

    // The targets, as the scrapers report them.
    val report = ctx.report
    val mine = report?.let { Monitoring.targetsOf(it, group, kind, ns, name) }.orEmpty()
    val down = mine.filter { it.down }
    val up = mine.count { it.up }
    if (report != null) {
      if (mine.isNotEmpty()) stats += failedStat(down.size, R.string.mon_stat_down)
      sections += EntryList("targets", txt(R.string.mon_list_targets), targetEntries(mine), empty = noTargetText(report, vm))
      if (report.failed.isNotEmpty()) rows += row(R.string.mon_label_not_asked, report.failed.map { (scraper, why) -> listOf(raw(scraper), why).joined(": ") }.joined("\n"))
    }

    val refused = MonitoringRefusals.problem(obj, kind, now)
    val headline =
      when {
        mine.isNotEmpty() -> txt(R.string.mon_targets_up, up, mine.size)
        picked != null && picked.isEmpty() -> txt(R.string.mon_scrapes_nothing)
        picked != null -> plural(R.plurals.mon_selects_count, picked.size, picked.size)
        static.isNotEmpty() -> plural(R.plurals.mon_static_count, static.size, static.size)
        else -> vmState(obj).first ?: raw(kind)
      }
    val problem =
      when {
        refused != null -> refused
        down.isNotEmpty() -> txt(R.string.mon_target_problem, down.first().instance, Monitoring.errorText(down.first().lastError))
        picked != null && picked.isEmpty() && selects != null -> selectsNone(selects)
        else -> null
      }
    return KindPage(stats, rows, headline = headline, problem = problem, lists = sections)
  }

  /** One endpoint of a monitor: the port it names (null for none), and its row. */
  private class Endpoint(val port: String?, val entry: Entry)

  /** The endpoints a monitor scrapes on what it selects: port, path, scheme, interval, relabelings. */
  private fun endpoints(kind: String, spec: JsonElement?, vm: Boolean): List<Endpoint> {
    val list =
      when (kind) {
        "ServiceMonitor", "VMServiceScrape" -> spec.list("endpoints")
        "PodMonitor", "VMPodScrape" -> spec.list("podMetricsEndpoints")
        "VMNodeScrape" -> listOfNotNull(spec)
        else -> emptyList()
      }
    return list.map { e ->
      val port = e.at("port")?.text()
      val title = port ?: e.at("portNumber")?.text() ?: e.at("targetPort")?.text() ?: "-"
      val relabelings = e.list(if (vm) "relabelConfigs" else "relabelings").size + e.list(if (vm) "metricRelabelConfigs" else "metricRelabelings").size
      val detail =
        listOfNotNull(
          raw(e.at("path")?.text() ?: "/metrics"),
          raw(e.at("scheme")?.text() ?: "http"),
          e.at("interval")?.text()?.let { txt(R.string.intg_every, it) },
          relabelings.takeIf { it > 0 }?.let { plural(R.plurals.mon_relabelings, it, it) },
        ).joined(" · ")
      Endpoint(port?.takeIf { kind != "VMNodeScrape" }, Entry(title, detail))
    }
  }

  /** The row of a Service, Pod or Node a monitor selects; a Service without the port its endpoints name is marked. */
  private fun pickedEntry(kind: String, o: JsonObject, monitorNamespace: String?, wanted: List<String>): Entry {
    val ns = o.namespace()
    val name = o.name()
    val where = ns?.takeIf { it != monitorNamespace }?.let(::raw)
    return when (kind) {
      "Service" -> {
        val ports = o.list("spec", "ports")
        val names = ports.mapNotNull { it.at("name")?.text() }
        val missing = wanted.isNotEmpty() && wanted.none { it in names }
        val portText = raw(ports.joinToString(", ") { p -> listOfNotNull(p.at("name")?.text(), p.at("port")?.text()).joinToString(" ") })
        Entry(name, listOfNotNull(where, if (missing) txt(R.string.mon_no_port, wanted.joinToString(", ")) else portText).joined(" · "), ok = !missing, target = Ref("Service", ns, name))
      }
      "Pod" -> {
        val statuses = o.list("status", "containerStatuses")
        val ready = statuses.isNotEmpty() && statuses.all { it.at("ready")?.text() == "true" }
        Entry(name, listOfNotNull(where, raw(o.at("status", "phase")?.text().orEmpty())).joined(" · "), ok = ready, target = Ref("Pod", ns, name))
      }
      else -> {
        val ready = o.list("status", "conditions").firstOrNull { it.at("type")?.text() == "Ready" }?.at("status")?.text() == "True"
        Entry(name, raw(if (ready) "Ready" else "NotReady"), ok = ready, target = Ref("Node", null, name))
      }
    }
  }

  /** The Search query that lists what a monitor selects, where Search can say it: labels alone, in one namespace or any. */
  private fun pickedSearch(kind: String, selector: JsonElement?, scope: NamespaceScope): String? {
    val labels = Monitoring.plainLabels(selector) ?: return null
    val ns =
      when (scope) {
        is NamespaceScope.Own -> scope.namespace
        NamespaceScope.Any -> null
        is NamespaceScope.Named -> scope.names.singleOrNull() ?: return null
      }
    return (listOf("kind:" + Search.short(kind)) + labels.map { (k, v) -> "$k=$v" } + listOfNotNull(ns?.takeIf { kind != "Node" }?.let { "ns:$it" })).joinToString(" ", postfix = " ")
  }

  /** "Selects no Service": the problem line of a monitor that selects nothing, short; its selector is a row of the page. */
  private fun selectsNone(kind: String): Txt =
    txt(
      when (kind) {
        "Service" -> R.string.mon_selects_no_service
        "Pod" -> R.string.mon_selects_no_pod
        else -> R.string.mon_selects_no_node
      }
    )

  /** "No Service in media has app=web": what Now says of a monitor that selects nothing. */
  private fun nothingText(kind: String, scope: NamespaceScope, selector: JsonElement?): Txt {
    val labels = LabelSelectors.text(selector)?.let(::raw) ?: txt(R.string.mon_everything)
    return when (kind) {
      "Service" -> txt(R.string.mon_no_service, Monitoring.scopeText(scope), labels)
      "Pod" -> txt(R.string.mon_no_pod, Monitoring.scopeText(scope), labels)
      else -> txt(R.string.mon_no_node, labels)
    }
  }

  /** The addresses a Probe or a scrape config names itself. */
  private fun staticTargets(kind: String, spec: JsonElement?): List<String> =
    when (kind) {
      "Probe" -> spec.list("targets", "staticConfig", "static").mapNotNull { it.text() }
      "VMProbe" -> spec.list("targets", "staticConfig", "targets").mapNotNull { it.text() }
      "ScrapeConfig", "VMScrapeConfig" -> spec.list("staticConfigs").flatMap { c -> c.list("targets").mapNotNull { it.text() } }
      else -> emptyList()
    }

  /** The targets of an object, down first, then those not scraped yet, then up; a target of a pod opens it. */
  fun targetEntries(targets: List<ScrapeTarget>): List<Entry> =
    targets
      .sortedWith(compareBy<ScrapeTarget> { if (it.down) 0 else if (it.up) 2 else 1 }.thenBy { it.instance })
      .map { t ->
        val pod = t.labels["pod"]?.let { p -> t.labels["namespace"]?.let { Ref("Pod", it, p) } }
        val plain = Monitoring.plainError(t.lastError)
        Entry(
          t.instance,
          when {
            t.down -> plain ?: raw(t.lastError.ifEmpty { t.health })
            t.up -> txt(R.string.mon_target_up, t.scraper)
            else -> txt(R.string.mon_target_pending, t.scraper)
          },
          ok = if (t.down) false else if (t.up) true else null,
          target = pod,
          facts = if (t.down && plain != null) listOf(row(R.string.mon_label_error, t.lastError)) else emptyList(),
        )
      }

  /** What the targets list says when no scraper has a target of the object. */
  private fun noTargetText(report: ScrapeReport, vm: Boolean): Txt {
    val asked = report.scrapers.filter { !vm || it.vm }
    return if (asked.isEmpty()) txt(if (vm) R.string.mon_no_vmagent else R.string.mon_no_scraper) else txt(R.string.mon_no_target_in, asked.joinToString(", ") { it.name })
  }

  /**
   * Why a scrape object needs a person: targets down (failing when all are), or a selector that
   * picks nothing past [Conditions.SETUP_GRACE] after its creation. [picked] is how many
   * objects its selector picks, null when not known.
   */
  fun scrapeTrouble(obj: JsonObject, group: String, kind: String, picked: Int?, targets: List<ScrapeTarget>, now: Instant): ScrapeTrouble? {
    val down = targets.filter { it.down }
    if (down.isNotEmpty()) {
      val subjects =
        down.flatMap { t ->
          val ns = t.labels["namespace"] ?: return@flatMap emptyList()
          listOfNotNull(t.labels["service"]?.let { Subject("Service", ns, it) }, t.labels["pod"]?.let { Subject("Pod", ns, it) })
        }.distinct()
      return ScrapeTrouble(txt(R.string.mon_now_down, down.size, targets.size, Monitoring.errorText(down.first().lastError)), failing = down.size == targets.size, subjects = subjects)
    }
    val selects = Monitoring.selects(kind) ?: return null
    if (picked != 0) return null
    val created = obj.at("metadata", "creationTimestamp")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    if (created != null && Duration.between(created, now) < Conditions.SETUP_GRACE) return null
    return ScrapeTrouble(nothingText(selects, Monitoring.scope(obj), obj.at("spec", "selector")), failing = false, subjects = emptyList())
  }

  /**
   * The objects a scrape kind may pick of [candidates] (Services, Pods or Nodes, read in the
   * namespaces it looks in or wider): those its selector and namespaces take.
   */
  fun picked(obj: JsonObject, kind: String, candidates: List<JsonObject>): List<JsonObject> {
    val scope = Monitoring.scope(obj)
    val selector = obj.at("spec", "selector")
    val node = Monitoring.selects(kind) == "Node"
    return candidates.filter { c -> (node || scope.holds(c.namespace())) && Monitoring.matches(selector, c.labels()) }
  }

  /** How many of [candidates] (a namespace and labels each) the selector and namespaces of a scrape object of [kind] pick. */
  fun pickedCount(obj: JsonObject, kind: String, candidates: List<Pair<String?, Map<String, String>>>): Int {
    val scope = Monitoring.scope(obj)
    val selector = obj.at("spec", "selector")
    val node = Monitoring.selects(kind) == "Node"
    return candidates.count { (ns, labels) -> (node || scope.holds(ns)) && Monitoring.matches(selector, labels) }
  }

  /** The Prometheus operator kind the VictoriaMetrics operator converts into each of its own, under the same name. */
  val CONVERTED =
    mapOf(
      "VMServiceScrape" to "ServiceMonitor", "VMPodScrape" to "PodMonitor", "VMProbe" to "Probe", "VMScrapeConfig" to "ScrapeConfig",
      "VMRule" to "PrometheusRule", "VMAlertmanagerConfig" to "AlertmanagerConfig",
    )

  /** What [kind] of a Service's or a Pod's page lists as "Scraped by": the scrape objects of [monitors] that pick [target]. */
  fun scrapedBy(target: JsonObject, kind: String, monitors: List<Pair<String, JsonObject>>): List<Entry> {
    val ns = target.namespace()
    val labels = target.labels()
    return monitors
      .filter { (k, m) -> Monitoring.selects(k) == kind && Monitoring.scope(m).holds(ns) && Monitoring.matches(m.at("spec", "selector"), labels) }
      .map { (k, m) ->
        val group = if (k.startsWith("VM")) Monitoring.VM else Monitoring.PROMETHEUS
        Entry(m.name(), listOfNotNull(raw(k), m.namespace()?.takeIf { it != ns }?.let(::raw)).joined(" · "), target = Ref(k, m.namespace(), m.name(), group))
      }
      .sortedBy { it.title }
  }

  // Servers of the Prometheus operator

  /** The Service the operator puts in front of each kind of server, one per namespace. */
  private fun governing(kind: String): String =
    when (kind) {
      "Prometheus" -> "prometheus-operated"
      "PrometheusAgent" -> "prometheus-agent-operated"
      "Alertmanager" -> "alertmanager-operated"
      else -> "thanos-ruler-operated"
    }

  /** The StatefulSet of a server (the first shard's for a sharded Prometheus). */
  private fun statefulSet(kind: String, name: String): String =
    when (kind) {
      "Prometheus" -> "prometheus-$name"
      "PrometheusAgent" -> "prom-agent-$name"
      "Alertmanager" -> "alertmanager-$name"
      else -> "thanos-ruler-$name"
    }

  /** The label selector of a server's pods and claims: what its status says, else the operator's labels. */
  fun podSelector(kind: String, obj: JsonObject): String? {
    if (kind !in SERVERS) return null
    obj.at("status", "selector")?.text()?.takeIf { it.isNotEmpty() }?.let { return it }
    val app =
      when (kind) {
        "Prometheus" -> "prometheus"
        "PrometheusAgent" -> "prometheus-agent"
        "Alertmanager" -> "alertmanager"
        else -> "thanos-ruler"
      }
    return "app.kubernetes.io/name=$app,app.kubernetes.io/instance=${obj.name()}"
  }

  /** The kinds a server selects, each with the fields of its selector and its namespace selector. */
  fun selectors(kind: String): List<Triple<String, String, String>> {
    val scrape =
      listOf(
        Triple("ServiceMonitor", "serviceMonitorSelector", "serviceMonitorNamespaceSelector"),
        Triple("PodMonitor", "podMonitorSelector", "podMonitorNamespaceSelector"),
        Triple("Probe", "probeSelector", "probeNamespaceSelector"),
        Triple("ScrapeConfig", "scrapeConfigSelector", "scrapeConfigNamespaceSelector"),
      )
    val rules = Triple("PrometheusRule", "ruleSelector", "ruleNamespaceSelector")
    return when (kind) {
      "Prometheus" -> scrape + rules
      "PrometheusAgent" -> scrape
      "Alertmanager" -> listOf(Triple("AlertmanagerConfig", "alertmanagerConfigSelector", "alertmanagerConfigNamespaceSelector"))
      "ThanosRuler" -> listOf(rules)
      else -> emptyList()
    }
  }

  /**
   * What a Prometheus operator server selects of [candidates] (objects by kind, null for one that
   * could not be read), as the operator reads its selectors: none without a selector, an empty one
   * takes all; its own namespace without a namespace selector, an empty one takes all, else the
   * namespaces whose labels match, from [namespaces] (name to labels; null when they could not be
   * read, which leaves what is selected unknown).
   */
  fun selections(kind: String, obj: JsonObject, candidates: Map<String, List<JsonObject>?>, namespaces: Map<String, Map<String, String>>?): List<Selection> {
    val spec = obj.at("spec")
    val own = obj.namespace()
    return selectors(kind).map { (k, field, nsField) ->
      val selector = spec?.at(field)
      val nsSelector = spec?.at(nsField)
      val all = nsSelector is JsonObject && nsSelector.isEmptySelector()
      fun inScope(ns: String?): Boolean =
        when {
          nsSelector == null -> ns == own
          all -> true
          else -> Monitoring.matches(nsSelector, namespaces?.get(ns).orEmpty())
        }
      val unread = (k in candidates && candidates[k] == null) || (nsSelector != null && !all && namespaces == null)
      val items =
        if (selector == null) emptyList()
        else if (unread) null
        else candidates[k].orEmpty().filter { inScope(it.namespace()) && Monitoring.matches(selector, it.labels()) }.map { Ref(k, it.namespace(), it.name(), Monitoring.PROMETHEUS) }.sortedWith(compareBy({ it.namespace }, { it.name }))
      val search = if (selector == null || (nsSelector != null && !all)) null else selectionSearch(k, selector, if (all) null else own)
      Selection(k, Monitoring.PROMETHEUS, items, search)
    }
  }

  /** The Search query for objects of [kind] that [selector] picks in [namespace] (any when null), when it is made of labels alone. */
  private fun selectionSearch(kind: String, selector: JsonElement?, namespace: String?): String? {
    val labels = Monitoring.plainLabels(selector) ?: return null
    return (listOf("kind:" + kind.lowercase()) + labels.map { (k, v) -> "$k=$v" } + listOfNotNull(namespace?.let { "ns:$it" })).joinToString(" ", postfix = " ")
  }

  /** A Prometheus, PrometheusAgent, Alertmanager or ThanosRuler: replicas ready, version, retention and storage, what it selects. */
  fun server(obj: JsonObject, kind: String, ctx: MonitoringContext): KindPage {
    val ns = obj.namespace()
    val name = obj.name()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val want = (spec.int("replicas") ?: 1) * (if (kind == "Prometheus" || kind == "PrometheusAgent") spec.int("shards") ?: 1 else 1)
    val available = status.int("availableReplicas") ?: 0
    val conditions = obj.list("status", "conditions")
    val unwell = listOf("Available", "Reconciled").firstNotNullOfOrNull { t -> conditions.firstOrNull { it.at("type")?.text() == t && it.at("status")?.text() != "True" } }
    val version = spec?.at("version")?.text() ?: ctx.runningVersion
    val retention =
      when (kind) {
        "PrometheusAgent" -> null
        "Alertmanager" -> spec?.at("retention")?.text() ?: "120h"
        else -> spec?.at("retention")?.text() ?: if (spec?.at("retentionSize") == null) "24h" else null
      }
    val claim = spec?.at("storage", "volumeClaimTemplate")
    val size = claim?.at("spec", "resources", "requests", "storage")?.text()
    val storage: Txt =
      when {
        size != null -> raw(listOfNotNull(size, claim.at("spec", "storageClassName")?.text()).joinToString(" · "))
        spec?.at("storage", "emptyDir") != null -> txt(R.string.mon_storage_empty_dir)
        else -> txt(R.string.mon_storage_none)
      }
    val stats =
      listOfNotNull(
        version?.let { stat(it, R.string.mon_stat_version) },
        retention?.let { stat(durationSaid(it), R.string.stat_retention) },
        stat(size?.let(::raw) ?: txt(R.string.mon_none), R.string.stat_storage, size == null && kind != "Alertmanager"),
        spec.int("shards")?.takeIf { it > 1 }?.let { countStat(it, R.plurals.mon_stat_shards) },
      )
    val urls = mutableMapOf<Txt, String>()
    val external = spec?.at("externalUrl")?.text()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    external?.let { urls[raw(it)] = it }
    // The tiles hold the version, the retention and the size of the storage: a row only adds what they cannot say.
    val rows =
      listOfNotNull(
        spec?.at("retentionSize")?.text()?.let { row(R.string.mon_label_retention, listOfNotNull(retention?.let { raw(durationSaid(it)) }, txt(R.string.mon_at_most, it)).joined(" · ")) },
        row(R.string.label_storage, storage).takeIf { size == null || claim.at("spec", "storageClassName") != null },
        spec?.at("externalUrl")?.text()?.let { row(R.string.mon_label_external_url, it) },
        spec?.at("scrapeInterval")?.text()?.let { row(R.string.label_scrape_interval, it) },
        spec?.at("evaluationInterval")?.text()?.let { row(R.string.mon_label_evaluation_interval, it) },
        spec.list("remoteWrite").mapNotNull { it.at("url")?.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_remote_write, it.joinToString("\n")) },
        (spec.list("alerting", "alertmanagers").mapNotNull { a -> a.at("name")?.text()?.let { n -> "${a.at("namespace")?.text() ?: ns}/$n" + (a.at("port")?.text()?.let { ":$it" }.orEmpty()) } } +
            spec.list("alertmanagersUrl").mapNotNull { it.text() })
          .takeIf { it.isNotEmpty() }
          ?.let { row(R.string.mon_label_alertmanagers, it.joinToString("\n")) },
        spec.list("queryEndpoints").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.mon_label_query_endpoints, it.joinToString("\n")) },
      )
    val links =
      listOf(txt(R.string.link_svc) to Ref("Service", ns, governing(kind)), txt(R.string.link_statefulset) to Ref("StatefulSet", ns, statefulSet(kind, name))) +
        ctx.claims.map { txt(R.string.link_claim) to Ref("PersistentVolumeClaim", ns, it) }
    return KindPage(
      stats,
      rows,
      txt(R.string.mon_list_selects).takeIf { ctx.selections.isNotEmpty() },
      ctx.selections.map(::selectionEntry),
      headline = txt(R.string.object_ready_of, available.coerceAtMost(want), want),
      problem = unwell?.let { c -> why(c)?.let(::raw) ?: txt(R.string.object_not_condition, c.at("type")?.text().orEmpty().lowercase()) },
      links = links,
      urls = urls,
    )
  }

  /** One kind a server selects: how many, opening them in Search where it can list them, else unfolding their names. */
  private fun selectionEntry(s: Selection): Entry {
    val items = s.items ?: return Entry(s.kind, txt(R.string.mon_selected_unread))
    val names = items.map { listOfNotNull(it.namespace, it.name).joinToString("/") }
    return Entry(
      s.kind,
      if (items.isEmpty()) txt(R.string.mon_none_selected) else plural(R.plurals.mon_selected_count, items.size, items.size),
      search = s.search?.takeIf { items.isNotEmpty() },
      more = if (s.search == null && names.isNotEmpty()) listOf(txt(R.string.mon_label_objects) to raw(names.joinToString("\n"))) else emptyList(),
    )
  }

  // Alertmanager configurations

  /** An AlertmanagerConfig or VMAlertmanagerConfig: where its route sends alerts, and its receivers by name and type, never their settings. */
  fun alertmanagerConfig(obj: JsonObject, vm: Boolean, now: Instant = Instant.now()): KindPage {
    val spec = obj.at("spec")
    val route = spec?.at("route")
    fun key(camel: String, snake: String) = if (vm) snake else camel
    val routed = mutableSetOf<String>()
    fun walk(r: JsonElement?) {
      r ?: return
      r.at("receiver")?.text()?.let { routed += it }
      r.list("routes").forEach(::walk)
    }
    walk(route)
    val timing =
      listOfNotNull(
        route?.at(key("groupWait", "group_wait"))?.text()?.let { txt(R.string.mon_group_wait, it) },
        route?.at(key("groupInterval", "group_interval"))?.text()?.let { txt(R.string.mon_group_interval, it) },
        route?.at(key("repeatInterval", "repeat_interval"))?.text()?.let { txt(R.string.mon_repeat, it) },
      )
    val subRoutes = route.list("routes")
    val rows =
      listOfNotNull(
        route?.at("receiver")?.text()?.let { row(R.string.mon_label_receiver, it) },
        route.list(key("groupBy", "group_by")).mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.mon_label_group_by, it.joinToString(", ")) },
        matchers(route).takeIf { it.isNotEmpty() }?.let { row(R.string.mon_label_matchers, it.joinToString(", ")) },
        timing.takeIf { it.isNotEmpty() }?.let { row(R.string.mon_label_timing, it.joined(" · ")) },
        subRoutes.takeIf { it.isNotEmpty() }?.let { routes ->
          row(R.string.mon_label_routes, routes.joinToString("\n") { r -> listOfNotNull(r.at("receiver")?.text(), matchers(r).joinToString(", ").ifEmpty { null }).joinToString(" · ") })
        },
        spec.list(key("inhibitRules", "inhibit_rules")).size.takeIf { it > 0 }?.let { row(R.string.mon_label_inhibit_rules, "$it") },
      )
    val receivers =
      spec.list("receivers").map { r ->
        val name = r.at("name")?.text().orEmpty()
        val suffix = if (vm) "_configs" else "Configs"
        val types = (r as? JsonObject).orEmpty().filter { (k, v) -> k.endsWith(suffix) && v is JsonArray && v.isNotEmpty() }.map { (k, v) -> k.removeSuffix(suffix) + ((v as JsonArray).size.takeIf { it > 1 }?.let { " ×$it" }.orEmpty()) }
        Entry(name, listOfNotNull(if (types.isEmpty()) txt(R.string.mon_receiver_drops) else raw(types.joinToString(", ")), txt(R.string.mon_not_routed).takeIf { name !in routed }).joined(" · "))
      }
    return KindPage(
      listOf(countStat(receivers.size, R.plurals.mon_stat_receivers), countStat(subRoutes.size, R.plurals.mon_stat_routes)),
      rows,
      txt(R.string.mon_list_receivers),
      receivers,
      headline = route?.at("receiver")?.text()?.let { txt(R.string.mon_routes_to, it) } ?: vmState(obj).first,
      problem = MonitoringRefusals.problem(obj, if (vm) "VMAlertmanagerConfig" else "AlertmanagerConfig", now),
    )
  }

  /** The matchers of a route: objects (`name`, `value`, `matchType`) or strings (`severity=critical`). */
  private fun matchers(route: JsonElement?): List<String> =
    route.list("matchers").mapNotNull { m ->
      m.text() ?: m.at("name")?.text()?.let { n -> n + (m.at("matchType")?.text() ?: if (m.at("regex")?.text() == "true") "=~" else "=") + m.at("value")?.text().orEmpty() }
    }

  // VMAuth and VMUser

  /** A VMAuth: where it listens, which VMUsers it takes, and whether it lets requests without credentials through. */
  fun vmAuth(obj: JsonObject, ctx: MonitoringContext): KindPage {
    val ns = obj.namespace()
    val name = obj.name()
    val spec = obj.at("spec")
    val ingress = spec?.at("ingress")
    val host = ingress?.at("host")?.text()
    val tls = ingress.list("tlsHosts").isNotEmpty() || ingress?.at("tlsSecretName")?.text() != null
    val url = host?.let { (if (tls) "https://" else "http://") + it }
    val version = spec?.at("image", "tag")?.text() ?: obj.at("status", "lastAppliedSpec", "image", "tag")?.text()
    val open = spec?.at("unauthorizedUserAccessSpec") ?: spec?.at("unauthorizedAccessConfig")
    val rows =
      listOfNotNull(
        host?.let { row(R.string.label_hostname, it) },
        version?.let { row(R.string.label_version, it) },
        spec?.at("port")?.text()?.let { row(R.string.label_port, it) },
        row(R.string.mon_label_without_credentials, if (open == null) txt(R.string.mon_refused) else txt(R.string.mon_let_through)),
      )
    val (state, failed) = vmState(obj)
    val users = ctx.selections.firstOrNull()?.items?.size
    return KindPage(
      listOfNotNull(users?.let { countStat(it, R.plurals.mon_stat_users, it == 0) }),
      rows,
      txt(R.string.mon_list_selects).takeIf { ctx.selections.isNotEmpty() },
      ctx.selections.map(::selectionEntry),
      headline = state,
      problem = failed,
      links =
        listOfNotNull(
          txt(R.string.link_deployment) to Ref("Deployment", ns, "vmauth-$name"),
          txt(R.string.link_svc) to Ref("Service", ns, "vmauth-$name"),
          ingress?.let { txt(R.string.mon_link_ingress) to Ref("Ingress", ns, "vmauth-$name") },
        ),
      urls = listOfNotNull(host?.let { raw(it) to url!! }).toMap(),
    )
  }

  /**
   * What a VMAuth selects of [users] (VMUser objects): with neither selector, all VMUsers when
   * `selectAllByDefault` is set and none otherwise; a selector left out takes everything when
   * the other one is set. [namespaces] are as for [selections].
   */
  fun vmAuthSelection(obj: JsonObject, users: List<JsonObject>?, namespaces: Map<String, Map<String, String>>?): Selection =
    vmSelection(obj, "VMUser", "userSelector", "userNamespaceSelector", users, namespaces)

  /**
   * What a VictoriaMetrics object selects of [candidates] (objects of [kind]) with the selector
   * [field] and the namespace selector [nsField] of its spec, as [vmAuthSelection] tells it.
   */
  private fun vmSelection(obj: JsonObject, kind: String, field: String, nsField: String, candidates: List<JsonObject>?, namespaces: Map<String, Map<String, String>>?): Selection {
    val spec = obj.at("spec")
    val selector = spec?.at(field)
    val nsSelector = spec?.at(nsField)
    val selectAll = spec?.at("selectAllByDefault")?.text() == "true"
    val items =
      when {
        selector == null && nsSelector == null && !selectAll -> emptyList()
        candidates == null || (nsSelector != null && namespaces == null) -> null
        else -> candidates.filter { c -> (nsSelector == null || Monitoring.matches(nsSelector, namespaces?.get(c.namespace()).orEmpty())) && Monitoring.matches(selector, c.labels()) }
      }
    val search = if (nsSelector == null) Monitoring.plainLabels(selector)?.let { labels -> (listOf("kind:" + kind.lowercase()) + labels.map { (k, v) -> "$k=$v" }).joinToString(" ", postfix = " ") } else null
    return Selection(kind, Monitoring.VM, items?.map { Ref(kind, it.namespace(), it.name(), Monitoring.VM) }, search)
  }

  /** What a VMAlertmanager selects of [configs] (VMAlertmanagerConfig objects), as [vmAuthSelection] tells it for a VMAuth. */
  fun vmAlertmanagerSelection(obj: JsonObject, configs: List<JsonObject>?, namespaces: Map<String, Map<String, String>>?): Selection =
    vmSelection(obj, "VMAlertmanagerConfig", "configSelector", "configNamespaceSelector", configs, namespaces)

  /** The label selector of a VMAlertmanager's pods and claims, as the VictoriaMetrics operator labels them. */
  fun vmAlertmanagerPods(obj: JsonObject): String = "app.kubernetes.io/name=vmalertmanager,app.kubernetes.io/instance=" + obj.name()

  /**
   * A VMAlertmanager: what the operator says of it, replicas, version, retention and storage, the
   * external URL in the browser, the VMAlertmanagerConfigs it takes; its pods are listed by the page.
   */
  fun vmAlertmanager(obj: JsonObject, ctx: MonitoringContext): KindPage {
    val ns = obj.namespace()
    val name = obj.name()
    val spec = obj.at("spec")
    val version = spec?.at("image", "tag")?.text() ?: obj.at("status", "lastAppliedSpec", "image", "tag")?.text() ?: ctx.runningVersion
    val retention = spec?.at("retention")?.text() ?: "120h"
    val claim = spec?.at("storage", "volumeClaimTemplate")
    val size = claim?.at("spec", "resources", "requests", "storage")?.text()
    val storage: Txt =
      when {
        size != null -> raw(listOfNotNull(size, claim.at("spec", "storageClassName")?.text()).joinToString(" · "))
        spec?.at("storage", "emptyDir") != null -> txt(R.string.mon_storage_empty_dir)
        else -> txt(R.string.mon_storage_none)
      }
    val external = spec?.at("externalURL")?.text()
    val stats =
      listOfNotNull(
        countStat(spec.int("replicaCount") ?: 1, R.plurals.stat_replicas),
        version?.let { stat(it, R.string.mon_stat_version) },
        stat(durationSaid(retention), R.string.stat_retention),
        stat(size?.let(::raw) ?: txt(R.string.mon_none), R.string.stat_storage),
      )
    val rows =
      listOfNotNull(
        row(R.string.label_storage, storage).takeIf { size == null || claim.at("spec", "storageClassName") != null },
        external?.let { row(R.string.mon_label_external_url, it) },
      )
    val (state, failed) = vmState(obj)
    return KindPage(
      stats,
      rows,
      txt(R.string.mon_list_selects).takeIf { ctx.selections.isNotEmpty() },
      ctx.selections.map(::selectionEntry),
      headline = state,
      problem = failed,
      links =
        listOf(txt(R.string.link_svc) to Ref("Service", ns, "vmalertmanager-$name"), txt(R.string.link_statefulset) to Ref("StatefulSet", ns, "vmalertmanager-$name")) +
          ctx.claims.map { txt(R.string.link_claim) to Ref("PersistentVolumeClaim", ns, it) },
      urls = listOfNotNull(external?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { raw(it) to it }).toMap(),
    )
  }

  /** A VMUser: its name, whether a password or a token is set and where it comes from (never what it is), and what it may reach. */
  fun vmUser(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val name = obj.name()
    val spec = obj.at("spec")
    val passwordRef = spec?.at("passwordRef")
    val tokenRef = spec?.at("tokenRef")
    val password: Txt =
      when {
        passwordRef?.at("name")?.text() != null -> txt(R.string.mon_secret_from, passwordRef.at("name")?.text().orEmpty(), passwordRef.at("key")?.text().orEmpty())
        spec?.at("password")?.text()?.isNotEmpty() == true -> txt(R.string.mon_secret_inline)
        spec?.at("generatePassword")?.text() == "true" -> txt(R.string.mon_secret_generated, "vmuser-$name")
        else -> txt(R.string.mon_none)
      }
    val token: Txt? =
      when {
        tokenRef?.at("name")?.text() != null -> txt(R.string.mon_secret_from, tokenRef.at("name")?.text().orEmpty(), tokenRef.at("key")?.text().orEmpty())
        spec?.at("bearerToken")?.text()?.isNotEmpty() == true -> txt(R.string.mon_secret_inline)
        else -> null
      }
    val targets =
      spec.list("targetRefs").map { t ->
        val paths = t.list("paths").mapNotNull { it.text() }
        val detail = paths.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString(", ")) } ?: txt(R.string.mon_every_path)
        val crd = t.at("crd")
        if (crd != null) {
          val kind = crd.at("kind")?.text().orEmpty()
          val target = crd.at("name")?.text().orEmpty()
          Entry("$kind/$target", detail, target = Ref(kind, crd.at("namespace")?.text() ?: ns, target, Monitoring.VM))
        } else {
          Entry(Logins.hidden(t.at("static", "url")?.text() ?: t.list("static", "urls").mapNotNull { it.text() }.joinToString(", ")), detail)
        }
      }
    return KindPage(
      emptyList(),
      listOfNotNull(row(R.string.mon_label_username, spec?.at("username")?.text() ?: name), row(R.string.mon_label_password, password), token?.let { row(R.string.mon_label_token, it) }),
      txt(R.string.mon_list_reaches),
      targets,
      headline = vmState(obj).first,
      problem = MonitoringRefusals.problem(obj, "VMUser", now),
      links =
        listOfNotNull(
          passwordRef?.at("name")?.text()?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) },
          tokenRef?.at("name")?.text()?.takeIf { it != passwordRef?.at("name")?.text() }?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) },
          txt(R.string.mon_link_credentials) to Ref("Secret", ns, "vmuser-$name"),
        ),
    )
  }

  /** What the VictoriaMetrics operator says of an object it applied: its state for a headline, and why it failed. */
  private fun vmState(obj: JsonObject): Pair<Txt?, Txt?> {
    val state = obj.at("status", "updateStatus")?.text() ?: obj.at("status", "status")?.text() ?: return null to null
    val failed = state == "failed"
    return raw(state.replaceFirstChar { it.uppercase() }) to (if (failed) (obj.at("status", "reason")?.text()?.let(::raw) ?: txt(R.string.intg_operator_failed)) else null)
  }

  private fun why(condition: JsonElement?): String? = listOfNotNull(condition?.at("reason")?.text(), condition?.at("message")?.text()).filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { null }

  private fun JsonObject.isEmptySelector(): Boolean = (this["matchLabels"] as? JsonObject).isNullOrEmpty() && (this["matchExpressions"] as? JsonArray).isNullOrEmpty()

  private fun JsonObject.namespace(): String? = at("metadata", "namespace")?.text()

  private fun JsonObject.name(): String = at("metadata", "name")?.text().orEmpty()

  private fun JsonObject.labels(): Map<String, String> = (at("metadata", "labels") as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull.orEmpty() }

  private fun JsonElement?.int(key: String): Int? = this?.at(key)?.text()?.toIntOrNull()
}
