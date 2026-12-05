package casa.nerds.lookout.integrations

/** The alerts of one name, the most severe and then the oldest first. */
data class AlertGroup(val name: String, val alerts: List<AmAlert>) {
  /** How many alerts carry each severity, the most severe first. */
  val severities: List<Pair<String, Int>> = alerts.groupingBy { AlertGroups.severityOf(it) }.eachCount().toList().sortedBy { AlertGroups.rank(it.first) }

  val worst: String
    get() = severities.first().first
}

/** The alert list as the Alerts screen shows it: filtered, then grouped by name. */
object AlertGroups {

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

  /** The firing alerts, or the [silenced] ones, of [severities] (of any when empty). */
  fun filter(alerts: List<AmAlert>, silenced: Boolean, severities: Set<String>): List<AmAlert> =
    alerts.filter { it.silenced == silenced && (severities.isEmpty() || severityOf(it) in severities) }

  /** [alerts] by name: the groups with the most severe alert first, then by name. */
  fun group(alerts: List<AmAlert>): List<AlertGroup> =
    alerts
      .groupBy { it.name }
      .map { (name, of) -> AlertGroup(name, of.sortedWith(compareBy<AmAlert> { rank(severityOf(it)) }.thenBy { it.startsAt.orEmpty() }.thenBy { it.fingerprint })) }
      .sortedWith(compareBy<AlertGroup> { rank(it.worst) }.thenBy { it.name })
}
