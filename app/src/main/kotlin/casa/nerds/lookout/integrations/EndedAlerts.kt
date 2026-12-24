package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** How an alert ended: [at] that moment, having fired for [fired] in all; [before] says that it fired already when the day looked at began. */
data class AlertEnd(val at: Instant, val fired: Duration, val before: Boolean)

/**
 * The alerts that fired within the last day and are over. Alertmanager lists an alert only while
 * it fires; the metrics store keeps the series `ALERTS`, which Prometheus and vmalert write of
 * each alert as long as it does: its labels, and none of its text.
 */
object EndedAlerts {
  internal const val EDGE = "lookout_edge"
  internal const val FROM = "from"
  internal const val TO = "to"
  internal const val MINUTES = "minutes"

  /** The labels of the series that are not of the alert: what it is, and which of several Prometheus wrote it. */
  private val ABOUT_SERIES = setOf("__name__", "alertstate", EDGE, "prometheus_replica", "__replica__")

  private const val FINGERPRINT = "ended-"
  private val DAY: Duration = Duration.ofDays(1)

  /** How long after its last point a series may still go on: the store answers it for 5 minutes more. */
  private val SETTLED: Duration = Duration.ofMinutes(6)

  /** An alert whose first point is this close to the start of the day looked at was there before. */
  private val START: Duration = Duration.ofMinutes(2)
  private val LOOK: Duration = Duration.ofMinutes(5)

  /** The first and the last time each alert fired within a day, and how many minutes of it, told apart by [EDGE]. */
  val QUERY: String =
    "ALERTS{alertstate=\"firing\"}".let { firing ->
      listOf(FROM to "min_over_time(timestamp($firing)[24h:1m])", TO to "max_over_time(timestamp($firing)[24h:1m])", MINUTES to "count_over_time($firing[24h:1m])")
        .joinToString(" or ") { (edge, asked) -> "label_replace($asked, \"$EDGE\", \"$edge\", \"\", \"\")" }
    }

  suspend fun read(prom: Prom): List<AmAlert> {
    val now = Instant.now()
    return of(prom.range(QUERY, LOOK, points = 1, endAt = now), now)
  }

  /** The alerts of [series], the answer to [QUERY] as of [now], that no longer fire, the last to end first. */
  fun of(series: List<Series>, now: Instant): List<AmAlert> =
    series
      .groupBy { s -> s.labels.filterKeys { it !in ABOUT_SERIES } }
      .mapNotNull { (labels, edges) ->
        fun edge(name: String) = edges.filter { it.labels[EDGE] == name }.mapNotNull { s -> s.points.lastOrNull()?.value?.takeIf(Double::isFinite)?.toLong() }
        val from = Instant.ofEpochSecond(edge(FROM).minOrNull() ?: return@mapNotNull null)
        val to = Instant.ofEpochSecond(edge(TO).maxOrNull() ?: return@mapNotNull null)
        if (to.isAfter(now.minus(SETTLED))) return@mapNotNull null
        val length = Duration.between(from, to)
        val fired = edge(MINUTES).maxOrNull()?.let(Duration::ofMinutes)?.coerceAtMost(length) ?: length
        AmAlert(labels, startsAt = from.toString(), fingerprint = FINGERPRINT + UUID.nameUUIDFromBytes(labels.toSortedMap().toString().toByteArray()), ended = AlertEnd(to, fired, before = !from.isAfter(now.minus(DAY).plus(START))))
      }
      .sortedByDescending { it.ended?.at }

  /** Whether [fingerprint] is one given here, to an alert that is over. */
  fun isOne(fingerprint: String): Boolean = fingerprint.startsWith(FINGERPRINT)

  /**
   * Those of [ended] that are over for good: none of [active], what Alertmanager lists of this
   * cluster, is the same alert. It may know it by fewer labels, or by more. Those that fire by
   * design are left out. So are those whose series stopped with the one of an alert that always
   * fires (Watchdog): the rules were not evaluated then, which tells nothing of the alerts.
   */
  fun over(ended: List<AmAlert>, active: List<AmAlert>): List<AmAlert> {
    val here = active.filter { it.elsewhere == null }
    val stops = ended.filter { it.severity == AlertGroups.NO_SEVERITY && it.labels["namespace"] == null }.mapNotNull { it.ended?.at }
    return ended.filter { e ->
      e.severity != AlertGroups.NO_SEVERITY &&
        stops.none { stop -> e.ended != null && Duration.between(stop, e.ended.at).abs() <= LOOK } &&
        here.none { a -> a.name == e.name && a.labels.all { (k, v) -> (e.labels[k] ?: v) == v } }
    }
  }

  /** When [alert] fired, and for how long: "03:12–03:40 · 28 min"; null for one that is not over. */
  fun span(alert: AmAlert, now: Instant, zone: ZoneId = ZoneId.systemDefault()): Txt? {
    val end = alert.ended ?: return null
    val from = Instant.parse(alert.startsAt ?: return null)
    val length = Duration.between(from, end.at)
    // It stopped and came back on the way: the whole length would say too much.
    val gaps = end.fired < length.multipliedBy(4).dividedBy(5) && length > LOOK
    return listOf(
        if (end.before) txt(R.string.alert_ended_until, WindowLabel.at(end.at, zone, now)) else raw(WindowLabel.between(from, end.at, zone, now)),
        if (gaps) txt(R.string.alert_ended_in_all, ObjectFacts.age(end.fired)) else raw((if (end.before) "> " else "") + ObjectFacts.age(length)),
      )
      .joined(" · ")
  }

  /** What tells [alert] from those of its [group] about the same object: up to three labels that differ, "device=sda". */
  fun apart(alert: AmAlert, group: AlertGroup): String? {
    val same = group.alerts.filter { it.target == alert.target && it.targetNamespace == alert.targetNamespace }
    return alert.labels.filter { (k, v) -> same.any { it.labels[k] != v } }.toSortedMap().entries.take(3).joinToString(", ") { (k, v) -> "$k=$v" }.ifEmpty { null }
  }
}
