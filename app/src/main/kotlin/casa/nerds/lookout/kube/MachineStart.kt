package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/** When a machine last started: what it runs was cut off then, and nothing else in the cluster keeps it. */
object MachineStart {
  /** How long a restart is news. */
  val NEWS: Duration = Duration.ofDays(1)

  /** The start the kubelet tells in its [summary]; null for one that could not read it, which it writes as year 1. */
  fun of(summary: StatsSummary): Instant? = instant(summary.node.startTime)?.takeIf { it.isAfter(Instant.EPOCH) }

  /** [started] when it was a restart that is still news: a machine whose Node was [made] after it started for the first time. */
  fun restarted(started: Instant?, made: Instant?, now: Instant): Instant? =
    past(started, now)?.takeIf { made != null && it.isAfter(made) && Duration.between(it, now) < NEWS }

  /**
   * [started] unless it is still to come: a kubelet works it out as it starts and keeps it, and a
   * board without a clock of its own has the wrong time by then.
   */
  fun past(started: Instant?, now: Instant): Instant? = started?.takeIf { it.isBefore(now + SLACK) }

  /**
   * The machines of [nodes] that restarted in the last day, by when each started ([starts]): what a
   * power cut, a reboot or an upgrade did to the cluster, and what no tool wrote.
   */
  fun changes(starts: Map<String, Instant>, nodes: List<KubeNode>, now: Instant): List<Change> =
    nodes.mapNotNull { n ->
      restarted(starts[n.metadata.name], instant(n.metadata.creationTimestamp), now)?.let { Change(NODE, "", "", n.metadata.name, txt(R.string.now_change_restarted), it) }
    }

  /**
   * [changes] with the machines that restarted one after the other on one line, that of the first of
   * them in the list: a power cut or a rolling upgrade is one thing, and would fill the section.
   */
  fun together(changes: List<Change>): List<Change> {
    val runs = mutableListOf<MutableList<Change>>()
    for (c in changes.filter(::isRestart).sortedBy { it.at }) {
      val last = runs.lastOrNull()?.takeIf { Duration.between(it.last().at, c.at) <= NEXT }
      if (last != null) last.add(c) else runs.add(mutableListOf(c))
    }
    val lines = runs.associateBy { run -> changes.first { it in run } }
    return changes.mapNotNull { c ->
      val run = lines[c]
      when {
        !isRestart(c) -> c
        run == null -> null
        run.size == 1 -> c
        else -> c.copy(said = plural(R.plurals.now_change_restarted_together, run.size, run.size), alike = (run - c).map { it.name }.sorted())
      }
    }
  }

  private fun isRestart(c: Change) = c.kind == NODE && c.group.isEmpty()

  private const val NODE = "Node"

  /** Two restarts this far apart at most are of one run. */
  private val NEXT = Duration.ofHours(1)

  private val SLACK = Duration.ofMinutes(5)
}
