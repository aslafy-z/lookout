package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.AlertObjects
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.objects.PageSummary
import java.time.Instant
import java.time.ZoneId

/** An alert as a few lines of text, to hand it to someone in a chat. */
object AlertSummary {
  /**
   * What [alert] says in [cluster]: its state and since when, in the [zone] of the phone, its own words, its runbook, the
   * command that shows the object it is about on a computer, and [link], its `lookout://` link when it has one.
   */
  fun of(alert: AmAlert, cluster: String?, link: String?, zone: ZoneId = ZoneId.systemDefault()): Txt {
    val states =
      listOfNotNull(
        if (alert.firing) txt(R.string.alert_state_firing) else null,
        if (alert.ended != null) txt(R.string.alert_state_ended) else null,
        if (alert.silenced) txt(R.string.alert_state_silenced) else null,
        if (alert.inhibited) txt(R.string.alert_state_inhibited) else null,
      )
    val words = listOfNotNull(alert.annotations["summary"], AlertTargets.description(alert)).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val lines =
      listOf(raw(listOfNotNull(alert.name, alert.severity?.ifBlank { null }, alert.elsewhere ?: cluster).joinToString(" · "))) +
        (states + listOfNotNull(time(alert, zone))).joined(" · ") +
        words.map(::raw) +
        listOfNotNull(AlertTargets.runbook(alert), AlertObjects.keyOf(alert)?.let(PageSummary::command), link).map(::raw)
    return lines.joined("\n")
  }

  /** Since when [alert] fires, or from when to when it did: its end alone when it fired already as the day looked at began. */
  private fun time(alert: AmAlert, zone: ZoneId): Txt? {
    val from = alert.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { PageSummary.clock(it, zone) }
    val end = alert.ended ?: return from?.let { txt(R.string.summary_since, it) }
    val to = PageSummary.clock(end.at, zone)
    return if (from == null || end.before) txt(R.string.summary_until, to) else txt(R.string.summary_from_to, from, to)
  }
}
