package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Why a server does without an object: its operator's error [why], for the server [by] (null: for all of them). [everywhere] when no server has it. */
data class MonitoringRefusal(val why: Txt, val by: String?, val everywhere: Boolean)

/**
 * The rules, scrapes and alert routes that a monitoring operator leaves out of what it gives its
 * servers, as they are wrong: the object stays in the cluster as if it worked, and only its status
 * tells that no alert of it can fire. As the Prometheus operator v0.96 and the VictoriaMetrics
 * operator v0.76 write it.
 */
object MonitoringRefusals {
  /** The kinds besides the scrapes that a server runs from, by group. */
  val KINDS: Map<String, List<String>> = mapOf(Monitoring.PROMETHEUS to listOf("PrometheusRule", "AlertmanagerConfig"), Monitoring.VM to listOf("VMRule", "VMAlertmanagerConfig"))

  /** The end of the type of a condition of the VictoriaMetrics operator, after `<name>.<namespace>.<kind>` of the server. */
  private const val APPLIED = ".victoriametrics.com/Applied"

  /** The servers of the Prometheus operator, by the plural its bindings name them by. */
  private val SERVERS = mapOf("prometheuses" to "Prometheus", "prometheusagents" to "Prometheus agent", "thanosrulers" to "ThanosRuler", "alertmanagers" to "Alertmanager")

  /** What refused [obj]; null when each server that picks it took it, and while the operator has yet to read its last change. */
  fun of(obj: JsonObject): MonitoringRefusal? {
    val answers = (bindings(obj) + conditions(obj)).filter { (_, c) -> current(obj, c) }
    val refused = answers.filter { (_, c) -> c.at("status")?.text() == "False" }
    refused.firstOrNull()?.let { (by, c) -> return MonitoringRefusal(raw(c.at("message")?.text()?.trim().orEmpty()), by, everywhere = refused.size == answers.size) }
    if (obj.at("status", "updateStatus")?.text() != "failed") return null
    return MonitoringRefusal(obj.at("status", "reason")?.text()?.trim()?.ifEmpty { null }?.let(::raw) ?: txt(R.string.intg_operator_failed), null, everywhere = true)
  }

  /** [refusal] of an object of [kind] in words: what it stops, when no server has the object, then who refused it and why. */
  fun said(refusal: MonitoringRefusal, kind: String): Txt {
    val stops =
      when (kind) {
        "PrometheusRule", "VMRule" -> R.string.mon_refused_rules
        "AlertmanagerConfig", "VMAlertmanagerConfig" -> R.string.mon_refused_routes
        "VMUser" -> R.string.mon_refused_user
        else -> R.string.mon_refused_scrape
      }
    return listOfNotNull(txt(stops).takeIf { refusal.everywhere }, refusal.by?.let { txt(R.string.mon_refused_by, it, refusal.why) } ?: refusal.why).joined(". ")
  }

  /** The problem of the page of [obj], of [kind]; null when nothing refused it. */
  fun problem(obj: JsonObject, kind: String): Txt? = of(obj)?.let { said(it, kind) }

  /** What each server of the Prometheus operator that picks [obj] answered, with its name. */
  private fun bindings(obj: JsonObject): List<Pair<String, JsonElement>> =
    obj.list("status", "bindings").mapNotNull { b ->
      val accepted = b.list("conditions").firstOrNull { it.at("type")?.text() == "Accepted" } ?: return@mapNotNull null
      "${SERVERS[b.at("resource")?.text()] ?: b.at("resource")?.text().orEmpty()} ${b.at("name")?.text().orEmpty()}" to accepted
    }

  /** What each server of the VictoriaMetrics operator that picks [obj] answered, with its name. */
  private fun conditions(obj: JsonObject): List<Pair<String, JsonElement>> =
    obj.list("status", "conditions").mapNotNull { c ->
      val server = c.at("type")?.text()?.takeIf { it.endsWith(APPLIED) }?.removeSuffix(APPLIED) ?: return@mapNotNull null
      "${server.substringAfterLast('.')} ${server.substringBeforeLast('.').substringBeforeLast('.')}" to c
    }

  /** Whether [answer] is to [obj] as it is now, not to what it was before its last change. */
  private fun current(obj: JsonObject, answer: JsonElement): Boolean {
    val seen = answer.at("observedGeneration")?.text()?.toLongOrNull() ?: return true
    return seen >= (obj.at("metadata", "generation")?.text()?.toLongOrNull() ?: return true)
  }
}
