package casa.nerds.lookout.navigation

import casa.nerds.lookout.ui.theme.BackMotion
import casa.nerds.lookout.ui.theme.TurnMotion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTurnTest {

  private val now = PageStack(listOf("now"), "now", emptyList(), back = false, first = true)

  @Test
  fun onlyAStackCutShortIsABack() {
    val pod = now.next(listOf("now", "pod"), "pod", listOf("now"))
    assertFalse(pod.back)
    assertFalse(pod.first)
    assertTrue(pod.next(listOf("now"), "now", emptyList()).back)
    assertFalse("another tab", pod.next(listOf("machines"), "machines", emptyList()).back)
  }

  @Test
  fun aPageSlidesFromWhereItIsToWhereItGoes() {
    val turn = PageTurn.sliding(PagePlace.OUT, PagePlace.REST, cut = null)
    assertEquals(TurnMotion.MS, turn.ms)
    assertEquals(PagePlace.OUT, turn.at(0f))
    assertEquals(PagePlace.REST, turn.at(1f))
    assertTrue("nearly there before the end", turn.at(0.9f).x < 0.002f)
  }

  @Test
  fun aPageSentBackTakesTheTimeItTookSoFar() = runBlocking {
    val opening = PageTurn.sliding(PagePlace.OUT, PagePlace.REST, cut = null)
    opening.clock.snapTo(0.4f)
    assertEquals((TurnMotion.MS * 0.4f).toInt(), PageTurn.sliding(opening.place, PagePlace.OUT, cut = opening).ms)
    assertEquals("covered by another page", TurnMotion.MS, PageTurn.sliding(opening.place, PagePlace.COVERED, cut = opening).ms)
  }

  @Test
  fun aPageLetGoSettlesInWhatRemainsOfTheSwipe() {
    val from = PagePlace(0.3f)
    val left = PageTurn.settling(from, PagePlace.OUT, BackEnding(committed = true, progress = 0.4f, distance = 300f), raised = true)
    assertEquals((BackMotion.SEEK_MS * 0.6f).toInt(), left.ms)
    assertEquals(from, left.at(0f))
    val back = PageTurn.settling(from, PagePlace.REST, BackEnding(committed = false, progress = 0.4f, distance = 300f), raised = true)
    assertEquals((BackMotion.SEEK_MS * 0.4f).toInt(), back.ms)
  }
}
