package casa.nerds.lookout.integrations

/** The alerts of one name, the most severe and then the oldest first. */
data class AlertGroup(val name: String, val alerts: List<AmAlert>) {
  /** How many alerts carry each severity, the most severe first. */
  val severities: List<Pair<String, Int>> = alerts.groupingBy { AlertGroups.severityOf(it) }.eachCount().toList().sortedBy { AlertGroups.rank(it.first) }

  val worst: String
    get() = severities.first().first
}

/** What Alertmanager does with an active alert: it notifies for it, or a silence or another alert holds it back. */
enum class AlertState {
  FIRING,
  SILENCED,

  /** Held back by an alert that fires, and by no silence. */
  INHIBITED,

  /** Of severity `none`: fires at all times by design, and asks for nobody ([AmAlert.counted]). */
  BY_DESIGN,

  /** About another cluster that sends to the same Alertmanager, whatever is done with it ([AmAlert.elsewhere]). */
  ELSEWHERE,

  /** Over, as the metrics store remembers it ([EndedAlerts]). */
  ENDED,
}

/** The alert list as the Alerts screen shows it: filtered, then grouped by name. */
object AlertGroups {

  /** A silenced alert counts as silenced even when another alert inhibits it too: its silences are what can be acted on. */
  fun stateOf(alert: AmAlert): AlertState =
    when {
      alert.ended != null -> AlertState.ENDED
      alert.elsewhere != null -> AlertState.ELSEWHERE
      alert.silenced -> AlertState.SILENCED
      alert.inhibited -> AlertState.INHIBITED
      !alert.counted -> AlertState.BY_DESIGN
      else -> AlertState.FIRING
    }

  /** How many of [alerts] are in each state. */
  fun counts(alerts: List<AmAlert>): Map<AlertState, Int> = alerts.groupingBy(::stateOf).eachCount()

  /** The alerts of [alerts] that inhibit [alert], as Alertmanager names them by fingerprint; those it no longer lists are left out. */
  fun inhibitors(alert: AmAlert, alerts: List<AmAlert>): List<AmAlert> = alert.status.inhibitedBy.mapNotNull { id -> alerts.firstOrNull { it.fingerprint == id } }

  /** What an alert without a `severity` label is filed under. */
  const val NO_SEVERITY = "none"

  fun severityOf(alert: AmAlert): String = alert.severity?.takeIf { it.isNotBlank() } ?: NO_SEVERITY

  /** The usual severities in the order they matter; any other comes after them, before none. */
  fun rank(severity: String): Int =
    when (severity) {
      "critical", "page" -> 0
      "error" -> 1
      "warning" -> 2
      "info" -> 3
      NO_SEVERITY -> 5
      else -> 4
    }

  /** The severities [alerts] carry, the most severe first. */
  fun severities(alerts: List<AmAlert>): List<String> = alerts.map(::severityOf).distinct().sortedWith(compareBy<String> { rank(it) }.thenBy { it })

  /** The alerts in [state] of [severities] (of any when empty). */
  fun filter(alerts: List<AmAlert>, state: AlertState, severities: Set<String>): List<AmAlert> =
    alerts.filter { stateOf(it) == state && (severities.isEmpty() || severityOf(it) in severities) }

  /** [alerts] by name: the groups with the most severe alert first, then the last to end, then by name. */
  fun group(alerts: List<AmAlert>): List<AlertGroup> =
    alerts
      .groupBy { it.name }
      .map { (name, of) -> AlertGroup(name, of.sortedWith(compareBy<AmAlert> { rank(severityOf(it)) }.thenByDescending { it.ended?.at }.thenBy { it.startsAt.orEmpty() }.thenBy { it.fingerprint })) }
      .sortedWith(compareBy<AlertGroup> { rank(it.worst) }.thenByDescending { g -> g.alerts.mapNotNull { it.ended?.at }.maxOrNull() }.thenBy { it.name })
}
