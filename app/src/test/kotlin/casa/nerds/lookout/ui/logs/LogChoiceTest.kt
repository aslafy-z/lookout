package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogChoiceTest {

  private val pod = LogsUiState(all = true, allContainers = listOf("app", "istio-proxy"), container = "app", follow = true, restarted = setOf("app"))

  @Test
  fun aContainerPickedFromAllIsShownAloneWithoutReadingAgain() {
    val (next, read) = pod.choose("istio-proxy")
    assertTrue(next.all)
    assertEquals("istio-proxy", next.onlyContainer)
    assertEquals("istio-proxy", next.shownContainer)
    assertFalse(read)
  }

  @Test
  fun allContainersPickedShowsThemAllAgain() {
    val (next, read) = pod.copy(onlyContainer = "app").choose(null)
    assertTrue(next.all)
    assertNull(next.onlyContainer)
    assertNull(next.shownContainer)
    assertFalse(read)
  }

  @Test
  fun liveShowsEveryPodAgainAfterTheOneTheLogOpenedOn() {
    val previous = pod.copy(previous = true, follow = false, onlyPod = "web-a")
    val live = previous.toLive(opened = "web-a")
    assertNull(live.onlyPod)
    assertTrue(live.follow)
    assertFalse(live.previous)
    assertEquals("one picked stays", "web-a", previous.toLive(opened = null).onlyPod)
  }

  @Test
  fun allContainersPickedFromOneReadsThemAll() {
    val (next, read) = pod.copy(all = false, container = "app").choose(null)
    assertTrue(next.all)
    assertTrue(read)
  }

  @Test
  fun aContainerAllLeavesOutIsReadAlone() {
    // A debug container is not read with the others.
    val (next, read) = pod.choose("debugger")
    assertFalse(next.all)
    assertEquals("debugger", next.container)
    assertEquals("debugger", next.shownContainer)
    assertTrue(read)
  }

  @Test
  fun allContainersFromADebugContainerReadAloneReadsThemAll() {
    // The second tap on its filled chip: the debug container is left out again.
    val (next, read) = pod.copy(all = false, container = "debugger").choose(null)
    assertTrue(next.all)
    assertNull(next.onlyContainer)
    assertEquals(listOf("app", "istio-proxy"), next.read)
    assertTrue(read)
  }

  @Test
  fun readingOneContainerAnotherIsReadInstead() {
    val (next, read) = pod.copy(all = false).choose("istio-proxy")
    assertFalse(next.all)
    assertEquals("istio-proxy", next.container)
    assertTrue(read)
  }

  @Test
  fun thePreviousRunIsOneTapAwayWhicheverContainerIsRead() {
    // The proxy never ran before, the app did: read alone or shown alone, the proxy gives way.
    val alone = pod.copy(all = false, container = "istio-proxy")
    assertEquals(listOf("app"), alone.ranBefore)
    val next = alone.toPrevious()
    assertTrue(next.previous)
    assertFalse(next.follow)
    assertTrue("app" in next.read)
    assertNull(pod.copy(onlyContainer = "istio-proxy").toPrevious().onlyContainer)
    // The one that ran before stays the one shown.
    assertEquals("app", pod.copy(onlyContainer = "app").toPrevious().onlyContainer)
    assertEquals("app", pod.copy(all = false, container = "app").toPrevious().container)
    // One All containers leaves out (a debug one) is read alone.
    val debug = alone.copy(allContainers = listOf("istio-proxy"))
    assertEquals(listOf("app"), debug.toPrevious().read)
  }

  @Test
  fun aRestartMarkerOpensThatContainersPreviousRunInAPod() {
    val next = pod.previousOf(pod = "web-0", container = "app", tagged = false)!!
    assertTrue(next.previous)
    assertFalse(next.follow)
    assertEquals("app", next.onlyContainer)
    // A pod's lines carry no pod: showing one alone would hide them all.
    assertNull(next.onlyPod)
  }

  @Test
  fun aRestartMarkerOfAWorkloadShowsItsPodAlone() {
    val workload = pod.copy(all = false, container = "app", pods = listOf("web-a", "web-b"), allPods = listOf("web-a", "web-b"))
    // Reading one container, the marker names none: it is the one read.
    val next = workload.previousOf(pod = "web-b", container = null, tagged = true)!!
    assertTrue(next.previous)
    assertEquals("app", next.container)
    assertEquals("web-b", next.onlyPod)
  }

  @Test
  fun aMarkerOfAContainerWithoutARunBeforeOpensNothing() {
    assertNull(pod.previousOf(pod = "web-0", container = "istio-proxy", tagged = false))
  }

  @Test
  fun onlyTheNewestRestartOfAContainerOpensItsRunBefore() {
    val at = java.time.Instant.parse("2026-12-10T08:00:00Z")
    val fifth = LogMarker.line("web-a", LogMarker.Restarted(5), at, "app")
    val sixth = LogMarker.line("web-a", LogMarker.Restarted(6), at.plusSeconds(60), "app")
    val other = LogMarker.line("web-b", LogMarker.Restarted(2), at, "app")
    val sidecar = LogMarker.line("web-a", LogMarker.Restarted(1), at, "proxy")
    val joined = LogMarker.line("web-c", LogMarker.Joined, at)
    assertEquals(setOf(sixth.seq, other.seq, sidecar.seq), LogMarker.newestRestarts(listOf(fifth, other, sidecar, joined, sixth)))
  }
}
