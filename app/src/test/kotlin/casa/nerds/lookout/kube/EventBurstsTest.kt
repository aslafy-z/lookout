package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventBurstsTest {

  private fun row(name: String?, minute: Int, message: String = "Node is not ready", kind: String = "Pod", namespace: String? = "shop", warning: Boolean = true) =
    EventRow("$kind/$name/$minute/$message", "NodeNotReady", message, isWarning = warning, objectKind = kind, objectName = name, namespace = namespace, occurrences = 1, firstSeen = null, lastSeen = Instant.parse("2026-12-25T01:00:00Z").plusSeconds(60L * minute))

  private fun names(lines: List<EventLine>): List<List<String?>> = lines.map { line -> line.rows.map { it.objectName } }

  @Test
  fun theSameWordsOfManyObjectsAreOneLine() {
    val rows = listOf(row("a", 9), row("other", 8, message = "Killing"), row("b", 8, namespace = "media"), row("c", 7))
    val lines = EventBursts.lines(rows, fold = true)
    assertEquals(listOf(listOf("a", "b", "c"), listOf("other")), names(lines))
    assertEquals(setOf("shop", "media"), lines[0].namespaces)
    assertEquals("a", lines[0].newest.objectName)
    assertEquals(listOf(true, false), lines.map { it.ofMany })
    // One row a line when the repeats are not folded.
    assertEquals(rows.map { listOf(it.objectName) }, names(EventBursts.lines(rows, fold = false)))
  }

  @Test
  fun twoObjectsKeepALineEachInTheirPlace() {
    val rows = listOf(row("a", 9), row("other", 8, message = "Killing"), row("b", 7))
    assertEquals(listOf(listOf("a"), listOf("other"), listOf("b")), names(EventBursts.lines(rows, fold = true)))
  }

  @Test
  fun theSameWordsSaidLaterAreABurstOfTheirOwn() {
    val early = listOf(row("a", 3), row("b", 2), row("c", 0))
    val late = listOf(row("d", 40), row("e", 38), row("f", 34))
    val lines = EventBursts.lines(late + early, fold = true)
    assertEquals(listOf(listOf("d", "e", "f"), listOf("a", "b", "c")), names(lines))
    assertEquals(2, lines.map { it.key }.toSet().size)
    // A new burst leaves the first the key it had, so what is unfolded stays so.
    assertEquals(EventBursts.lines(early, fold = true).single().key, lines[1].key)
  }

  @Test
  fun aBurstGoesOnWhileEachIsNearTheNext() {
    val rows = (12 downTo 0 step 4).map { row("p$it", it) }
    val line = EventBursts.lines(rows, fold = true).single()
    assertEquals("its length is told", Duration.ofMinutes(12), line.span)
    assertNull("a moment is not", EventBursts.lines(listOf(row("a", 5), row("b", 3), row("c", 0)), fold = true).single().span)
  }

  @Test
  fun aPodMadeAgainUnderItsNameIsOneObject() {
    val again = listOf(row("db-0", 9), row("db-0", 8), row("db-0", 7))
    assertEquals(3, EventBursts.lines(again, fold = true).size)
    val line = EventBursts.lines(again + row("db-1", 6) + row("db-0", 5, namespace = "media"), fold = true).single()
    assertEquals(3, line.objects)
    assertEquals(5, line.rows.size)
  }

  @Test
  fun anotherKindAWarningOrNoObjectIsAnotherLine() {
    val rows = listOf(row("a", 5), row("b", 5), row("c", 5, kind = "Job"), row("d", 5, warning = false))
    assertEquals(4, EventBursts.lines(rows, fold = true).size)
    assertEquals(3, EventBursts.lines(listOf(row(null, 5), row(null, 4), row(null, 3)), fold = true).size)
  }
}
