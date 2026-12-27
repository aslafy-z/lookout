package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.text.raw
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test

class SnoozeTest {

  private val now = 1_800_000_000_000L
  private val hour = Duration.ofHours(1)

  private fun failing(name: String, reason: String = "CrashLoopBackOff") = AttentionItem.FailingWorkload(WorkloadRef("Deployment", "media", name), reason, 3, emptyList())

  private fun app(name: String, sync: String = "OutOfSync", health: String = "Healthy") = ArgoModule.item(name, "argo", sync, health)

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

  private fun unreadable(name: String, condition: String = "ComparisonError", message: String = "failed to resolve revision", health: String = "Healthy") =
    ArgoModule.item(name, "argo", "Unknown", health, condition, message)

  @Test
  fun aWorkloadThatWaitsForAPersonBringsItsMachineBack() {
    fun machine(vararg held: HeldPods) = AttentionItem.NodeNotReady(KubeNode(NodeMeta(name = "n1")), held = held.toList())
    val web = HeldPods(WorkloadRef("Deployment", "shop", "web"), listOf("web-a"))
    val db = HeldPods(WorkloadRef("StatefulSet", "shop", "db"), listOf("db-0"), blocked = true)
    for (duration in listOf(hour, null)) {
      val snoozes = Snoozes.of(listOf(machine()), now, duration)
      assertEquals(snoozes, Snoozes.live(snoozes, listOf(machine(web)), now + 1))
      assertEquals(emptyMap<String, Snooze>(), Snoozes.live(snoozes, listOf(machine(web, db)), now + 1))
      // It was there when the machine was snoozed.
      val known = Snoozes.of(listOf(machine(db)), now, duration)
      assertEquals(known, Snoozes.live(known, listOf(machine(web, db)), now + 1))
    }
  }

  @Test
  fun anArgoAppIsSnoozedByAppAndTrouble() {
    val slow = ArgoModule.item("roll", "argo", "Synced", "Progressing", progressingSince = "2026-12-02T08:00:00Z")
    val blind = ArgoModule.item("blind", "argo", "Synced", "Unknown")
    val snoozes = Snoozes.of(listOf(unreadable("dns"), slow, blind), now, null)
    assertEquals(
      mapOf("Application|argo|dns|gitops" to Snooze(null, "WARN|ComparisonError"), "Application|argo|roll|gitops" to Snooze(null, "WARN|progressing"), "Application|argo|blind|gitops" to Snooze(null, "WARN|health-unknown")),
      snoozes,
    )
    // Another message of the same error, another app with that error: nothing changed for dns.
    assertEquals(snoozes, Snoozes.live(snoozes, listOf(unreadable("dns", message = "repository not found"), unreadable("other"), slow, blind), now + 1))
    // Another error, the same error on an app now degraded, and an error on an app that was only slow: each is back.
    assertEquals(snoozes - "Application|argo|dns|gitops", Snoozes.live(snoozes, listOf(unreadable("dns", condition = "InvalidSpecError")), now + 1))
    assertEquals(snoozes - "Application|argo|dns|gitops", Snoozes.live(snoozes, listOf(unreadable("dns", health = "Degraded")), now + 1))
    assertEquals(snoozes - "Application|argo|roll|gitops", Snoozes.live(snoozes, listOf(ArgoModule.item("roll", "argo", "Synced", "Progressing", "SyncError", progressingSince = "2026-12-02T08:00:00Z")), now + 1))
    assertEquals(snoozes - "Application|argo|blind|gitops", Snoozes.live(snoozes, listOf(ArgoModule.item("blind", "argo", "OutOfSync", "Unknown")), now + 1))
  }

  @Test
  fun snoozingAGroupOfArgoAppsLeavesTheOtherTroublesListed() {
    val errors = listOf("a", "b", "c").map { unreadable(it) }
    val other = ArgoModule.item("blind", "argo", "Synced", "Unknown")
    val group = AttentionGroups.entries(errors + other).first() as AttentionEntry.Group
    val list = Snoozes.arrange(errors + other, Snoozes.of(group.items, now, hour), now)
    assertEquals(listOf(AttentionEntry.One(other)), list.entries)
    assertEquals(errors, list.snoozed.map { it.first })
  }

  @Test
  fun untilItChangesHoldsWhileTheItemIsNotListed() {
    val snoozes = Snoozes.of(listOf(failing("api")), now, null)
    assertEquals(snoozes, Snoozes.live(snoozes, listOf(failing("other")), now + 1))
  }

  @Test
  fun aSeverityChangeAloneEndsUntilItChanges() {
    val expiring = CertManagerModule.item("edge", "site", raw("Expires in 3 d, not renewed"), failing = false)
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

  @Test
  fun aCriticalAlertThatStartsOnASnoozedItemBringsItBack() {
    val item = failing("api")
    val key = item.id.key
    for (duration in listOf(hour, null)) {
      val snoozes = Snoozes.of(listOf(item), now, duration, mapOf(key to listOf("PodCrashLooping")))
      // The alert set aside with the item, whether it fires still or not.
      assertEquals(snoozes, Snoozes.live(snoozes, listOf(item), now + 1, mapOf(key to listOf("PodCrashLooping"))))
      assertEquals(snoozes, Snoozes.live(snoozes, listOf(item), now + 1))
      // Another one: it is folded into the item, which has to show for anyone to read it.
      val on = mapOf(key to listOf("PodCrashLooping", "ErrorBudgetBurn"))
      assertEquals(emptyMap<String, Snooze>(), Snoozes.live(snoozes, listOf(item), now + 1, on))
      assertEquals(1, Snoozes.arrange(listOf(item), snoozes, now + 1, alertsOn = on).count)
    }
    // A snooze kept from an earlier version does not know which alerts it set aside.
    val old = Snoozes.of(listOf(item), now, hour)
    assertEquals(old, Snoozes.live(old, listOf(item), now + 1, mapOf(key to listOf("ErrorBudgetBurn"))))
  }

  @Test
  fun aMachineThatRebootsComesAfterTheCardsAndIsNotCounted() {
    val reboot = TalosItem.Rebooting("worker-1", "10.0.0.5", "2026-12-24T10:00:00Z")
    val broken = failing("api")
    val list = Snoozes.arrange(listOf(broken, reboot), emptyMap(), now)
    assertEquals(listOf(AttentionEntry.One(broken)), list.entries)
    assertEquals(1, list.count)
    assertEquals(listOf(AttentionEntry.One(reboot)), list.underWay)
  }
}
