package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EndpointSlices
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import java.io.IOException
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/** The [alerts] a rule [engine] fires, that Alertmanager should list. */
data class EngineFires(val engine: String, val alerts: List<Fired>) {
  /** An alert of the rule [name], with its [labels]. */
  data class Fired(val name: String, val labels: Map<String, String>)
}

/**
 * Whether the alerts that the rule engines fire reach Alertmanager. When the way between them is
 * cut, Alertmanager lists nothing and sends nothing, as on a cluster where all is well.
 */
object AlertDelivery {

  /** What an alert takes at most to be known there, once it fires: its engine sends it again at each evaluation. */
  private val GRACE: Duration = Duration.ofMinutes(10)

  /** What [engine] fires at [now] in [groups], for long enough to have arrived. The ruler of Mimir tells nothing: it may send to the Alertmanager of Mimir itself. */
  fun firing(engine: IntegrationKind, groups: List<RuleGroup>, now: Instant): EngineFires {
    val rules = if (engine == IntegrationKind.MIMIR) emptyList() else groups.flatMap { it.rules }
    return EngineFires(engine.title, rules.flatMap { rule -> rule.alerts.filter { it.state == "firing" && firedBy(rule, it)?.isBefore(now.minus(GRACE)) == true }.map { EngineFires.Fired(rule.name, it.labels) } })
  }

  /** When [alert] of [rule] began to fire: it was held for the time its rule waits ("for"). */
  private fun firedBy(rule: RuleState, alert: RuleAlert): Instant? = runCatching { Instant.parse(alert.activeAt).plusSeconds(rule.duration.toLong()) }.getOrNull()

  /** The item for what [fired] tells when Alertmanager lists none of it among [listed]; null when one of them arrived, or when none fires. */
  fun lost(fired: List<EngineFires>, listed: List<AmAlert>): AttentionItem.AlertRules? {
    val senders = fired.filter { it.alerts.isNotEmpty() }
    val byName = listed.groupBy { it.name }
    if (senders.isEmpty() || senders.any { of -> of.alerts.any { alert -> byName[alert.name].orEmpty().any { arrived(alert, it) } } }) return null
    return AttentionItem.AlertRules(senders.map { it.engine }.distinct().joinToString(), 0, 0, null, lost = senders.sumOf { it.alerts.size })
  }

  /** Whether [listed] may be [fired]: the same alert of another cluster is not, unless the rule names that cluster itself. */
  private fun arrived(fired: EngineFires.Fired, listed: AmAlert): Boolean = listed.elsewhere == null || listed.elsewhere in fired.labels.values

  /** The [item] of alerts that do not arrive. Not [sure] of one read alone: Alertmanager gives no answer either for the time its pod moves to another machine. */
  data class Unsent(val item: AttentionItem.AlertRules, val sure: Boolean)

  /** Keeps what is not [Unsent.sure] back until a read [MOVE] later finds it too. */
  class Doubts {
    private var since: Instant? = null

    fun told(found: Unsent?, now: Instant): AttentionItem.AlertRules? {
      if (found == null || found.sure) {
        since = null
        return found?.item
      }
      val first = since ?: now.also { since = it }
      return found.item.takeIf { !first.isAfter(now.minus(MOVE)) }
    }
  }

  /** Where the `alerting` part of the configuration of a Prometheus, which it writes itself, says where to look. */
  private val ALERTMANAGERS = Regex("(?m)^ +alertmanagers:")

  /** What the pod of Alertmanager takes at most to run on another machine. */
  private val MOVE: Duration = Duration.ofMinutes(2)

  /** [check] with the Alertmanager in use in [inUse]; null when there is none. */
  suspend fun check(kube: KubeClient, inUse: ClusterFound, fired: Map<Integration, EngineFires>, now: Instant): Unsent? = inUse.active(IntegrationKind.ALERTMANAGER)?.let { check(kube, it, fired, now) }

  /**
   * Asks [am] for its alerts to see whether what the engines of [fired] tell arrived. When none did, only an engine that sends
   * to [am], or a Prometheus that finds none where it was told to look, tells of a cut; each replica is asked, as they do not share their alerts, and
   * one that started less than [GRACE] ago may not know them yet. A read that is refused or fails on the way tells nothing.
   */
  suspend fun check(kube: KubeClient, am: Integration, fired: Map<Integration, EngineFires>, now: Instant): Unsent? =
    try {
      cut(kube, am, fired.filterValues { it.alerts.isNotEmpty() }, now)
    } catch (_: IOException) {
      null
    } catch (_: SerializationException) {
      // A sign-in page in front of it, say.
      null
    }

