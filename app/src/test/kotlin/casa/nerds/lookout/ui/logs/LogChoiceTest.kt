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
}
