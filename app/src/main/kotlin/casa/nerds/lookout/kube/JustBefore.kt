package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant

/**
 * What the deploy tools changed about when something of Now began to fail, the first question of
 * who is called. It says when each change was made, never that it is the cause.
 */
object JustBefore {
  /** A change is told this long before a failure at most. */
  val BEFORE: Duration = Duration.ofHours(1)

  /** A tool writes when its change ended: what it broke fails while it still goes on. */
  val DURING: Duration = Duration.ofMinutes(10)

  /** What has failed for longer than this is no news. */
  val LATELY: Duration = Duration.ofDays(1)

  /** The section lists this many changes at most, then counts the rest. */
  const val SHOWN = 3

  /**
   * The [changes] made about when one of the [items] began to fail, one for each object: first those of
   * what [manages] an item, then those made before, the closest first, then those made after.
   */
  fun of(items: List<AttentionItem>, changes: List<Change>, now: Instant, manages: (Change) -> Boolean = { false }): Shown<Change> {
    val starts = items.flatMap(::starts).distinct().filter { Duration.between(it, now) <= LATELY }
    val near =
      changes
        .mapNotNull { c -> distance(c, starts)?.let { c to it } }
        .sortedWith(compareBy({ !manages(it.first) }, { it.second }))
        .map { it.first }
        .distinctBy { it.ref }
    return Shown(near.take(SHOWN), (near.size - SHOWN).coerceAtLeast(0))
  }

  /** How far [change] is from the closest of [starts], one made after it farther than any made before; null when it is near none. */
  private fun distance(change: Change, starts: List<Instant>): Duration? =
    starts.map { Duration.between(change.at, it) }.filter { it in DURING.negated()..BEFORE }.minOfOrNull { if (it.isNegative) BEFORE + it.negated() else it }

  /**
   * When the trouble of [item] may have begun, for those a change to the cluster may bring; none for
   * the others. A pod that crashes counts from its creation too: its first crash is only worked out.
   */
  private fun starts(item: AttentionItem): List<Instant> =
    when (item) {
      is AttentionItem.FailingWorkload -> item.pods.flatMap { listOfNotNull(it.failingSince, instant(it.metadata.creationTimestamp)) }
      is AttentionItem.NotReadyWorkload -> listOfNotNull(instant(item.since))
      is AttentionItem.ShortWorkload -> listOfNotNull(instant(item.since))
      is AttentionItem.StuckStarting -> listOfNotNull(instant(item.since))
      is AttentionItem.NoDns -> listOfNotNull(instant(item.since))
      is AttentionItem.NoControl -> listOfNotNull(instant(item.since))
      else -> emptyList()
    }

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
