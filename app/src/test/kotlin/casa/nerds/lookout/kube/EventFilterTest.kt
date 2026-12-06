package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EventFilterTest {

  private fun row(key: String, reason: String, kind: String? = "Pod", name: String? = "web-1", namespace: String? = "shop", message: String = "") =
    EventRow(key, reason, message, isWarning = true, objectKind = kind, objectName = name, namespace = namespace, occurrences = 1, firstSeen = null, lastSeen = null)

  private val rows =
    listOf(
      row("a", "BackOff", message = "Back-off restarting failed container app"),
      row("b", "BackOff", name = "web-2", message = "Back-off pulling image \"registry.example/shop:1.2\""),
      row("c", "FailedScheduling", name = "batch-7", namespace = "jobs", message = "0/3 nodes are available: 3 Insufficient memory."),
      row("d", "FailedMount", name = "db-0", namespace = "data", message = "MountVolume.SetUp failed for volume \"pvc-1\""),
      row("e", "NodeNotReady", kind = "Node", name = "worker-2", namespace = null, message = "Node worker-2 status is now: NodeNotReady"),
      row("f", "FailedCreate", kind = "ReplicaSet", name = "web-6c9", message = "Error creating: pods \"web-6c9-\" is forbidden: exceeded quota"),
    )

  private val index = EventIndex(rows)

  @Test
  fun chipsAreTheMostFrequentFirstThenByName() {
    assertEquals(listOf(EventChip("shop", 3), EventChip("data", 1), EventChip("jobs", 1)), index.chips.namespaces)
    assertEquals(listOf(EventChip("Pod", 4), EventChip("Node", 1), EventChip("ReplicaSet", 1)), index.chips.kinds)
    assertEquals(EventChip("BackOff", 2), index.chips.reasons.first())
    assertEquals(listOf("FailedCreate", "FailedMount", "FailedScheduling", "NodeNotReady"), index.chips.reasons.drop(1).map { it.value })
  }

  @Test
  fun aRowWithoutANamespaceOrAKindOffersNoChip() {
    val chips = EventIndex(listOf(row("a", "Rebooted", kind = null, name = null, namespace = null))).chips
    assertEquals(emptyList<EventChip>(), chips.namespaces)
    assertEquals(emptyList<EventChip>(), chips.kinds)
    assertEquals(listOf(EventChip("Rebooted", 1)), chips.reasons)
  }

  @Test
  fun anEmptyQueryKeepsTheRowsAsTheyAre() {
    assertSame(rows, index.filter(EventQuery()))
    assertSame(rows, index.filter(EventQuery(text = "  ")))
    assertTrue(EventQuery().isEmpty)
  }

  @Test
  fun valuesOfOneKindAddUpAndKindsNarrowEachOther() {
    assertEquals(listOf("c", "d"), index.filter(EventQuery(namespaces = setOf("jobs", "data"))).map { it.key })
    assertEquals(listOf("a", "b"), index.filter(EventQuery(namespaces = setOf("shop"), kinds = setOf("Pod"))).map { it.key })
    assertEquals(listOf("f"), index.filter(EventQuery(namespaces = setOf("shop"), reasons = setOf("FailedCreate", "FailedMount"))).map { it.key })
    assertEquals(emptyList<String>(), index.filter(EventQuery(namespaces = setOf("jobs"), kinds = setOf("Node"))).map { it.key })
  }

  @Test
  fun aNamespaceChipLeavesOutClusterScopedObjects() {
    assertEquals(listOf("e"), index.filter(EventQuery(kinds = setOf("Node"))).map { it.key })
    assertTrue(index.filter(EventQuery(namespaces = setOf("shop", "jobs", "data"))).none { it.key == "e" })
  }

  @Test
  fun textIsLookedForInTheMessageTheObjectAndTheReasonWhateverTheCase() {
    assertEquals(listOf("c"), index.filter(EventQuery(text = "insufficient MEMORY")).map { it.key })
    assertEquals(listOf("b"), index.filter(EventQuery(text = "web-2")).map { it.key })
    assertEquals(listOf("e"), index.filter(EventQuery(text = "node/worker")).map { it.key })
    assertEquals(listOf("d"), index.filter(EventQuery(text = "failedmount")).map { it.key })
  }

  @Test
  fun everyWordOfTheTextMustBeThere() {
    assertEquals(listOf("b"), index.filter(EventQuery(text = "back-off image")).map { it.key })
    assertEquals(listOf("a", "b"), index.filter(EventQuery(text = " back-off ")).map { it.key })
    assertEquals(emptyList<String>(), index.filter(EventQuery(text = "back-off quota")).map { it.key })
  }

  @Test
  fun textAndChipsCombine() {
    assertEquals(listOf("a"), index.filter(EventQuery(reasons = setOf("BackOff"), text = "container")).map { it.key })
    assertEquals(emptyList<String>(), index.filter(EventQuery(namespaces = setOf("jobs"), text = "container")).map { it.key })
  }

  @Test
  fun theFirstChipsShowAndTheOthersAreCounted() {
    val chips = List(9) { EventChip("r$it", 9 - it) }
    val (shown, more) = EventIndex.shown(chips, emptySet(), limit = 6)
    assertEquals(listOf("r0", "r1", "r2", "r3", "r4", "r5"), shown.map { it.value })
    assertEquals(3, more)
    assertEquals(chips to 0, EventIndex.shown(chips, emptySet(), limit = Int.MAX_VALUE))
    assertEquals(chips.take(2) to 0, EventIndex.shown(chips.take(2), emptySet(), limit = 6))
  }

  @Test
  fun aChosenChipShowsEvenBeyondTheFirstOnesOrOnceGone() {
    val chips = List(9) { EventChip("r$it", 9 - it) }
    val (shown, more) = EventIndex.shown(chips, setOf("r1", "r8", "left"), limit = 6)
    assertEquals(listOf("r0", "r1", "r2", "r3", "r4", "r5", "r8", "left"), shown.map { it.value })
    assertEquals(EventChip("left", 0), shown.last())
    assertEquals(2, more)
  }
}
