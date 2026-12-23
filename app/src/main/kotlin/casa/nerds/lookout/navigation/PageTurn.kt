package casa.nerds.lookout.navigation

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneDecoratorStrategy
import androidx.navigation3.scene.SceneDecoratorStrategyScope
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import casa.nerds.lookout.ui.theme.BackMotion
import casa.nerds.lookout.ui.theme.TurnMotion

/** Where a page stands: [x] of the window's width from its place, at [alpha]. */
data class PagePlace(val x: Float, val alpha: Float = 1f) {
  companion object {
    val REST = PagePlace(0f)

    /** Out of the window, where a page comes from and where Back sends it. */
    val OUT = PagePlace(1f)

    /** Under the page that opened over it. */
    val COVERED = PagePlace(-TurnMotion.COVERED, TurnMotion.DIMMED)

    /** Under the page the finger holds: the scrim dims it there. */
    val UNDER = PagePlace(-BackMotion.PARALLAX)
  }
}

/**
 * The back stack as its pages turn on it: the scene on [top], the ones [below] it, the nearest
 * last, and whether Back brought it there. [first] is the one the app opened on.
 */
data class PageStack(val entries: List<Any>, val top: Any, val below: List<Any>, val back: Boolean, val first: Boolean) {
  fun next(entries: List<Any>, top: Any, below: List<Any>): PageStack =
    PageStack(entries, top, below, back = entries.size < this.entries.size && this.entries.subList(0, entries.size) == entries, first = false)
}

/** One movement of a page, [from] where it was drawn [to] where it goes, in [ms]; [raised] over the page it uncovers, as the finger left it. */
class PageTurn(val from: PagePlace, val to: PagePlace, val ms: Int, private val easing: Easing, val raised: Boolean = false) {
  internal val clock = Animatable(if (from == to || ms <= 0) 1f else 0f)

  val place: PagePlace
    get() = at(clock.value)

  val over: Boolean
    get() = clock.value >= 1f

  fun at(share: Float): PagePlace = easing.transform(share).let { PagePlace(lerp(from.x, to.x, it), lerp(from.alpha, to.alpha, it)) }

  companion object {
    /** A page the finger let go at [progress] of the gesture: it settles in what remains of the swipe, or in what was made of it when Back was taken back. */
    fun settling(from: PagePlace, to: PagePlace, ending: BackEnding, raised: Boolean): PageTurn =
      PageTurn(from, to, (BackMotion.SEEK_MS * (if (ending.committed) 1f - ending.progress else ending.progress)).toInt(), BackMotion.Settle, raised)

    /**
     * A page opened or left by a button from [from], cutting [cut] short if it still moved. Sent
     * back where it came from, it takes the time it took so far: Navigation keeps it no longer.
     */
    fun sliding(from: PagePlace, to: PagePlace, cut: PageTurn?): PageTurn {
      val reversed = cut != null && !cut.over && cut.to != to && cut.from == to
      return PageTurn(from, to, if (reversed) (cut.ms * cut.clock.value).toInt() else TurnMotion.MS, TurnMotion.Slide, raised = cut?.raised == true && from.x > 0f)
    }
  }
}

/** Every scene of NavDisplay drawn where [stack] and the back gesture put it ([TurningPage]). */
class PageTurnScenes(private val gesture: BackGesture, private val stack: () -> PageStack) : SceneDecoratorStrategy<NavKey> {
  override fun SceneDecoratorStrategyScope<NavKey>.decorateScene(scene: Scene<NavKey>): Scene<NavKey> = TurningScene(scene, gesture, stack)
}

private class TurningScene(val scene: Scene<NavKey>, val gesture: BackGesture, val stack: () -> PageStack) : Scene<NavKey> {
  override val key: Any = scene::class to scene.key
  override val entries: List<NavEntry<NavKey>> get() = scene.entries
  override val previousEntries: List<NavEntry<NavKey>> get() = scene.previousEntries
  override val metadata: Map<String, Any> get() = scene.metadata
  override val content: @Composable () -> Unit = { TurningPage(gesture, stack(), key) { scene.content() } }

