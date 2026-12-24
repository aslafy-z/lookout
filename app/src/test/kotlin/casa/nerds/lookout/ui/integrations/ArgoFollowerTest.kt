package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.ArgoWrites
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the page of an Argo CD app follows where the credentials may not watch it: it is read again every second. */
@OptIn(ExperimentalCoroutinesApi::class)
class ArgoFollowerTest {

  private val json = Json { ignoreUnknownKeys = true }
  private val t0 = Instant.parse("2026-12-22T10:00:00Z")

  /** An app with auto-sync, compared last at [compared]; [asked] while a refresh is, its operation begun at [started] in [phase], ended at [finished]. */
  private fun app(sync: String, compared: String, asked: Boolean = false, started: String? = null, phase: String = "Running", finished: String? = null, health: String = "Healthy"): ArgoApp =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"shop","namespace":"argocd","annotations":{${if (asked) "\"${ArgoProgress.REFRESH}\":\"normal\"" else ""}}},"spec":{"syncPolicy":{"automated":{}}},""" +
        """"status":{"reconciledAt":"$compared","sync":{"status":"$sync"},"health":{"status":"$health"}${started?.let { ""","operationState":{"phase":"$phase","startedAt":"$it"${finished?.let { f -> ""","finishedAt":"$f"""" }.orEmpty()}}""" }.orEmpty()}}}""",
    )

  /** The page: [cluster] gives the app at a second of the test, and each read of it is told to the follower. */
  private class Page(scope: TestScope, start: Instant, private val cluster: (second: Long) -> ArgoApp) {
    var reads = 0

    /** Off once the app is gone: a read finds nothing to tell the follower. */
    var answers = true
    private val now = { scope.testScheduler.currentTime / 1_000 }
    val follower: ArgoFollower =
      ArgoFollower(scope.backgroundScope, watch = { null }, reread = { read() }, gap = 1_000, clock = { start.plusMillis(scope.testScheduler.currentTime) })

    fun read() {
      reads++
      if (answers) follower.saw(cluster(now()))
    }

    init {
      read()
      scope.backgroundScope.launch { follower.live.collect {} }
    }
  }

  @Test
  fun theSyncAfterALongRefreshIsSeen() = runTest {
    val before = app("OutOfSync", "2026-12-22T09:00:00Z")
    val page =
      Page(this, t0) { s ->
        when {
          s < 30 -> if (s == 0L) before else before.copy(metadata = app("OutOfSync", "2026-12-22T09:00:00Z", asked = true).metadata)
          s < 40 -> app("OutOfSync", "2026-12-22T10:00:30Z")
          else -> app("OutOfSync", "2026-12-22T10:00:30Z", started = "2026-12-22T10:00:40Z")
        }
      }
    runCurrent()
    page.follower.refreshAsked(hard = false)
    // The wait for the sync counts from the end of the refresh, 30 s after it was asked.
    advanceTimeBy(42_000)
    assertEquals(Instant.parse("2026-12-22T10:00:40Z"), page.follower.follow.value.followed)
    assertFalse("auto-sync started it", page.follower.follow.value.askedHere)
  }

  @Test
  fun anAppDeletedDuringItsSyncIsNotReadForEver() = runTest {
    val page = Page(this, t0) { app("OutOfSync", "2026-12-22T09:00:00Z", started = "2026-12-22T09:59:00Z") }
    runCurrent()
    advanceTimeBy(5_000)
    val reads = page.reads
    assertTrue("read while it runs: $reads", reads > 3)
    page.answers = false
    page.follower.ended()
    advanceTimeBy(60_000)
    assertTrue("read on: ${page.reads}", page.reads <= reads + 2)
    assertNull(page.follower.follow.value.followed)
  }

  @Test
  fun aRefreshThatFindsNothingEndsWithIt() = runTest {
    val page = Page(this, t0) { s -> app("Synced", if (s < 5) "2026-12-22T09:00:00Z" else "2026-12-22T10:00:05Z", asked = s in 1..4) }
    runCurrent()
    page.follower.refreshAsked(hard = false)
    advanceTimeBy(10_000)
    val done = page.reads
    assertTrue("read while it went on: $done", done >= 5)
    advanceTimeBy(60_000)
    assertEquals("back to the page's own poll", done, page.reads)
    assertNull(page.follower.follow.value.followed)
  }

  @Test
  fun aRefreshNothingIsReadAfterIsNotFollowedForEver() = runTest {
    // Offline: the page shows the app it had.
    val page = Page(this, t0) { app("Synced", "2026-12-22T09:00:00Z") }
    runCurrent()
    page.follower.refreshAsked(hard = false)
    advanceTimeBy(ArgoProgress.REFRESH_WAIT.toMillis() + 5_000)
    val reads = page.reads
    advanceTimeBy(60_000)
    assertEquals(reads, page.reads)
  }

  @Test
  fun aSyncAskedAfterAnotherEndedIsToldAsItsOwn() = runTest {
    val page = Page(this, t0) { s -> if (s < 3) app("OutOfSync", "2026-12-22T09:00:00Z", started = "2026-12-22T08:00:00Z", phase = "Succeeded") else app("Synced", "2026-12-22T10:00:03Z", started = "2026-12-22T10:00:03Z", phase = "Succeeded") }
    runCurrent()
    page.follower.syncAsked()
    page.read()
    assertNull("the one that ended before is another", page.follower.follow.value.followed)
    advanceTimeBy(3_100)
    page.read()
    assertEquals(Instant.parse("2026-12-22T10:00:03Z"), page.follower.follow.value.followed)
    assertTrue(page.follower.follow.value.askedHere)
  }

  @Test
  fun anAppIsReadOnAfterItsSyncUntilItSettles() = runTest {
    val start = "2026-12-22T10:00:00Z"
    val end = "2026-12-22T10:00:05Z"
    val page =
      Page(this, t0) { s ->
        when {
          s < 5 -> app("OutOfSync", "2026-12-22T09:00:00Z", started = start)
          // Argo CD has not compared the app since its sync ended: the health is the one before it.
          s < 8 -> app("OutOfSync", "2026-12-22T09:00:00Z", started = start, phase = "Succeeded", finished = end)
          s < 30 -> app("Synced", "2026-12-22T10:00:08Z", started = start, phase = "Succeeded", finished = end, health = "Progressing")
          else -> app("Synced", "2026-12-22T10:00:08Z", started = start, phase = "Succeeded", finished = end, health = "Degraded")
        }
      }
    runCurrent()
    advanceTimeBy(25_000)
    assertTrue("read on after the sync: ${page.reads}", page.reads > 20)
    advanceTimeBy(8_000)
    val settled = page.reads
    advanceTimeBy(60_000)
    assertEquals("back to the page's own poll", settled, page.reads)
  }

  @Test
  fun aSyncNothingIsComparedAfterIsNotFollowedForEver() = runTest {
    val page = Page(this, t0) { s -> if (s < 5) app("OutOfSync", "2026-12-22T09:00:00Z", started = "2026-12-22T10:00:00Z") else app("OutOfSync", "2026-12-22T09:00:00Z", started = "2026-12-22T10:00:00Z", phase = "Succeeded", finished = "2026-12-22T10:00:05Z") }
    runCurrent()
    advanceTimeBy(20_000)
    assertTrue("the page waits for the comparison", page.follower.following.value)
    advanceTimeBy(40_000)
    assertFalse("the page tells that it no longer waits", page.follower.following.value)
    val reads = page.reads
    advanceTimeBy(60_000)
    assertEquals(reads, page.reads)
  }

  @Test
  fun onlyARefreshASyncAndARollbackAreFollowed() = runTest {
    val page = Page(this, t0) { app("Synced", "2026-12-22T09:00:00Z") }
    assertTrue(page.follower.sent(ArgoWrites.Refresh("argocd", "shop", hard = true)))
    assertEquals(true, page.follower.follow.value.refresh?.hard)
    assertTrue(page.follower.sent(ArgoWrites.Sync("argocd", "shop", null)))
    assertTrue(page.follower.sent(ArgoWrites.Rollback("argocd", "shop", 3, "abc")))
    assertFalse(page.follower.sent(ArgoWrites.Terminate("argocd", "shop")))
  }

  /** The health the line of a sync tells at each of [reads] (seconds), the app being in [health] at each second; the sync ran from 0 to 5 s. */
  private fun TestScope.told(reads: List<Long>, health: (second: Long) -> String): List<String?> {
    fun at(s: Long) =
      if (s < 5) app("OutOfSync", "2026-12-22T09:00:00Z", started = "2026-12-22T10:00:00Z")
      else app("Synced", t0.plusSeconds(s).toString(), started = "2026-12-22T10:00:00Z", phase = "Succeeded", finished = "2026-12-22T10:00:05Z", health = health(s))
    val page = Page(this, t0, ::at)
    runCurrent()
    return reads.map { s ->
      advanceTimeBy(s * 1_000 - testScheduler.currentTime + 1)
      page.read()
      ArgoProgress.told(at(s), page.follower.follow.value, t0.plusSeconds(s))?.health
    }
  }

  @Test
  fun anAppThatBreaksLongAfterItsSyncIsNotPutOnTheSync() = runTest {
    assertEquals(listOf("Healthy", "Healthy", "Healthy"), told(listOf(10, 1_200, 3_600)) { s -> if (s < 1_000) "Healthy" else if (s < 3_000) "Progressing" else "Degraded" })
  }

  @Test
  fun anAppThatBreaksRightAfterItsSyncIsPutOnIt() = runTest {
    // Argo CD can say Healthy before the controllers have touched what the sync applied. Mended later, it is told as mended.
    assertEquals(listOf("Healthy", "Progressing", "Degraded", "Healthy"), told(listOf(10, 60, 900, 3_600)) { s -> if (s < 30) "Healthy" else if (s < 600) "Progressing" else if (s < 3_000) "Degraded" else "Healthy" })
  }
}
