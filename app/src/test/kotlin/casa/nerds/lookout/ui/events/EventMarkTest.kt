package casa.nerds.lookout.ui.events

import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.navigation.ObjectKey
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventMarkTest {

  private fun row(key: String, pod: String, minute: Int) =
    EventRow(key, "BackOff", "msg", isWarning = true, objectKind = "Pod", objectName = pod, namespace = "media", occurrences = 1, firstSeen = null, lastSeen = Instant.parse("2026-12-04T13:00:00Z").plusSeconds(60L * minute))

  // Newest first, as the list shows them: two events of pod a around one of pod b.
  private val rows = listOf(row("a2", "a", 3), row("b1", "b", 2), row("a1", "a", 1))
  private val podA = listOf(ObjectKey("Pod", "media", "a").toString())

  @Test
  fun theTappedEventStaysMarkedBesideItsObject() {
    assertEquals("a1", markedRow(rows, podA, tapped = "a1"))
  }

  @Test
  fun withoutATapTheNewestEventOfTheObjectIsMarked() {
    assertEquals("a2", markedRow(rows, podA, tapped = null))
  }

  @Test
  fun aTapOnAnotherObjectsEventMarksTheNewestOfThePageShown() {
    // The page beside the list changed without a tap here (Back, a page at rest, a link).
    assertEquals("a2", markedRow(rows, podA, tapped = "b1"))
  }

  @Test
  fun aTappedEventGoneFromTheListGivesWayToTheNewest() {
    assertEquals("a2", markedRow(rows, podA, tapped = "a0"))
  }

  @Test
  fun aTapOpensTheObjectInItsGroup() {
    val service = row("s", "web", 1).copy(objectKind = "Service")
    assertEquals(ObjectKey("Service", "media", "web"), target(service))
    assertEquals(ObjectKey("Service", "media", "web", "serving.knative.dev"), target(service.copy(objectGroup = "serving.knative.dev")))
    // A Node has no namespace; the Node of a storage system lives in one.
    val node = row("n", "w-1", 1).copy(objectKind = "Node")
    assertEquals(ObjectKey("Node", null, "w-1"), target(node))
    assertEquals(ObjectKey("Node", "media", "w-1", "longhorn.io"), target(node.copy(objectGroup = "longhorn.io")))
  }

  @Test
  fun nothingIsMarkedWithoutAPageBeside() {
    assertNull(markedRow(rows, emptyList(), tapped = "a1"))
  }
}
