package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.ObjectMeta
import java.time.Instant
import java.net.ConnectException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventsFeedTest {

  private fun event(i: Int, at: Instant?) = KubeEvent(metadata = ObjectMeta(name = "e$i", uid = "e$i"), lastTimestamp = at?.toString())

  @Test
  fun aSmallClusterKeepsEveryEvent() {
    val events = (1..10).map { event(it, Instant.parse("2026-12-06T00:00:00Z").plusSeconds(it.toLong())) }
    assertEquals(events, EventsFeed.newest(events))
  }

  @Test
  fun aBusyClusterKeepsTheNewestOnly() {
    val start = Instant.parse("2026-12-06T00:00:00Z")
    val events = (1..EventsFeed.SNAPSHOT_EVENTS + 500).map { event(it, start.plusSeconds(it.toLong())) } + event(0, null)
    val kept = EventsFeed.newest(events)
    assertEquals(EventsFeed.SNAPSHOT_EVENTS, kept.size)
    assertEquals("e${EventsFeed.SNAPSHOT_EVENTS + 500}", kept.first().metadata.name)
    assertEquals("e501", kept.last().metadata.name)
  }

  @Test
  fun eventsAreOldFromWhenTheyWereLastFollowed() {
    // A watch that ran until it failed: the events were current until then.
    assertEquals(12_000L, lostSince(null, connected = true, listedAt = 10_000, now = 12_000))
    // A Retry that fails again keeps the first time, not the list's.
    assertEquals(12_000L, lostSince(12_000, connected = false, listedAt = 10_000, now = 12_500))
    // Never followed since the list (or the saved snapshot): as old as the list.
    assertEquals(10_000L, lostSince(null, connected = false, listedAt = 10_000, now = 12_000))
    assertEquals(null, lostSince(null, connected = false, listedAt = null, now = 12_000))
  }

  @Test
  fun aListThatAnsweredWithNothingKeptBeforeHasAnswered() {
    // Nothing kept on disk and nothing listed in this process: the first list that answers starts the watch, stale on nothing.
    assertTrue(EventsFeedState(events = emptyList(), connected = true).answered)
    assertTrue(EventsFeedState(problem = ReadFailure.of(ConnectException("Connection refused"))).answered)
    assertTrue(EventsFeedState(events = emptyList(), stale = true, asOf = 10_000).answered)
    // Before the first list answered or failed.
    assertFalse(EventsFeedState(stale = true).answered)
  }
}
