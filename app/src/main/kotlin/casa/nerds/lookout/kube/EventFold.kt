package casa.nerds.lookout.kube

import java.time.Instant

/** One row of the Events tab: one event object, or several folded together. */
data class EventRow(
  val key: String,
  val reason: String,
  val message: String,
  val isWarning: Boolean,
  val objectKind: String?,
  val objectName: String?,
  val namespace: String?,
  val occurrences: Int,
  val firstSeen: Instant?,
  val lastSeen: Instant?,
)

object EventFold {

  /** The events about the object with [uid]: an earlier object of the same name had its own. */
  fun about(events: Collection<KubeEvent>, uid: String): List<KubeEvent> = events.filter { it.involvedObject.uid == uid }

  /** The warnings of [events] last seen after [since]. */
  fun warningsSince(events: Collection<KubeEvent>, since: Instant): List<KubeEvent> = events.filter { it.isWarning && (it.lastSeen ?: Instant.MIN).isAfter(since) }

  /**
   * Turns raw events into rows, newest first. With [foldRepeats], events with the same reason
   * and type about the same object become one row whose count adds theirs up.
   */
  fun rows(events: Collection<KubeEvent>, warningsOnly: Boolean, foldRepeats: Boolean): List<EventRow> {
    val kept = if (warningsOnly) events.filter { it.isWarning } else events
    val groups = if (foldRepeats) kept.groupBy(::foldKey).values else kept.map { listOf(it) }
    return groups.map(::row).sortedWith(compareByDescending<EventRow> { it.lastSeen }.thenBy { it.key })
  }

  private fun foldKey(event: KubeEvent): String {
    val o = event.involvedObject
    val target = o.uid?.takeIf { it.isNotEmpty() } ?: "${o.kind}/${o.namespace}/${o.name}"
    return "$target|${event.reason}|${event.type}"
  }

  private fun row(group: List<KubeEvent>): EventRow {
    val newest = group.maxBy { it.lastSeen ?: Instant.MIN }
    val o = newest.involvedObject
    return EventRow(
      key = if (group.size == 1) newest.metadata.uid else foldKey(newest),
      reason = newest.reason ?: "Event",
      message = newest.message?.trim().orEmpty(),
      isWarning = newest.isWarning,
      objectKind = o.kind,
      objectName = o.name,
      namespace = o.namespace ?: newest.metadata.namespace,
      occurrences = group.sumOf { it.occurrences },
      firstSeen = group.mapNotNull { it.firstTimestamp?.let(::parseOrNull) ?: it.lastSeen }.minOrNull(),
      lastSeen = newest.lastSeen,
    )
  }

  private fun parseOrNull(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()
}
