package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JustBeforeTest {
  private val now = Instant.parse("2026-12-25T02:20:00Z")
  private val web = WorkloadRef("Deployment", "shop", "web")

  private fun change(name: String, at: String) = Change("Application", "argoproj.io", "argocd", name, raw("synced"), Instant.parse(at))

  private fun notReady(since: String) = AttentionItem.NotReadyWorkload(web, listOf("web-1"), since)

  @Test
  fun whatWasChangedInTheHourBeforeAFailureIsTold() {
    val changes = listOf(change("old", "2026-12-25T00:59:00Z"), change("gateway", "2026-12-25T01:30:00Z"), change("web", "2026-12-25T02:08:00Z"), change("after", "2026-12-25T02:16:00Z"))
    val told = JustBefore.of(listOf(notReady("2026-12-25T02:05:00Z")), changes, now)
    assertEquals(listOf("web", "gateway"), told.shown.map { it.name })
    assertEquals(0, told.more)
  }

  @Test
  fun aWorkloadThatCrashesCountsFromItsFirstCrash() {
    val crashed = PodMeta(name = "web-1", namespace = "shop", creationTimestamp = "2026-12-25T02:10:00Z")
    val item = AttentionItem.FailingWorkload(web, "CrashLoopBackOff", 3, listOf(KubePod(crashed)))
    assertEquals(listOf("web"), JustBefore.of(listOf(item), listOf(change("web", "2026-12-25T02:10:30Z"), change("other", "2026-12-24T20:00:00Z")), now).shown.map { it.name })
  }

  @Test
  fun nothingIsToldOfAFailureOfDaysNorWithoutOne() {
    val old = "2026-12-20T02:05:00Z"
    assertTrue(JustBefore.of(listOf(notReady(old)), listOf(change("web", "2026-12-20T02:00:00Z")), now).isEmpty)
    val lately = listOf(change("web", now.minus(Duration.ofMinutes(5)).toString()))
    assertTrue(JustBefore.of(emptyList(), lately, now).isEmpty)
    assertTrue("a cordon is no failure", JustBefore.of(listOf(AttentionItem.NodeCordoned("node-a", now.toString())), lately, now).isEmpty)
  }

  @Test
  fun aLongListIsCut() {
    val changes = (0..4).map { change("app-$it", "2026-12-25T02:0$it:00Z") }
    val told = JustBefore.of(listOf(notReady("2026-12-25T02:05:00Z")), changes, now)
    assertEquals(listOf("app-4", "app-3", "app-2"), told.shown.map { it.name })
    assertEquals(2, told.more)
  }
}
