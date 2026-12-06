package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.ObjectMeta
import java.time.Instant
import org.junit.Assert.assertEquals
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
}
