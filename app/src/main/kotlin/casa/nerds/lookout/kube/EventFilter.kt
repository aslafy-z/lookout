package casa.nerds.lookout.kube

/** What narrows the Events tab: any of the chosen values of each kind of chip, and a text. */
data class EventQuery(
  val namespaces: Set<String> = emptySet(),
  val kinds: Set<String> = emptySet(),
  val reasons: Set<String> = emptySet(),
  val text: String = "",
) {
  val isEmpty: Boolean
    get() = namespaces.isEmpty() && kinds.isEmpty() && reasons.isEmpty() && text.isBlank()
}

/** A value rows can be narrowed to, and how many rows carry it. */
data class EventChip(val value: String, val count: Int)

/** The chips of each kind, the most frequent value first. */
data class EventChips(val namespaces: List<EventChip> = emptyList(), val kinds: List<EventChip> = emptyList(), val reasons: List<EventChip> = emptyList())

/**
 * The rows of the Events tab ready to be narrowed: the chips they offer, and the text of each
 * row in lower case, so a keystroke compares strings and builds none.
 */
class EventIndex(val rows: List<EventRow>) {

  private val texts: List<String> = rows.map { r -> listOfNotNull(r.objectKind?.let { "$it/${r.objectName.orEmpty()}" } ?: r.objectName, r.reason, r.message).joinToString("\n").lowercase() }

  val chips: EventChips = EventChips(chipsOf { it.namespace }, chipsOf { it.objectKind }, chipsOf { it.reason })

  private fun chipsOf(value: (EventRow) -> String?): List<EventChip> =
    rows
      .groupingBy { value(it).orEmpty() }
      .eachCount()
      .filterKeys { it.isNotEmpty() }
      .map { (name, count) -> EventChip(name, count) }
      .sortedWith(compareByDescending<EventChip> { it.count }.thenBy { it.value })

  /**
   * The rows [query] keeps, in their order: one of the chosen namespaces, one of the kinds and
   * one of the reasons, with every word of the text in the object's name, the reason or the
   * message, whatever the case.
   */
  fun filter(query: EventQuery): List<EventRow> {
    if (query.isEmpty) return rows
    val words = query.text.lowercase().split(' ', '\t', '\n').filter { it.isNotEmpty() }
    val kept = ArrayList<EventRow>()
    for (i in rows.indices) {
      val r = rows[i]
      if (query.namespaces.isNotEmpty() && r.namespace !in query.namespaces) continue
      if (query.kinds.isNotEmpty() && r.objectKind !in query.kinds) continue
      if (query.reasons.isNotEmpty() && r.reason !in query.reasons) continue
      val text = texts[i]
      if (words.all { text.contains(it) }) kept.add(r)
    }
    return kept
  }

  companion object {
    /** How many chips of a kind show before "more". */
    const val SHOWN = 6

    /**
     * The chips of one kind to show: the first [limit], then the [selected] ones beyond them, so
     * a choice never hides. A selected value no row carries any more stays, with a count of 0,
     * so it can be taken off. The second value is how many more there are.
     */
    fun shown(chips: List<EventChip>, selected: Set<String>, limit: Int = SHOWN): Pair<List<EventChip>, Int> {
      val gone = selected.filter { s -> chips.none { it.value == s } }.sorted().map { EventChip(it, 0) }
      val first = chips.take(limit)
      val beyond = chips.drop(limit).filter { it.value in selected }
      return (first + beyond + gone) to (chips.size - first.size - beyond.size)
    }
  }
}
