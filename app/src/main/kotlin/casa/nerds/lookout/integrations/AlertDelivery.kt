package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import java.io.IOException
import java.time.Duration
import java.time.Instant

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

  /** [check] with the Alertmanager in use in [inUse]; null when there is none. */
  suspend fun check(kube: KubeClient, inUse: ClusterFound, fired: List<EngineFires>): AttentionItem.AlertRules? = inUse.active(IntegrationKind.ALERTMANAGER)?.let { check(kube, it, fired) }

  /** Asks [am] for its alerts to see whether what [fired] tells arrived. A read that is refused or fails on the way tells nothing. */
  suspend fun check(kube: KubeClient, am: Integration, fired: List<EngineFires>): AttentionItem.AlertRules? =
    try {
      lost(fired, Integrations.alerts(kube, am))
    } catch (e: KubeApiException) {
      // The proxy answers 502 to 504 when nothing behind the service takes the call.
      if (e.code in 502..504) AttentionItem.AlertRules(am.kind.title, 0, 0, e.message.orEmpty(), lost = fired.sumOf { it.alerts.size }) else null
    } catch (_: IOException) {
      null
    }
}
