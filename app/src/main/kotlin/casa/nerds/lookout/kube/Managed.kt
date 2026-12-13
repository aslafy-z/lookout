package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt

/** The glyph of a managed resource's row, worst first: the order of the Resources tab. */
enum class RowHealth {
  /** Broken, or the last sync failed on it: the red diamond. */
  FAIL,

  /** Asks for a look (out of sync): the amber triangle. */
  WARN,

  /** Under way (Progressing, Suspended): the gray ring. */
  PENDING,

  /** As expected, or nothing told of it: the gray dot. */
  OK,
}

/** What a filter of the Resources tab keeps; [ALL] keeps every row the owner manages, [ORPHANED] those it does not. */
enum class ManagedFilter {
  ALL,
  LOOK,
  OUT_OF_SYNC,
  SYNC_FAILED,

  /** Objects beside what the owner manages that nothing manages: Argo CD's orphans. Never in [ALL]. */
  ORPHANED,
}

/**
 * One resource an owner manages, as one row of its Resources tab: what it is, the glyph of its
 * state, the [states] that are not as expected (none when all is well), the one [message] that
 * says why, the filters it falls under, and the page a tap opens ([target], null when it has
 * none).
 */
data class ManagedRow(
  val group: String,
  val kind: String,
  val namespace: String?,
  val name: String,
  val health: RowHealth,
  val states: List<Txt> = emptyList(),
  val message: Txt? = null,
  val tags: Set<ManagedFilter> = emptySet(),
  val target: ObjectKey? = null,
)

/**
 * The resources one owner manages, worst first, and where their states come from ([source],
 * "Argo CD"), with the orphans beside them when the owner warns of some ([reportedOrphans]: how
 * many the owner itself counts). Built off the main thread, once per read of the owner.
 */
data class Managed(val rows: List<ManagedRow>, val source: Txt, val reportedOrphans: Int? = null) {
  /** The rows of what the owner manages: every row but the orphans. */
  val owned: List<ManagedRow> = rows.filter { ManagedFilter.ORPHANED !in it.tags }

  /** How many rows each filter keeps. */
  val counts: Map<ManagedFilter, Int> = ManagedFilter.entries.associateWith { f -> shown(f).size }

  /** Whether Lookout found as many orphans as the owner counts, or the owner gave no count. */
  val orphansAgree: Boolean
    get() = reportedOrphans == null || reportedOrphans == counts[ManagedFilter.ORPHANED]

  /** The filters worth a chip: All, and each other one that keeps a row. */
  val filters: List<ManagedFilter>
    get() = ManagedFilter.entries.filter { it == ManagedFilter.ALL || (counts[it] ?: 0) > 0 }

  /** How many rows ask for a look: failing or out of sync. */
  val look: Int
    get() = counts[ManagedFilter.LOOK] ?: 0

  fun shown(filter: ManagedFilter, kind: String? = null): List<ManagedRow> = (if (filter == ManagedFilter.ALL) owned else rows.filter { filter in it.tags }).filter { kind == null || it.kind == kind }

  /** The kinds of the rows [filter] keeps, each with its count, by name. */
  fun kinds(filter: ManagedFilter): List<Pair<String, Int>> = shown(filter).groupingBy { it.kind }.eachCount().toSortedMap().toList()

  companion object {
    private val ORDER = compareBy<ManagedRow> { it.health.ordinal }.thenBy { it.kind }.thenBy { it.namespace.orEmpty() }.thenBy { it.name }

    /** The rows worst first: failing, then asking for a look, under way, the rest; by kind, namespace and name within each. */
    fun sorted(rows: List<ManagedRow>): List<ManagedRow> = rows.sortedWith(ORDER)

    /** [rows] as lines to paste: kind, namespace, name, then each state and the message, tab-separated, with [words] for a [Txt]. */
    fun text(rows: List<ManagedRow>, words: (Txt) -> String): String =
      rows.joinToString("\n") { r -> (listOf(r.kind, r.namespace.orEmpty(), r.name) + r.states.map(words) + listOfNotNull(r.message?.let(words))).joinToString("\t") }
  }
}
