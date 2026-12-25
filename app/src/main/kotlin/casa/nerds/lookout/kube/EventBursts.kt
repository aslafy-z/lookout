package casa.nerds.lookout.kube

import java.time.Duration

/** One line of the Events tab: an event row, or the rows of several objects that say the same, newest first. */
data class EventLine(val key: String, val rows: List<EventRow>) {

  /** What the line says and when: the last said. */
  val newest: EventRow
    get() = rows.first()

  /** Whether the line stands for several objects. */
  val ofMany: Boolean
    get() = rows.size > 1

  /** The namespaces of its objects. */
  val namespaces: Set<String>
    get() = rows.mapNotNullTo(LinkedHashSet()) { it.namespace }

  /** How many objects it is of: a pod made again under its name is the one it was. */
  val objects: Int
    get() = named(rows)

  /** From the first said to the last, when that is more than a moment. */
  val span: Duration?
    get() {
      val from = rows.last().lastSeen ?: return null
      val to = rows.first().lastSeen ?: return null
      return Duration.between(from, to).takeIf { it > EventBursts.APART }
    }

  companion object {
    internal fun named(rows: List<EventRow>): Int = rows.mapTo(HashSet()) { it.namespace to it.objectName }.size
  }
}

/**
 * What a controller says of each of its objects in the same words, one after the other: every
 * route reconciled again, every pod of a machine that went. Each such burst is one line. The same
 * words said later are a burst of their own, so the list still tells when things happened.
 */
object EventBursts {

  /** Fewer objects than this keep a line each. */
  const val LEAST = 3

  /** Two events of one burst are at most this far from each other. */
  internal val APART: Duration = Duration.ofMinutes(5)

  private data class Sentence(val kind: String?, val group: String?, val reason: String, val warning: Boolean, val message: String)

  private class Burst(val sentence: Sentence) {
    val rows = ArrayList<EventRow>()

    /** Its place among the bursts of its sentence, the oldest 0: a new one leaves the others theirs. */
    var nth = 0

    val objects by lazy(LazyThreadSafetyMode.NONE) { EventLine.named(rows) }
  }

  /** The lines of [rows], which are newest first; each row its own line without [fold]. */
  fun lines(rows: List<EventRow>, fold: Boolean): List<EventLine> {
    if (!fold) return rows.map(::alone)
    val said = HashMap<Sentence, ArrayList<Burst>>()
    val burstOf =
      rows.map { row ->
        val sentence = Sentence(row.objectKind, row.objectGroup, row.reason, row.isWarning, row.message)
        val sames = said.getOrPut(sentence) { ArrayList() }
        val burst = sames.lastOrNull()?.takeIf { near(it.rows.last(), row) } ?: Burst(sentence).also { sames += it }
        burst.rows += row
        burst
      }
    said.values.forEach { sames -> sames.asReversed().forEachIndexed { n, burst -> burst.nth = n } }
    return rows.mapIndexedNotNull { i, row ->
      val burst = burstOf[i]
      when {
        burst.objects < LEAST -> alone(row)
        burst.rows.first() === row -> EventLine("burst|${burst.sentence}|${burst.nth}", burst.rows)
        else -> null
      }
    }
  }

  private fun alone(row: EventRow) = EventLine(row.key, listOf(row))

  private fun near(newer: EventRow, older: EventRow): Boolean {
    if (newer.objectName == null || older.objectName == null) return false
    val from = older.lastSeen ?: return false
    val to = newer.lastSeen ?: return false
    return Duration.between(from, to) <= APART
  }
}