  override fun equals(other: Any?): Boolean = other is TurningScene && other.scene == scene

  override fun hashCode(): Int = scene.hashCode()
}

/** What a page does: rest on top, follow the finger, lie under the page it holds, or leave to [to]. */
private sealed interface Part {
  data object Top : Part

  data object Held : Part

  data object Uncovered : Part

  data class Leaving(val to: PagePlace) : Part
}

/** How a page was last drawn and the turn it was in, for the next one to start there. */
private class Drawn(var place: PagePlace? = null, var part: Part? = null, var turn: PageTurn? = null)

/**
 * A page of [stack], drawn by this alone: NavDisplay moves nothing, it keeps the pages in the
 * window while they turn. Each turn starts where the last one left the page, so one that cuts
 * another short, by a row, a button or a finger, carries on from there.
 */
@Composable
private fun TurningPage(gesture: BackGesture, stack: PageStack, scene: Any, content: @Composable () -> Unit) {
  val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
  // NavDisplay resumes a scene once its turn is over.
  val settled = lifecycle == Lifecycle.State.RESUMED
  DisposableEffect(gesture, scene, settled) {
    gesture.shown[scene] = settled
    onDispose { gesture.shown -= scene }
  }
  // What NavDisplay waits for before it lets a page go.
  LocalNavAnimatedContentScope.current.transition.animateFloat(transitionSpec = { tween(TurnMotion.MS, easing = LinearEasing) }, label = "turn") { if (it == EnterExitState.Visible) 1f else 0f }

  val onTop = scene == stack.top
  val leavesTo = remember(onTop) { if (stack.back && scene !in stack.below) PagePlace.OUT else PagePlace.COVERED }
  val drawn = remember { Drawn() }
  val part =
    when {
      gesture.taken && onTop -> Part.Held
      gesture.taken && scene == stack.below.lastOrNull() -> Part.Uncovered
      onTop -> Part.Top
      // The finger went back: it lies under the page that returns.
      drawn.part == Part.Uncovered || drawn.part == Part.Leaving(PagePlace.UNDER) -> Part.Leaving(PagePlace.UNDER)
      else -> Part.Leaving(leavesTo)
    }
  val turn =
    remember(part) {
      val before = drawn.part
      drawn.part = part
      val to =
        when (part) {
          Part.Top -> PagePlace.REST
          is Part.Leaving -> part.to
          Part.Held, Part.Uncovered -> null
        }
      val from = drawn.place ?: if (part == Part.Top && !stack.first) (if (stack.back) PagePlace.COVERED else PagePlace.OUT) else to
      val ending = gesture.ending?.takeIf { before == Part.Held || before == Part.Uncovered }
      when {
        to == null || from == null -> null
        ending != null -> PageTurn.settling(from, to, ending, raised = before == Part.Held)
        else -> PageTurn.sliding(from, to, drawn.turn)
      }.also { drawn.turn = it }
    }
  LaunchedEffect(turn) { turn?.clock?.animateTo(1f, tween(turn.ms, easing = LinearEasing)) }
  BackLayer(look = { size -> look(size, gesture, part, turn, drawn) }, content = content)
}

private fun Density.look(size: Size, gesture: BackGesture, part: Part, turn: PageTurn?, drawn: Drawn): BackLook? {
  if (size.width <= 0f) return null
  if (turn != null) {
    val place = turn.place
    drawn.place = place
    if (turn.over && place == PagePlace.REST) return null
    val x = place.x * size.width
    return if (turn.raised && x > 0f) backLook(size, true, x).copy(alpha = place.alpha) else BackLook(x, alpha = place.alpha)
  }
  // The finger holds the page; once it is off, the page stays there until its next turn.
  val leaving = part == Part.Held
  val at = gesture.event?.let { backLook(size, leaving, gesture.distance(it)) } ?: return (drawn.place ?: PagePlace.REST).let { if (leaving) backLook(size, true, it.x * size.width) else BackLook(it.x * size.width) }
  drawn.place = PagePlace(at.x / size.width)
  return at
}
