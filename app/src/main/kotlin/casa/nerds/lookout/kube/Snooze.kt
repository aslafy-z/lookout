package casa.nerds.lookout.kube

import java.time.Duration
import kotlinx.serialization.Serializable

/**
 * An item a person set aside: hidden until [until] (epoch milliseconds), or, without a time,
 * for as long as the item keeps the [signature] it had when it was snoozed. [alerts] are the
 * critical alerts told on the item then, which it sets aside too; another one ends it. Null in a
 * snooze kept from before they were. [blocked] is the same for the workloads a machine down held
 * that wait for a person ([HeldPods.blocked]); null for any other item.
 */
@Serializable data class Snooze(val until: Long? = null, val signature: String = "", val alerts: List<String>? = null, val blocked: List<String>? = null)

/** The severity and the trouble of an item: what "until it changes" watches. */
val AttentionItem.signature: String
  get() = "${severity.name}|$trouble"

/** The workloads on a machine down that wait for a person; null for any other item. */
private val AttentionItem.blocked: List<String>?
  get() = (this as? AttentionItem.NodeNotReady)?.held?.filter { it.blocked }?.map { "${it.workload.namespace}/${it.workload.name}" }

/**
 * Now's list: the cards to show, the items set aside, and how many items the cards hold; then
 * what is under way ([underWay]), after every card, in no count and never snoozed.
 */
data class NowList(val entries: List<AttentionEntry>, val snoozed: List<Pair<AttentionItem, Snooze>>, val count: Int, val underWay: List<AttentionEntry> = emptyList())

object Snoozes {
  /** The times an item can be snoozed for. */
  val DURATIONS: List<Duration> = listOf(Duration.ofHours(1), Duration.ofHours(8), Duration.ofHours(24))

  /**
   * Snoozes of [items] by their [ItemId.key], for [duration] from [now], or until they change when
   * it is null. [alertsOn] has the critical alerts told on each item ([Folded.alerts]).
   */
  fun of(items: List<AttentionItem>, now: Long, duration: Duration?, alertsOn: Map<String, List<String>>? = null): Map<String, Snooze> =
    items.associate { it.id.key to Snooze(duration?.let { d -> now + d.toMillis() }, it.signature, alertsOn?.let { on -> on[it.id.key].orEmpty() }, it.blocked) }

  /**
   * [snoozes] without the ones that ended: a time that has passed, or an "until it changes" whose
   * item is in [items] with another signature. An item that is not listed says nothing: a crash
   * loop leaves the list while its container runs. A critical alert among [alertsOn] or a blocked
   * workload that its snooze did not know ends either kind: folded into an item set aside,
   * nothing would tell it.
   */
  fun live(snoozes: Map<String, Snooze>, items: List<AttentionItem>, now: Long, alertsOn: Map<String, List<String>> = emptyMap()): Map<String, Snooze> {
    val signatures = items.groupBy({ it.id.key }, { it.signature })
    val blocked = items.associate { it.id.key to it.blocked.orEmpty() }
    return snoozes.filter { (key, snooze) ->
      if (snooze.alerts != null && alertsOn[key].orEmpty().any { it !in snooze.alerts }) return@filter false
      if (snooze.blocked != null && blocked[key].orEmpty().any { it !in snooze.blocked }) return@filter false
      if (snooze.until != null) snooze.until > now else signatures[key]?.all { it == snooze.signature } ?: true
    }
  }

  /**
   * [items] without the snoozed ones, grouped into cards, and the snoozed ones aside; what is
   * under way among them goes with [underWay], grouped the same way. [alertsOn] as in [live].
   */
  fun arrange(items: List<AttentionItem>, snoozes: Map<String, Snooze>, now: Long, underWay: List<AttentionItem> = emptyList(), alertsOn: Map<String, List<String>> = emptyMap()): NowList {
    val live = live(snoozes, items, now, alertsOn)
    val (moving, standing) = items.partition { it.severity == Severity.UNDER_WAY }
    val (aside, shown) = standing.partition { it.id.key in live }
    return NowList(AttentionGroups.entries(shown), aside.map { it to live.getValue(it.id.key) }, shown.size, AttentionGroups.entries(moving + underWay))
  }
}
