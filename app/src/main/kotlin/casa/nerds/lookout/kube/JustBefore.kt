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

  /** The [changes] made about when one of the [items] began to fail, the newest first. */
  fun of(items: List<AttentionItem>, changes: List<Change>, now: Instant): Shown<Change> {
    val starts = items.mapNotNull(::began).filter { Duration.between(it, now) <= LATELY }
    val near = changes.filter { c -> starts.any { c.at in (it - BEFORE)..(it + DURING) } }.sortedByDescending { it.at }
    return Shown(near.take(SHOWN), (near.size - SHOWN).coerceAtLeast(0))
  }

  /** When the trouble of [item] began, for those a change to the cluster may bring; null for the others, and when it is not known. */
  private fun began(item: AttentionItem): Instant? =
    when (item) {
      is AttentionItem.FailingWorkload -> item.pods.mapNotNull { it.failingSince }.minOrNull()
      is AttentionItem.NotReadyWorkload -> instant(item.since)
      is AttentionItem.ShortWorkload -> instant(item.since)
      is AttentionItem.StuckStarting -> instant(item.since)
      is AttentionItem.NoDns -> instant(item.since)
      is AttentionItem.NoControl -> instant(item.since)
      else -> null
    }

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
