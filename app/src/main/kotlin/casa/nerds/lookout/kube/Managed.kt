package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import java.time.Instant

/** The glyph of a managed resource's row, worst first: the order of the Resources tab. */
enum class RowHealth {
  /** Broken, or the last sync failed on it: the red "×" circle. */
  FAIL,

  /** Asks for a look (out of sync): the amber "!" circle. */
  WARN,

  /** Under way (Progressing, Suspended): the blue ring. */
  PENDING,

  /** As expected, or nothing told of it: the green check. */
  OK;

  companion object {
    /** The glyph of an object whose page has [health]. */
    fun of(health: PageHealth?): RowHealth =
      when (health) {
        PageHealth.FAIL -> FAIL
        PageHealth.WARN -> WARN
        PageHealth.PENDING -> PENDING
        null -> OK
      }
  }
}

/** What a filter of the Resources tab keeps; [ALL] keeps every row of what the owner manages, [HOOKS] and [ORPHANED] rows beside it. */
enum class ManagedFilter {
  ALL,
  LOOK,
  OUT_OF_SYNC,

  /** What the last sync failed on, its hooks too. */
  SYNC_FAILED,

  /** What the last sync made or changed, as its owner tells: not what it found as it should be. */
  CHANGED,

  /** The hooks the owner's syncs run, which it does not manage: never in [ALL] nor counted. */
  HOOKS,

  /** Objects beside what the owner manages that nothing manages: Argo CD's orphans. Never in [ALL]. */
  ORPHANED,
}

/** A kind of the rows, with its API group (empty for the core group): two groups may name a kind alike. */
data class ManagedKind(val group: String, val kind: String)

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
) {
  /** What the row is, unique in its list: the key of its line. */
  val id: String
    get() = "$group|$kind|${namespace.orEmpty()}|$name"

  val type: ManagedKind
    get() = ManagedKind(group, kind)
}

/**
 * The resources one owner manages, worst first, and where their states come from ([source],
 * "Argo CD"), with the orphans beside them when the owner warns of some ([reportedOrphans]: how
 * many the owner itself counts; [orphanGap]: what to say when that is not the number of orphan
 * rows). Built off the main thread, once per read of the owner.
 */
data class Managed(val rows: List<ManagedRow>, val source: Txt, val reportedOrphans: Int? = null, val orphanGap: Txt? = null) {
  /** The rows of what the owner manages: every row but the hooks and the orphans. What "Resources N" counts. */
  val owned: List<ManagedRow> = rows.filter { ManagedFilter.HOOKS !in it.tags && ManagedFilter.ORPHANED !in it.tags }

  /** How many rows each filter keeps, of every kind. */
  val counts: Map<ManagedFilter, Int> = ManagedFilter.entries.associateWith { f -> shown(f).size }

  /** The filters worth a chip: All, and each other one that keeps a row. */
  val filters: List<ManagedFilter>
    get() = ManagedFilter.entries.filter { it == ManagedFilter.ALL || (counts[it] ?: 0) > 0 }

  /** The chips under [kind] (every kind when null): All, [selected], and each other filter that keeps a row of it. */
  fun chips(kind: ManagedKind?, selected: ManagedFilter): List<ManagedFilter> = filters.filter { it == ManagedFilter.ALL || it == selected || count(it, kind) > 0 }

  /** How many rows ask for a look: failing or out of sync. */
  val look: Int
    get() = counts[ManagedFilter.LOOK] ?: 0

  /** Whether the Overview tells of them: some need a look, or there are none. How many there are is on their tab. */
  val told: Boolean
    get() = owned.isEmpty() || look > 0

  fun shown(filter: ManagedFilter, kind: ManagedKind? = null): List<ManagedRow> = (if (filter == ManagedFilter.ALL) owned else rows.filter { filter in it.tags }).filter { kind == null || it.type == kind }

  /** How many rows [filter] keeps of [kind], or of every kind: the count of its chip. */
  fun count(filter: ManagedFilter, kind: ManagedKind?): Int = if (kind == null) counts[filter] ?: 0 else shown(filter, kind).size

  /** The kinds of the rows [filter] keeps, each with its count, by name, then group. */
  fun kinds(filter: ManagedFilter): List<Pair<ManagedKind, Int>> = shown(filter).groupingBy { it.type }.eachCount().toList().sortedWith(compareBy({ it.first.kind }, { it.first.group }))

  companion object {
    private val ORDER = compareBy<ManagedRow> { it.health.ordinal }.thenBy { it.kind }.thenBy { it.namespace.orEmpty() }.thenBy { it.name }

    /**
     * The rows worst first: failing, then asking for a look, under way, the rest; by kind, namespace
     * and name within each. An object named twice, as by a chart and its subchart, is one row, the worst.
     */
    fun sorted(rows: List<ManagedRow>): List<ManagedRow> = rows.sortedWith(ORDER).distinctBy { it.id }

    /** The row of [pod], with the state its page gives ([ObjectStates.pod]) and what it says of it. */
    fun pod(pod: KubePod, target: ObjectKey?, now: Instant): ManagedRow {
      val state = ObjectStates.pod(pod, emptyList(), now)
      val health = RowHealth.of(state.health)
      return ManagedRow("", "Pod", pod.metadata.namespace, pod.metadata.name, health, message = state.problem ?: state.headline, tags = if (health == RowHealth.FAIL || health == RowHealth.WARN) setOf(ManagedFilter.LOOK) else emptySet(), target = target)
    }

    /** [rows] as lines to paste: kind, namespace, name, then each state and the message, tab-separated, with [words] for a [Txt]. */
    fun text(rows: List<ManagedRow>, words: (Txt) -> String): String =
      rows.joinToString("\n") { r -> (listOf(r.kind, r.namespace.orEmpty(), r.name) + r.states.map(words) + listOfNotNull(r.message?.let(words))).joinToString("\t") }
  }
}
