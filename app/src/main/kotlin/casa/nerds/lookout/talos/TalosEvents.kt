package casa.nerds.lookout.talos

import casa.nerds.lookout.kube.EventRow
import dev.talos.api.machine.Machine
import java.time.Instant

/**
 * One event of a Talos machine, as `talosctl events` prints it. [type] is the event's message
 * type without its package and its `Event` suffix (`ServiceState`, `MachineStatus`), [source]
 * what it is about (a service, a task, a sequence) and [message] what happened to it, all in the
 * machine's own words. [at] is read from the id, which is all that dates an event.
 */
data class TalosEvent(val id: String, val at: Instant?, val type: String, val source: String, val message: String, val warning: Boolean)

/** A [TalosEvent] with the machine that sent it: its node name, and where the Talos API reaches it. */
data class MachineEvent(val machine: String, val node: String?, val event: TalosEvent)

object TalosEvents {
  /** The kind the rows of Talos events carry, where the rows of Kubernetes events carry the kind of an object. */
  const val KIND = "Machine"

  /**
   * One message of the `Events` stream, decoded by the type its `Any` names; an unknown type
   * keeps its name and no text. Null for a message without data: a machine opens the stream
   * with one, which is no event and is not kept for it.
   */
  fun decode(event: Machine.Event): TalosEvent? {
    if (!event.hasData() || event.data.typeUrl.isEmpty()) return null
    val name = event.data.typeUrl.substringAfterLast('/').substringAfterLast('.')
    val bytes = event.data.value
    var source = ""
    var message = ""
    var warning = false
    when (name) {
      "SequenceEvent" -> {
        val e = Machine.SequenceEvent.parseFrom(bytes)
        source = e.sequence
        message = listOf(e.action.name, e.error.message).filter { it.isNotEmpty() }.joinToString(": ")
        warning = e.hasError()
      }
      "PhaseEvent" -> {
        val e = Machine.PhaseEvent.parseFrom(bytes)
        source = e.phase
        message = e.action.name
      }
      "TaskEvent" -> {
        val e = Machine.TaskEvent.parseFrom(bytes)
        source = e.task
        message = e.action.name
      }
      "ServiceStateEvent" -> {
        val e = Machine.ServiceStateEvent.parseFrom(bytes)
        source = e.service
        message = listOf(e.action.name, e.message.trim()).filter { it.isNotEmpty() }.joinToString(": ")
        warning = e.action == Machine.ServiceStateEvent.Action.FAILED
      }
      "ConfigLoadErrorEvent" -> {
        message = Machine.ConfigLoadErrorEvent.parseFrom(bytes).error
        warning = true
      }
      "ConfigValidationErrorEvent" -> {
        message = Machine.ConfigValidationErrorEvent.parseFrom(bytes).error
        warning = true
      }
      "AddressEvent" -> {
        val e = Machine.AddressEvent.parseFrom(bytes)
        source = e.hostname
        message = e.addressesList.joinToString(", ")
      }
      "MachineStatusEvent" -> {
        val e = Machine.MachineStatusEvent.parseFrom(bytes)
        source = e.stage.name
        message = e.status.unmetConditionsList.joinToString("; ") { if (it.reason.isEmpty()) it.name else "${it.name}: ${it.reason}" }
        warning = !e.status.ready && e.stage == Machine.MachineStatusEvent.MachineStage.RUNNING
      }
      "RestartEvent" -> message = Machine.RestartEvent.parseFrom(bytes).cmd.toString()
    }
    return TalosEvent(event.id, time(event.id), name.removeSuffix("Event"), source, message, warning)
  }

  /**
   * When the event with [id] was made. The id is an xid: twelve bytes written in base 32 with
   * the digits then `a` to `v`, the first four of them the seconds since 1970. Null when [id] is
   * not one.
   */
  fun time(id: String): Instant? {
    if (id.length != XID_LENGTH) return null
    var bits = 0L
    // Seven characters hold 35 bits: the 32 of the seconds and three of the next byte.
    for (c in id.take(7)) {
      val digit = XID_DIGITS.indexOf(c)
      if (digit < 0) return null
      bits = (bits shl 5) or digit.toLong()
    }
    return Instant.ofEpochSecond(bits shr 3)
  }

  /**
   * [events] as rows of the Events tab, newest first: the type as the reason, the source and the
   * text as the message, the machine as the object. With [foldRepeats], the events of one type
   * about the same source of one machine become one row that counts them and shows the last.
   */
  fun rows(events: Collection<MachineEvent>, warningsOnly: Boolean, foldRepeats: Boolean): List<EventRow> {
    val kept = if (warningsOnly) events.filter { it.event.warning } else events
    val groups = if (foldRepeats) kept.groupBy(::foldKey).values else kept.map { listOf(it) }
    return groups.map { row(it, foldRepeats) }.sortedWith(compareByDescending<EventRow> { it.lastSeen }.thenBy { it.key })
  }

  private fun foldKey(e: MachineEvent) = "talos|${e.machine}|${e.event.type}|${e.event.source}|${e.event.warning}"

  /** [group] as one row. A folded row is keyed by what folds it, so a repeat that joins it later leaves the same row. */
  private fun row(group: List<MachineEvent>, folded: Boolean): EventRow {
    val newest = group.maxWith(compareBy<MachineEvent> { it.event.at ?: Instant.MIN }.thenBy { it.event.id })
    val e = newest.event
    return EventRow(
      key = if (folded) foldKey(newest) else "talos|${newest.machine}|${e.id}",
      reason = e.type,
      message = listOf(e.source, e.message).filter { it.isNotEmpty() }.joinToString(" "),
      isWarning = e.warning,
      objectKind = KIND,
      objectName = newest.machine,
      namespace = null,
      occurrences = group.size,
      firstSeen = group.mapNotNull { it.event.at }.minOrNull(),
      lastSeen = e.at,
      talosNode = newest.node,
    )
  }

  private const val XID_LENGTH = 20
  private const val XID_DIGITS = "0123456789abcdefghijklmnopqrstuv"
}
