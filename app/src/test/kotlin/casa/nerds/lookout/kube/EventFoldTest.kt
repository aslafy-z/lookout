package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class EventFoldTest {

  private fun event(
    uid: String,
    reason: String,
    type: String = "Warning",
    objectUid: String = "pod-1",
    count: Int? = null,
    last: String,
  ) =
    KubeEvent(
      metadata = ObjectMeta(name = uid, namespace = "media", uid = uid),
      involvedObject = ObjectReference(kind = "Pod", name = "immich-ml", namespace = "media", uid = objectUid),
      reason = reason,
      message = "msg $uid",
      type = type,
      count = count,
      lastTimestamp = last,
    )

  @Test
  fun keepsTheEventsOfOneObjectAmongThoseOfItsName() {
    val events = listOf(event("a", "Killing", objectUid = "pod-0", last = "2026-12-04T12:00:00Z"), event("b", "Started", objectUid = "pod-1", last = "2026-12-04T13:00:00Z"))
    assertEquals(listOf("b"), EventFold.about(events, "pod-1").map { it.metadata.name })
    assertEquals(emptyList<KubeEvent>(), EventFold.about(events, ""))
  }

  @Test
  fun foldsSameReasonOnSameObjectAndAddsCounts() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "BackOff", count = 3, last = "2026-12-04T13:00:00Z"),
          event("b", "BackOff", count = 4, last = "2026-12-04T14:06:00Z"),
        ),
        warningsOnly = false,
        foldRepeats = true,
      )
    assertEquals(1, rows.size)
    assertEquals(7, rows[0].occurrences)
    assertEquals("msg b", rows[0].message)
  }

  @Test
  fun keepsRowsApartWhenNotFolding() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "BackOff", last = "2026-12-04T13:00:00Z"),
          event("b", "BackOff", last = "2026-12-04T14:06:00Z"),
        ),
        warningsOnly = false,
        foldRepeats = false,
      )
    assertEquals(listOf("b", "a"), rows.map { it.key })
  }

  @Test
  fun warningsOnlyDropsNormalEvents() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "Pulled", type = "Normal", last = "2026-12-04T13:00:00Z"),
          event("b", "BackOff", last = "2026-12-04T13:01:00Z"),
        ),
        warningsOnly = true,
        foldRepeats = true,
      )
    assertEquals(listOf("BackOff"), rows.map { it.reason })
  }

  @Test
  fun newestFirstAcrossObjects() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "FailedScheduling", objectUid = "pod-2", last = "2026-12-04T13:58:00Z"),
          event("b", "BackOff", objectUid = "pod-1", last = "2026-12-04T14:06:00Z"),
        ),
        warningsOnly = false,
        foldRepeats = true,
      )
    assertEquals(listOf("BackOff", "FailedScheduling"), rows.map { it.reason })
  }

  @Test
  fun seriesCountWinsOverDeprecatedCount() {
    val e = event("a", "BackOff", count = 1, last = "2026-12-04T13:00:00Z").copy(series = EventSeries(count = 9))
    assertEquals(9, e.occurrences)
  }
}
