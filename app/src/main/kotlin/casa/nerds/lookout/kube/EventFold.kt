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
  /** The API group of the object, null for a built-in kind ([ObjectReference.group]). */
  val objectGroup: String? = null,
  /** For an event of a Talos machine, where the Talos API reaches that machine. */
  val talosNode: String? = null,
)

object EventFold {

  /** The events about the object with [uid]: an earlier object of the same name had its own. */
  fun about(events: Collection<KubeEvent>, uid: String): List<KubeEvent> = events.filter { it.involvedObject.uid == uid }

  /** The events about the objects with [uids]. */
  fun about(events: Collection<KubeEvent>, uids: Set<String>): List<KubeEvent> = events.filter { e -> e.involvedObject.uid?.takeIf { it.isNotEmpty() } in uids }

  /** The warnings of [events] last seen after [since]. */
  fun warningsSince(events: Collection<KubeEvent>, since: Instant): List<KubeEvent> = events.filter { it.isWarning && (it.lastSeen ?: Instant.MIN).isAfter(since) }

  /** The last warning event of each pod, "Reason: message", by the pod's namespace and name. */
  fun lastPodWarnings(events: Collection<KubeEvent>): Map<Pair<String, String>, String> = lastWarnings(events, "Pod")

  /** The last warning event of each Service, as [lastPodWarnings] gives those of the pods. */
  fun lastServiceWarnings(events: Collection<KubeEvent>): Map<Pair<String, String>, String> = lastWarnings(events, "Service")

  /** The last warning event of each PersistentVolumeClaim, as [lastPodWarnings] gives those of the pods. */
  fun lastClaimWarnings(events: Collection<KubeEvent>): Map<Pair<String, String>, String> = lastWarnings(events, "PersistentVolumeClaim")

  /** The last warning event of each PersistentVolume, by its name. */
  fun lastVolumeWarnings(events: Collection<KubeEvent>): Map<String, String> = lastWarnings(events, "PersistentVolume").mapKeys { (key, _) -> key.second }

  private fun lastWarnings(events: Collection<KubeEvent>, kind: String): Map<Pair<String, String>, String> =
    events
      .filter { it.isWarning && it.involvedObject.kind == kind && it.involvedObject.group == null }
      .groupBy { it.involvedObject.namespace.orEmpty() to it.involvedObject.name.orEmpty() }
      .mapValues { (_, list) -> list.maxBy { it.lastSeen ?: Instant.MIN }.let(::words) }

  /** What [event] says, "Reason: message"; the message alone of a probe that fails, whose reason (Unhealthy) says less. */
  fun words(event: KubeEvent): String = listOfNotNull(event.reason?.takeUnless { it == UNHEALTHY && event.said.isNotEmpty() }, event.said.ifEmpty { null }).joinToString(": ")

  private const val UNHEALTHY = "Unhealthy"

  /**
   * The last warning of each Deployment, StatefulSet, DaemonSet and ReplicaSet, by the workload,
   * and of each Job the last one that says that its pods are refused.
   * Its series begins at the first warning of the same reason: a controller that names the pods
   * it fails to create anew each time leaves one event per try.
   */
  fun lastWorkloadWarnings(events: Collection<KubeEvent>): Map<WorkloadRef, WorkloadWarning> =
    events
      .filter { it.isWarning && (it.involvedObject.kind in Replicas.PLURALS || it.involvedObject.kind == "Job" && it.reason == Jobs.REFUSED) && it.involvedObject.group == null }
      .groupBy { WorkloadRef(it.involvedObject.kind.orEmpty(), it.involvedObject.namespace.orEmpty(), it.involvedObject.name.orEmpty()) }
      .mapValues { (_, list) ->
        val last = list.maxBy { it.lastSeen ?: Instant.MIN }
        val first = list.filter { it.reason == last.reason }.mapNotNull { it.firstSeen }.minOrNull()
        WorkloadWarning(last.said.ifEmpty { last.reason.orEmpty() }, first, last.lastSeen)
      }

  /**
   * Turns raw events into rows, newest first. With [foldRepeats], events with the same reason
   * and type about the same object become one row whose count adds theirs up.
   */
  fun rows(events: Collection<KubeEvent>, warningsOnly: Boolean, foldRepeats: Boolean): List<EventRow> {
    val kept = if (warningsOnly) events.filter { it.isWarning } else events
    val groups = if (foldRepeats) kept.groupBy(::foldKey).values else kept.map { listOf(it) }
    return groups.map { row(it, foldRepeats) }.sortedWith(compareByDescending<EventRow> { it.lastSeen }.thenBy { it.key })
  }

  private fun foldKey(event: KubeEvent): String {
    val o = event.involvedObject
    val target = o.uid?.takeIf { it.isNotEmpty() } ?: "${o.kind}/${o.group}/${o.namespace}/${o.name}"
    return "$target|${event.reason}|${event.type}"
  }

  /** [group] as one row. A folded row is keyed by what folds it, so a repeat that joins it later leaves the same row. */
  private fun row(group: List<KubeEvent>, folded: Boolean): EventRow {
    val newest = group.maxBy { it.lastSeen ?: Instant.MIN }
    val o = newest.involvedObject
    return EventRow(
      key = if (folded) foldKey(newest) else newest.metadata.uid,
      reason = newest.reason ?: "Event",
      message = newest.said,
      isWarning = newest.isWarning,
      objectKind = o.kind,
      objectName = o.name,
      // The object's own: an event of a cluster-wide object (a Node, a PersistentVolume) lives in "default" and names none.
      namespace = o.namespace?.ifEmpty { null },
      occurrences = group.sumOf { it.occurrences },
      firstSeen = group.mapNotNull { it.firstSeen }.minOrNull(),
      lastSeen = newest.lastSeen,
      objectGroup = o.group,
    )
  }
}
