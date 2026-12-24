package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** The pages of what the VictoriaMetrics and Prometheus operators run (VMSingle, VMCluster, VMAgent, VMAlert) and of their rules, each read from one object's JSON. */
object MetricsPages {
  /** A VMSingle, VMCluster, VMAgent or VMAlert: what the operator says of it, and its main settings. */
  fun metricsComponent(obj: JsonObject, kind: String): KindPage {
    val ns = obj.namespace()
    val name = obj.at("metadata", "name")?.text().orEmpty()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val state = listOf("updateStatus", "clusterStatus", "singleStatus").firstNotNullOfOrNull { status?.at(it)?.text() }
    val failed = state == "failed"
    val stats = mutableListOf<Stat>()
    val rows = mutableListOf<Pair<Txt, Txt>>()
    val links = mutableListOf<Pair<Txt, Ref>>()
    var listTitle: Txt? = null
    var entries = emptyList<Entry>()
    state?.let { stats += stat(operatorState(it), R.string.stat_status, failed) }
    spec?.at("image", "tag")?.text()?.let { rows += row(R.string.label_version, it) }
    // The operator names workloads "vmsingle-<name>", "vmselect-<name>" and so on, or with
    // spec.useLegacyNaming "<name>" and "<name>-vmselect".
    val legacy = spec?.at("useLegacyNaming")?.text() == "true"
    fun own(prefix: String) = if (legacy) name else "$prefix-$name"
    fun part(component: String) = if (legacy) "$name-$component" else "$component-$name"
    when (kind) {
      "VMSingle" -> {
        spec?.at("retentionPeriod")?.text()?.let { stats += stat(it, R.string.stat_retention) }
        val storage = spec?.at("storage")
        storage?.at("resources", "requests", "storage")?.text()?.let { size ->
          stats += stat(size, R.string.stat_storage)
          rows += row(R.string.label_storage, listOfNotNull(size, storage.at("storageClassName")?.text()).joinToString(" · "))
        }
        links += txt(R.string.link_deployment) to Ref("Deployment", ns, own("vmsingle"))
        links += txt(R.string.link_svc) to Ref("Service", ns, own("vmsingle"))
      }
      "VMCluster" -> {
        spec?.at("retentionPeriod")?.text()?.let { stats += stat(it, R.string.stat_retention) }
        spec?.at("replicationFactor")?.text()?.let { stats += stat(it, R.string.stat_replication_factor) }
        listTitle = txt(R.string.list_components)
        entries =
          listOf("vmstorage" to "StatefulSet", "vmselect" to "StatefulSet", "vminsert" to "Deployment").mapNotNull { (component, workload) ->
            val c = spec?.at(component) ?: return@mapNotNull null
            val replicas = c.int("replicaCount") ?: 1
            val size = c.at("storage", "volumeClaimTemplate", "spec", "resources", "requests", "storage")?.text()
            Entry(component, listOfNotNull(plural(R.plurals.intg_replicas, replicas, replicas), c.at("image", "tag")?.text()?.let(::raw), size?.let(::raw)).joined(" · "), target = Ref(workload, ns, part(component)))
          }
      }
      "VMAgent" -> {
        val shards = spec.int("shardCount")
        stats += countStat(spec.int("replicaCount") ?: 1, if (shards != null) R.plurals.stat_replicas_per_shard else R.plurals.stat_replicas)
        val targets = spec.list("remoteWrite").mapNotNull { it.at("url")?.text() }
        stats += countStat(targets.size, R.plurals.stat_remote_writes, targets.isEmpty())
        shards?.let { rows += row(R.string.label_shards, "$it") }
        spec?.at("scrapeInterval")?.text()?.let { rows += row(R.string.label_scrape_interval, it) }
        (spec?.at("externalLabels") as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { l -> rows += row(R.string.label_external_labels, l.entries.joinToString(", ") { (k, v) -> "$k=${v.text().orEmpty()}" }) }
        listTitle = txt(R.string.label_remote_write)
        entries = targets.map { Entry(it) }
        // Shards each get a workload of their own, named after their number.
        if (shards == null) {
          val workload = if (spec?.at("statefulMode")?.text() == "true") "StatefulSet" else if (spec?.at("daemonSetMode")?.text() == "true") "DaemonSet" else "Deployment"
          links += raw(workload.lowercase()) to Ref(workload, ns, own("vmagent"))
        }
      }
      "VMAlert" -> {
        stats += countStat(spec.int("replicaCount") ?: 1, R.plurals.stat_replicas)
        spec?.at("evaluationInterval")?.text()?.let { stats += stat(it, R.string.stat_evaluation) }
        spec?.at("datasource", "url")?.text()?.let { rows += row(R.string.label_datasource, it) }
        (listOfNotNull(spec?.at("notifier", "url")?.text()) + spec.list("notifiers").mapNotNull { it.at("url")?.text() }).takeIf { it.isNotEmpty() }?.let { rows += row(R.string.label_notifiers, it.joinToString("\n")) }
        spec?.at("remoteWrite", "url")?.text()?.let { rows += row(R.string.label_remote_write, it) }
        spec?.at("remoteRead", "url")?.text()?.let { rows += row(R.string.label_remote_read, it) }
        links += txt(R.string.link_deployment) to Ref("Deployment", ns, own("vmalert"))
      }
    }
    return KindPage(
      stats,
      rows,
      listTitle,
      entries,
      headline = raw(state?.replaceFirstChar { it.uppercase() } ?: kind),
      problem = if (failed) status?.at("reason")?.text()?.let(::raw) ?: txt(R.string.intg_operator_failed) else null,
      links = links,
    )
  }

  /** A VMRule or PrometheusRule: its groups, each unfolding to its alerting and recording rules. */
  fun rules(obj: JsonObject): KindPage {
    var alerts = 0
    var records = 0
    val entries =
      obj.list("spec", "groups").map { g ->
        val rules = g.list("rules")
        val alerting = rules.count { it.at("alert") != null }
        alerts += alerting
        records += rules.size - alerting
        val lines =
          rules.map { r ->
            r.at("alert")?.text()?.let { a -> listOfNotNull(raw(a), r.at("labels", "severity")?.text()?.let(::raw), r.at("for")?.text()?.let { txt(R.string.intg_rule_for, it) }).joined(" · ") }
              ?: txt(R.string.intg_rule_record, r.at("record")?.text().orEmpty())
          }
        Entry(
          g.at("name")?.text().orEmpty(),
          listOfNotNull(count(alerting, R.plurals.intg_alerts), count(rules.size - alerting, R.plurals.intg_records), g.at("interval")?.text()?.let { txt(R.string.intg_every, it) }).joined(" · "),
          lines = lines.takeIf { it.isNotEmpty() }?.joined("\n"),
        )
      }
    val state = obj.at("status", "updateStatus")?.text()
    val failed = state == "failed"
    return KindPage(
      listOfNotNull(state?.let { stat(operatorState(it), R.string.stat_status, failed) }, countStat(entries.size, R.plurals.stat_groups), countStat(alerts, R.plurals.stat_alerts), countStat(records, R.plurals.stat_records)),
      listTitle = txt(R.string.list_groups),
      entries = entries,
      headline = (count(alerts + records, R.plurals.intg_rules) ?: txt(R.string.intg_no_rule)).let { rules -> count(entries.size, R.plurals.intg_groups)?.let { txt(R.string.intg_rules_in_groups, rules, it) } ?: rules },
      problem = if (failed) obj.at("status", "reason")?.text()?.let(::raw) ?: txt(R.string.intg_operator_failed) else null,
    )
  }

  /** "3 alerts", "1 record"; null for none. */
  private fun count(n: Int, @androidx.annotation.PluralsRes noun: Int): Txt? = if (n == 0) null else plural(noun, n, n)

  /** What an operator says of an object it applied, "operational" shortened to fit a tile. */
  private fun operatorState(state: String): Txt = if (state == "operational") txt(R.string.word_ok) else raw(state)
}