  private suspend fun cut(kube: KubeClient, am: Integration, fired: Map<Integration, EngineFires>, now: Instant): Unsent? {
    if (fired.isEmpty()) return null
    val service = am.service ?: return null
    var silent: KubeApiException? = null
    val listed =
      try {
        Integrations.alerts(kube, am)
      } catch (e: KubeApiException) {
        // The proxy answers 502 to 504 when nothing behind the service takes the call.
        if (e.code !in 502..504) throw e
        silent = e
        emptyList()
      }
    if (silent == null && lost(fired.values.toList(), listed) == null) return null
    val behind = behind(kube, service)
    val senders = fired.filterKeys { sendsTo(kube, it, service, behind) }.values.toList()
    val down = silent
    if (down != null) {
      return senders.takeIf { it.isNotEmpty() }?.let { Unsent(AttentionItem.AlertRules(am.kind.title, 0, 0, down.message.orEmpty(), lost = it.sumOf { of -> of.alerts.size }, down = true), sure = false) }
    }
    val replicas = behind.pods.takeIf { it.size > 1 }?.map { service.podPath(it, behind.port ?: service.port, am.pathPrefix) }
    if ((replicas ?: listOf(service.proxyPath(am.pathPrefix))).any { startedAt(kube, it)?.isBefore(now.minus(GRACE)) != true }) return null
    return lost(senders, replicas?.flatMap { Integrations.alerts(kube, am, it) } ?: listed)?.let { Unsent(it, sure = true) }
  }

  private suspend fun startedAt(kube: KubeClient, base: String): Instant? = kube.raw("$base/api/v2/status").text("uptime")?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

  /** The ready [pods] behind a Service, every address behind it, and the [port] its alerts are asked at there. */
  private data class Behind(val pods: List<String>, val addresses: Set<String>, val port: Int?)

  private suspend fun behind(kube: KubeClient, service: ServiceRef): Behind {
    val slices = kube.raw(EndpointSlices.listPath("v1", service.namespace, service.name)).list("items")
    val points = slices.flatMap { it.list("endpoints") }
    val ports = slices.flatMap { it.list("ports") }
    // The others are those its replicas talk to each other at.
    val port = ports.firstOrNull { it.text("port") == "${service.port}" } ?: ports.firstOrNull { p -> p.text("name").orEmpty().let { "http" in it || "web" in it } } ?: ports.firstOrNull()
    return Behind(points.filter(ObjectFacts::ready).mapNotNull { it.text("targetRef", "name") }.distinct(), points.flatMap { it.list("addresses") }.mapNotNull { it.text() }.toSet(), port.text("port")?.toIntOrNull())
  }

  /** Whether [engine] sends its alerts to [am], as it tells itself. One that sends nowhere was told to (`-notifier.blackhole` of a vmalert, no Alertmanager in the configuration of a Prometheus), or is a Prometheus that found nothing where it was told to look. */
  private suspend fun sendsTo(kube: KubeClient, engine: Integration, am: ServiceRef, behind: Behind): Boolean {
    val at = engine.service ?: return false
    val prometheus = engine.kind == IntegrationKind.PROMETHEUS
    val reply =
      try {
        kube.get(at.proxyPath(engine.pathPrefix + if (prometheus) "/api/v1/alertmanagers" else "/api/v1/notifiers"), JsonObject.serializer(), engine.headers)
      } catch (_: KubeApiException) {
        // An older vmalert does not tell.
        return false
      }
    val targets = if (prometheus) reply.list("data", "activeAlertmanagers").mapNotNull { it.text("url") } else reply.list("data", "notifiers").flatMap { it.list("targets") }.mapNotNull { it.text("address") }
    if (targets.isEmpty()) return prometheus && kube.get(at.proxyPath(engine.pathPrefix + "/api/v1/status/config"), JsonObject.serializer(), engine.headers).text("data", "yaml")?.contains(ALERTMANAGERS) == true
    return targets.any { leadsTo(kube, it, at.namespace, am, behind) }
  }

  /** Whether the URL [target], as a pod of the namespace [from] reads it, leads to [am]: by the name of the Service, by the name or the address of a pod [behind] it, or by another Service of the same pods. */
  private suspend fun leadsTo(kube: KubeClient, target: String, from: String, am: ServiceRef, behind: Behind): Boolean {
    val host = runCatching { URI(target).host }.getOrNull()?.trim('[', ']')?.trimEnd('.')?.takeIf { it.isNotEmpty() } ?: return false
    if (host in behind.addresses) return true
    if (':' in host || host.all { it.isDigit() || it == '.' }) return false
    val names = host.split('.')
    fun named(i: Int) = names.getOrNull(i) == am.name && (names.getOrNull(i + 1) ?: from) == am.namespace
    if (named(0) || named(1) || names[0] in behind.pods) return true
    return behind(kube, ServiceRef(names.getOrNull(1) ?: from, names[0], am.port)).addresses.any { it in behind.addresses }
  }
}
