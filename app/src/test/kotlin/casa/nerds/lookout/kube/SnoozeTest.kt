package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test

class SnoozeTest {

  private val now = 1_800_000_000_000L
  private val hour = Duration.ofHours(1)

  private fun failing(name: String, reason: String = "CrashLoopBackOff") = AttentionItem.FailingWorkload(WorkloadRef("Deployment", "media", name), reason, 3, emptyList())

  private fun app(name: String, sync: String = "OutOfSync", health: String = "Healthy") = AttentionItem.GitOpsApp(name, "argo", sync, health)

  @Test
  fun aTimedSnoozeEndsAtItsTime() {
    val snoozes = Snoozes.of(listOf(failing("api")), now, hour)
    assertEquals(mapOf("Deployment|media|api|failing" to Snooze(now + 3_600_000, "FAIL|crash")), snoozes)
    assertEquals(snoozes, Snoozes.live(snoozes, emptyList(), now + 3_599_999))
    assertEquals(emptyMap<String, Snooze>(), Snoozes.live(snoozes, emptyList(), now + 3_600_000))
  }

  @Test
  fun aTimedSnoozeHoldsWhateverTheItemBecomes() {
    val snoozes = Snoozes.of(listOf(app("web")), now, hour)
    assertEquals(snoozes, Snoozes.live(snoozes, listOf(app("web", health = "Degraded")), now + 1))
  }

  @Test
  fun untilItChangesEndsWhenTheTroubleOrTheSeverityDoes() {
    val snoozes = Snoozes.of(listOf(failing("api"), app("web")), now, null)
    val later = now + Duration.ofDays(30).toMillis()
    // Another reading of the same crash loop, more restarts, and the same app: nothing changed.
    assertEquals(snoozes, Snoozes.live(snoozes, listOf(failing("api", "Error").copy(restarts = 90), app("web")), later))
    // The crash loop became a pull failure; the app went from out of sync to degraded.
    assertEquals(snoozes.filterKeys { it.startsWith("Application") }, Snoozes.live(snoozes, listOf(failing("api", "ImagePullBackOff"), app("web")), later))
    assertEquals(snoozes.filterKeys { it.startsWith("Deployment") }, Snoozes.live(snoozes, listOf(failing("api"), app("web", health = "Degraded")), later))
  }

  @Test
  fun untilItChangesHoldsWhileTheItemIsNotListed() {
    val snoozes = Snoozes.of(listOf(failing("api")), now, null)
    assertEquals(snoozes, Snoozes.live(snoozes, listOf(failing("other")), now + 1))
  }

  @Test
  fun aSeverityChangeAloneEndsUntilItChanges() {
    val expiring = AttentionItem.Certificate("edge", "site", raw("Expires in 3 d, not renewed"), failing = false)
    val snoozes = Snoozes.of(listOf(expiring), now, null)
    assertEquals(snoozes, Snoozes.live(snoozes, listOf(expiring.copy(message = raw("Expires in 2 d, not renewed"))), now + 1))
    assertEquals(emptyMap<String, Snooze>(), Snoozes.live(snoozes, listOf(expiring.copy(message = raw("Expired 1 h ago"), failing = true)), now + 1))
  }

  @Test
  fun snoozedItemsLeaveTheCardsAndTheCount() {
    val items = listOf(failing("a"), failing("b"), failing("c"), failing("d"), app("web"))
    val snoozes = Snoozes.of(listOf(items[4]), now, hour)
    val list = Snoozes.arrange(items, snoozes, now + 1)
    assertEquals(listOf(AttentionEntry.Group(ReasonClass.FAILING, Reason.CRASH, items.take(4))), list.entries)
    assertEquals(4, list.count)
    assertEquals(listOf(items[4] to snoozes.values.single()), list.snoozed)
    // Once the hour has passed it is back.
    assertEquals(5, Snoozes.arrange(items, snoozes, now + 3_600_000).count)
  }

  @Test
  fun aGroupShortOfThreeAfterASnoozeShowsItsItems() {
    val items = listOf(failing("a"), failing("b"), failing("c"))
    val list = Snoozes.arrange(items, Snoozes.of(listOf(items[1]), now, null), now)
    assertEquals(listOf(AttentionEntry.One(items[0]), AttentionEntry.One(items[2])), list.entries)
  }

  @Test
  fun snoozingAGroupSnoozesItsMembers() {
    val items = listOf(failing("a"), failing("b"), failing("c"), app("web"))
    val group = AttentionGroups.entries(items).first() as AttentionEntry.Group
    val list = Snoozes.arrange(items, Snoozes.of(group.items, now, hour), now)
    assertEquals(listOf(AttentionEntry.One(items[3])), list.entries)
    assertEquals(items.take(3), list.snoozed.map { it.first })
    assertEquals(1, list.count)
  }
}
