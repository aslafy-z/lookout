package casa.nerds.lookout.navigation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.test.platform.app.InstrumentationRegistry
import casa.nerds.lookout.ui.theme.BackMotion
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The pages of the back stack under a finger that goes back at any moment, the frames told one by one. */
class PageDisplayTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private data class Page(val n: Int) : NavKey

  private val stack = mutableStateListOf<NavKey>(Page(0))
  private val finger = DirectNavigationEventInput()
  private var next = 1
  private val width by lazy { rule.onRoot().fetchSemanticsNode().size.width.toFloat() }

  @Before
  fun setup() {
    rule.mainClock.autoAdvance = false
    rule.setContent {
      LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher.let { dispatcher -> LaunchedEffect(dispatcher) { dispatcher.addInput(finger) } }
      LookoutTheme(dark = true) {
        val entries = rememberDecoratedNavEntries(stack, emptyList()) { key -> NavEntry(key) { Box(Modifier.fillMaxSize().testTag(key.toString())) } }
        PageDisplay(entries, SinglePaneSceneStrategy(), onBack = { stack.removeAt(stack.lastIndex) })
      }
    }
    frames(60)
  }

  private fun frames(count: Int) = repeat(count) { rule.mainClock.advanceTimeByFrame() }

  private fun push() = rule.runOnUiThread { stack += Page(next++) }

  /** Where each page of the window stands, px from the left. */
  private fun places(): Map<Int, Float> =
    (maxOf(0, next - 12) until next).plus(stack.map { (it as Page).n }).distinct().mapNotNull { n -> rule.onAllNodesWithTag(Page(n).toString()).fetchSemanticsNodes().singleOrNull()?.let { n to it.positionInRoot.x } }.toMap()

  private fun event(edge: Int, travel: Float) =
    NavigationEvent(swipeEdge = edge, progress = travel / width, touchX = if (edge == NavigationEvent.EDGE_RIGHT) width - travel else travel, touchY = 0f)

  private fun top(back: Int = 0) = (stack[stack.lastIndex - back] as Page).n

  private fun assertAtRest(told: String) = assertEquals(told, mapOf(top() to 0f), places())

  private fun assertUnderTheFinger(told: String, edge: Int, travel: Float) {
    val gone = BackFrames.distance(travel, edge == NavigationEvent.EDGE_RIGHT)
    val places = places()
    assertEquals(told, setOf(top(1), top()), places.keys)
    assertEquals("$told, the page Back leaves", gone, places.getValue(top()), 1.5f)
    assertEquals("$told, the page under", -width * BackMotion.PARALLAX * (1f - gone / width), places.getValue(top(1)), 1.5f)
  }

  @Test
  fun aSwipeWhileThePageStillOpensEndsUnderTheFinger() {
    for (edge in listOf(NavigationEvent.EDGE_LEFT, NavigationEvent.EDGE_RIGHT)) {
      push()
      frames(6)
      rule.runOnUiThread { finger.backStarted(event(edge, 0f)) }
      frames(2)
      rule.runOnUiThread { finger.backProgressed(event(edge, width * 0.4f)) }
      frames(90)
      assertUnderTheFinger("edge $edge", edge, width * 0.4f)
      rule.runOnUiThread { finger.backCancelled() }
      frames(90)
      assertAtRest("edge $edge, taken back")
    }
  }

  @Test
  fun anotherBackWhileThePagesSettleMovesNoPageAtOnce() {
    repeat(3) { push(); frames(60) }
    val middle = top(1)
    rule.runOnUiThread { finger.backStarted(event(NavigationEvent.EDGE_LEFT, 0f)) }
    frames(2)
    rule.runOnUiThread { finger.backProgressed(event(NavigationEvent.EDGE_LEFT, width * 0.2f)) }
    frames(10)
    rule.runOnUiThread { finger.backCompleted() }
    frames(2)
    val before = places().getValue(middle)
    assertTrue("the page under is still on its way: $before", before < -width * 0.02f)
    rule.runOnUiThread { finger.backCompleted() }
    val path = mutableListOf(before)
    repeat(12) { frames(1); places()[middle]?.let { path += it } }
    // The fastest frame of a page that leaves by a button, from rest, covers less than a sixth of the width.
    assertTrue("$path", path.zipWithNext().all { (a, b) -> abs(b - a) < width / 6 })
    frames(90)
    assertAtRest("two pages back")
  }

  /** Rows opened, swipes taken back or let go and buttons at any moment: a finger held then has the page, and the pages come to rest on the back stack. */
  @Test
  fun anyOrderOfRowsAndBacksComesToRest() {
    val wrong = mutableListOf<String>()
    for (seed in 1..(InstrumentationRegistry.getArguments().getString("seeds")?.toInt() ?: 12)) {
      val random = Random(seed)
      val told = StringBuilder("seed $seed")
      fun pause() = random.nextInt(0, 25).let { told.append(" +$it"); frames(it) }
      repeat(random.nextInt(3, 9)) {
        val edge = if (random.nextBoolean()) NavigationEvent.EDGE_LEFT else NavigationEvent.EDGE_RIGHT
        when (if (stack.size < 2) 0 else random.nextInt(4)) {
          0 -> { told.append(" open"); push() }
          1 -> { told.append(" button"); rule.runOnUiThread { finger.backCompleted() } }
          else -> {
            val let = random.nextBoolean()
            val reach = random.nextFloat() * 0.7f
            told.append(if (let) " swipe" else " cancel").append(" $edge ${(reach * 100).toInt()}%")
            rule.runOnUiThread { finger.backStarted(event(edge, 0f)) }
            for (i in 1..4) {
              frames(random.nextInt(0, 4))
              rule.runOnUiThread { finger.backProgressed(event(edge, width * reach * i / 4)) }
            }
            frames(random.nextInt(0, 6))
            rule.runOnUiThread { if (let) finger.backCompleted() else finger.backCancelled() }
          }
        }
        pause()
      }
      runCatching {
        if (stack.size < 2) { push(); pause() }
        val edge = if (random.nextBoolean()) NavigationEvent.EDGE_LEFT else NavigationEvent.EDGE_RIGHT
        rule.runOnUiThread { finger.backStarted(event(edge, 0f)) }
        frames(1)
        rule.runOnUiThread { finger.backProgressed(event(edge, width * 0.5f)) }
        frames(110)
        assertUnderTheFinger("$told, held", edge, width * 0.5f)
        rule.runOnUiThread { finger.backCancelled() }
        frames(110)
        assertAtRest("$told, at rest")
      }.onFailure { wrong += "${it.message}" }
      rule.runOnUiThread { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
      frames(110)
    }
    assertTrue("${wrong.size} wrong: ${wrong.take(6).joinToString("\n")}", wrong.isEmpty())
  }
}
