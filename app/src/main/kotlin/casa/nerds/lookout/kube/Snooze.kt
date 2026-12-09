package casa.nerds.lookout.kube

import java.time.Duration
import kotlinx.serialization.Serializable

/**
 * An item a person set aside: hidden until [until] (epoch milliseconds), or, without a time,
 * for as long as the item keeps the [signature] it had when it was snoozed.
 */
@Serializable data class Snooze(val until: Long? = null, val signature: String = "")

/** The severity and the trouble of an item: what "until it changes" watches. */
val AttentionItem.signature: String
  get() = "${severity.name}|$trouble"

/**
 * Now's list: the cards to show, the items set aside, and how many items the cards hold; then
 * what is under way ([underWay]), after every card, in no count and never snoozed.
 */
data class NowList(val entries: List<AttentionEntry>, val snoozed: List<Pair<AttentionItem, Snooze>>, val count: Int, val underWay: List<AttentionEntry> = emptyList())

object Snoozes {
  /** The times an item can be snoozed for. */
  val DURATIONS: List<Duration> = listOf(Duration.ofHours(1), Duration.ofHours(8), Duration.ofHours(24))

  /** Snoozes of [items] by their [ItemId.key], for [duration] from [now], or until they change when it is null. */
  fun of(items: List<AttentionItem>, now: Long, duration: Duration?): Map<String, Snooze> =
    items.associate { it.id.key to Snooze(duration?.let { d -> now + d.toMillis() }, it.signature) }

  /**
   * [snoozes] without the ones that ended: a time that has passed, or an "until it changes" whose
   * item is in [items] with another signature. An item that is not listed says nothing: a crash
   * loop leaves the list while its container runs.
   */
  fun live(snoozes: Map<String, Snooze>, items: List<AttentionItem>, now: Long): Map<String, Snooze> {
    val signatures = items.groupBy({ it.id.key }, { it.signature })
    return snoozes.filter { (key, snooze) -> if (snooze.until != null) snooze.until > now else signatures[key]?.all { it == snooze.signature } ?: true }
  }

  /** [items] without the snoozed ones, grouped into cards, and the snoozed ones aside; [underWay] grouped the same way. */
  fun arrange(items: List<AttentionItem>, snoozes: Map<String, Snooze>, now: Long, underWay: List<AttentionItem> = emptyList()): NowList {
    val live = live(snoozes, items, now)
    val (aside, shown) = items.partition { it.id.key in live }
    return NowList(AttentionGroups.entries(shown), aside.map { it to live.getValue(it.id.key) }, shown.size, AttentionGroups.entries(underWay))
  }
}
