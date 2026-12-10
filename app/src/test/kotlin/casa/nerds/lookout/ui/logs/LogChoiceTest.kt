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
    assertEquals("istio-proxy", next.containerChoice)
    assertFalse(read)
  }

  @Test
  fun allContainersPickedShowsThemAllAgain() {
    val (next, read) = pod.copy(onlyContainer = "app").choose(null)
    assertTrue(next.all)
    assertNull(next.onlyContainer)
    assertNull(next.containerChoice)
    assertFalse(read)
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
    assertEquals("debugger", next.containerChoice)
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
}
