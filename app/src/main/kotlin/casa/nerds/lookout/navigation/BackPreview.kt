package casa.nerds.lookout.navigation

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneDecoratorStrategy
import androidx.navigation3.scene.SceneDecoratorStrategyScope
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.NavigationEventState
import androidx.navigationevent.compose.rememberNavigationEventState
import casa.nerds.lookout.ui.theme.BackMotion
import casa.nerds.lookout.ui.theme.Corners
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How a back gesture ended: [committed] or cancelled, with where the finger was then. */
data class BackEnding(val committed: Boolean, val progress: Float, val fromRight: Boolean, val dy: Float)

/**
 * The system's back gesture as [state] tells it: the event while the finger moves, where it
 * started, and how it ended ([ending]), for the pages to draw what Back is about to do.
 */
@Stable
class BackGesture {
  internal var state: NavigationEventState<*>? by mutableStateOf(null)

  /** Where the finger first touched, px from the top of the window; null between gestures. */
  internal var startY: Float? = null
  private var lastProgress = 0f
  private var lastFromRight = false
  private var lastDy = 0f

  /** Whether the gesture now under way moved at all: a button press or a key has no progress. */
  internal var moved = false
    private set

  /** A gesture that starts keeps [ending] as it is: the panes still settle from the last one. */
  internal var holding = false

  /** How the last gesture ended, until the next one starts. */
  var ending: BackEnding? by mutableStateOf(null)
    internal set

  /** The gesture's latest event while the finger is down, null otherwise. Read where it is drawn. */
  val event: NavigationEvent?
    get() = (state?.transitionState as? NavigationEventTransitionState.InProgress)?.latestEvent

  /** How far the finger moved down since it touched. */
  fun dy(event: NavigationEvent): Float = event.touchY - (startY ?: event.touchY)

  internal fun track(event: NavigationEvent?) {
    if (event == null) {
      startY = null
      return
    }
    if (startY == null) {
      startY = event.touchY
      if (!holding) ending = null
      moved = false
    }
    lastProgress = event.progress
    lastFromRight = event.swipeEdge == NavigationEvent.EDGE_RIGHT
    lastDy = dy(event)
    if (event.progress > 0f) moved = true
  }

  /** Back was let go past the point of no return: the pages settle on the one under. */
  fun completed() {
    ending = BackEnding(true, lastProgress, lastFromRight, lastDy)
  }

  /** The finger went back: the pages return to where they were. */
  fun cancelled() {
    ending = BackEnding(false, lastProgress, lastFromRight, lastDy)
  }
}

/** [gesture] follows what [state] tells: the event while the finger moves and where it started. */
@Composable
fun FollowBackGesture(gesture: BackGesture, state: NavigationEventState<*>) {
  SideEffect { gesture.state = state }
  LaunchedEffect(gesture) { snapshotFlow { gesture.event }.collect { gesture.track(it) } }
}

/**
 * What NavDisplay plays while the gesture previews the page under: both pages stay as they are,
 * and [BackPreviewScenes] draws them under the finger. Let go, they settle over what is left of
 * [BackMotion.SEEK_MS].
 */
fun previewPop(): ContentTransform = ContentTransform(EnterTransition.None, ExitTransition.None)

/** Every scene of NavDisplay drawn as Material's predictive back moves it ([PreviewedPage]). */
class BackPreviewScenes(private val gesture: BackGesture) : SceneDecoratorStrategy<NavKey> {
  override fun SceneDecoratorStrategyScope<NavKey>.decorateScene(scene: Scene<NavKey>): Scene<NavKey> = PreviewedScene(scene, gesture)
}

private class PreviewedScene(val scene: Scene<NavKey>, val gesture: BackGesture) : Scene<NavKey> {
  override val key: Any = scene::class to scene.key
  override val entries: List<NavEntry<NavKey>> get() = scene.entries
  override val previousEntries: List<NavEntry<NavKey>> get() = scene.previousEntries
  override val metadata: Map<String, Any> get() = scene.metadata
  override val content: @Composable () -> Unit = { PreviewedPage(gesture) { scene.content() } }

  override fun equals(other: Any?): Boolean = other is PreviewedScene && other.scene == scene

  override fun hashCode(): Int = scene.hashCode()
}

/**
 * A scene of NavDisplay while the back gesture seeks its transition: the one leaving shrinks
 * under the finger over a scrim, the one under shrinks with it from a little to its left. Let go,
 * the transition goes on to its end (or back to its start) and the pages follow it.
 */
@Composable
private fun PreviewedPage(gesture: BackGesture, content: @Composable () -> Unit) {
  val transition = LocalNavAnimatedContentScope.current.transition
  val inGesture by remember(gesture) { derivedStateOf { gesture.event != null } }
  val current = transition.currentState
  val target = transition.targetState
  // Decided when this page's transition starts: only one the gesture started is drawn this way.
  val previewed = remember(current, target) { inGesture && current != target }
  val leaving = target == EnterExitState.PostExit
  // How far the transition went, 0 to 1, whether the finger or the settling moves it.
  val fraction by
    transition.animateFloat(transitionSpec = { if (previewed) tween(BackMotion.SEEK_MS, easing = LinearEasing) else snap() }, label = "back") { state ->
      when (state) {
        EnterExitState.PreEnter -> 0f
        EnterExitState.Visible -> if (leaving) 0f else 1f
        EnterExitState.PostExit -> 1f
      }
    }
  val looks = rememberBackLooks()
  BackLayer(
    look = { size ->
      if (!previewed) return@BackLayer null
      val box = looks.box(this, size)
      val event = gesture.event
      if (event != null) return@BackLayer looks.during(box, leaving, event.progress, event.swipeEdge == NavigationEvent.EDGE_RIGHT, gesture.dy(event))
      val ending = gesture.ending ?: return@BackLayer null
      if (ending.committed) {
        val left = 1f - ending.progress
        looks.settling(box, leaving, ending, if (left > 0f) ((fraction - ending.progress) / left).coerceIn(0f, 1f) else 1f)
      } else {
        looks.cancelling(box, leaving, ending, if (ending.progress > 0f) 1f - (fraction / ending.progress).coerceIn(0f, 1f) else 1f)
      }
    },
    content = content,
  )
}

/**
 * [content] as Back previews it: [look] says, where it is drawn, where it stands, the radius of
 * its corners and the scrim under it (over what lies beneath); null draws it as it is.
 */
@Composable
internal fun BackLayer(look: Density.(Size) -> BackLook?, content: @Composable () -> Unit) {
  val scrim = MaterialTheme.colorScheme.scrim
  Box(Modifier.fillMaxSize()) {
    Box(
      Modifier.matchParentSize().drawBehind {
        val l = look(size)
        if (l != null && l.scrim > 0f) drawRect(scrim, alpha = l.scrim)
      }
    )
    Box(
      Modifier.matchParentSize().graphicsLayer {
        val l = look(size)
        val frame = l?.frame ?: BackFrame()
        scaleX = frame.scale
        scaleY = frame.scale
        translationX = frame.x
        translationY = frame.y
        alpha = frame.alpha
        val corner = l?.corner ?: 0f
        clip = corner > 0f
        if (clip) shape = Corners.backPreview(corner)
      }
    ) {
      content()
    }
  }
}

/** Where a page stands as it is drawn, the radius of its corners and the scrim under it, in px. */
data class BackLook(val frame: BackFrame, val corner: Float, val scrim: Float)

/** The looks of a page or a pane while Back previews: the screen's corner radius and the theme's scrim. */
@Stable
class BackLooks internal constructor(private val radius: Float, private val scrimMost: Float) {
  fun box(density: Density, size: Size): BackBox =
    with(density) { BackBox(size.width, size.height, BackMotion.EDGE.toPx(), BackMotion.BEHIND.toPx(), BackMotion.SCALE) }

  /** While the finger moves, at [progress] (raw) of the gesture. */
  fun during(box: BackBox, leaving: Boolean, progress: Float, fromRight: Boolean, dy: Float): BackLook {
    val eased = BackMotion.Gesture.transform(progress)
    val frame = if (leaving) BackFrames.leaving(box, eased, fromRight, dy) else BackFrames.under(box, eased, dy)
    return BackLook(frame, BackFrames.corner(eased, radius), if (leaving) scrimMost else 0f)
  }

  /** Let go past the point of no return, [linear] of the settling time gone. */
  fun settling(box: BackBox, leaving: Boolean, ending: BackEnding, linear: Float): BackLook {
    val from = during(box, leaving, ending.progress, ending.fromRight, ending.dy)
    val t = BackMotion.Settle.transform(linear)
    return if (leaving) BackLook(BackFrames.leavingSettled(box, from.frame, t, linear), from.corner, BackFrames.scrim(scrimMost, linear))
    else BackLook(BackFrames.underSettled(from.frame, t), from.corner * (1f - t), 0f)
  }

  /** The finger went back, [linear] of the way home. */
  fun cancelling(box: BackBox, leaving: Boolean, ending: BackEnding, linear: Float): BackLook {
    val from = during(box, leaving, ending.progress, ending.fromRight, ending.dy)
    val rest = if (leaving) BackFrame() else BackFrames.underAtRest(box)
    val left = 1f - linear
    return BackLook(rest.towards(from.frame, left), from.corner * left, from.scrim * left)
  }
}

@Composable
internal fun rememberBackLooks(): BackLooks {
  val view = LocalView.current
  val density = LocalDensity.current
  val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
  return remember(view, density, dark) {
    // The screen's own corner where it reports one, so a shrunk page has the corners of the screen.
    val screen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0 else 0
    BackLooks(if (screen > 0) screen.toFloat() else with(density) { BackMotion.CORNER.toPx() }, if (dark) BackMotion.SCRIM_DARK else BackMotion.SCRIM_LIGHT)
  }
}

/**
 * Back inside two panes when the list stays ([PanePop]): the right pane or the dock previews
 * what Back does, as a page does, and the back stack changes once the panes settled.
 */
@Stable
class PaneBack internal constructor(internal val gesture: BackGesture) {
  /** How far the panes settled since the gesture ended, 0 to 1. */
  internal val settle = Animatable(0f)

  /** The panes settle after Back was let go: the back stack changes at the end. */
  internal var settling by mutableStateOf(false)

  /** The screen Back leaves while the panes settle: it is taken off the back stack only if it is still on top then. */
  internal var leaving: NavKey? = null

  /** The top of the back stack when the finger went down: what the gesture shows leaving. */
  internal var gestureTop: NavKey? = null

  /** A gesture that started while the panes settled: it counts as one more Back, drawn as nothing. */
  internal var late by mutableStateOf(false)

  /** Back was asked again while the panes settled: it runs once they did. */
  internal var again = false
  internal var job: Job? = null

  /** Whether the finger is down or the panes settle from a gesture: the page under shows. */
  val active: Boolean
    get() = settling || (!late && gesture.event != null) || gesture.ending != null

  /** The page in the right pane, [leaving] or the one under it, in a [size] px pane. */
  fun look(looks: BackLooks, density: Density, size: Size, leaving: Boolean): BackLook? {
    val box = looks.box(density, size)
    if (!settling && !late) gesture.event?.let { return looks.during(box, leaving, it.progress, it.swipeEdge == NavigationEvent.EDGE_RIGHT, gesture.dy(it)) }
    val ending = gesture.ending ?: return null
    return if (ending.committed) looks.settling(box, leaving, ending, settle.value) else looks.cancelling(box, leaving, ending, settle.value)
  }

  /** The dock in a [size] px box: its scales across and down, toward its bottom edge. */
  fun sheet(density: Density, size: Size): Pair<Float, Float>? {
    val progress = gesture.event?.progress?.takeIf { !settling && !late } ?: gesture.ending?.let { if (it.committed) it.progress else it.progress * (1f - settle.value) } ?: return null
    return with(density) { BackFrames.sheet(BackMotion.Gesture.transform(progress), size.width, size.height, BackMotion.SHEET_X.toPx(), BackMotion.SHEET_Y.toPx()) }
  }

  /** How much of the dock's height is kept: it lowers out of the window as the panes settle. */
  fun dockKept(): Float = if (gesture.ending?.committed == true) 1f - BackMotion.Settle.transform(settle.value) else 1f
}

/**
 * The back gesture of the right pane or the dock, while [enabled]: it comes before NavDisplay's,
 * which would turn the whole page. Let go, the panes settle, then [pop] takes [top], the screen
 * Back leaves, off the back stack if it is still on top: a row tapped, a link or a switch in the
 * meantime wins, and the settling stops. A Back asked while they settle (a key, or a swipe started
 * then, drawn as nothing) cuts the settling short and goes to the screen under through the
 * activity's dispatcher, so its own handler answers; a button or a key goes back at once ([back]).
 */
@Composable
internal fun rememberPaneBack(enabled: Boolean, top: NavKey, pop: (NavKey) -> Unit, back: () -> Unit): PaneBack {
  val state = rememberNavigationEventState<NavigationEventInfo>(NavigationEventInfo.None)
  val gesture = remember { BackGesture() }
  FollowBackGesture(gesture, state)
  val pane = remember(gesture) { PaneBack(gesture) }
  val scope = rememberCoroutineScope()
  val topNow by rememberUpdatedState(top)
  val popNow by rememberUpdatedState(pop)
  val backNow by rememberUpdatedState(back)
  val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
  // One more Back, once the panes show the screen under: through the activity's dispatcher, so that
  // screen's own handler gets it (a shell asks before it closes), as a key would.
  val againLater: () -> Unit = {
    scope.launch {
      withFrameNanos {}
      withFrameNanos {}
      dispatcher?.onBackPressed() ?: backNow()
    }
  }
  // What the gesture leaves is decided when the finger goes down: a row tapped before the release reaches the app is not it.
  LaunchedEffect(pane) {
    snapshotFlow { gesture.event != null }.collect { down ->
      if (down) {
        if (pane.settling) pane.late = true else pane.gestureTop = topNow
      }
    }
  }
  // Another screen on top while the panes settle: Back no longer leaves the one it was let go on.
  LaunchedEffect(top) {
    if (pane.settling && top != pane.leaving) {
      pane.leaving = null
      pane.job?.cancel()
    }
  }
  NavigationBackHandler(
    state = state,
    // Kept while the panes settle, so a second Back comes here and runs after the first, never beside it.
    isBackEnabled = enabled || pane.settling,
    onBackCancelled = {
      if (pane.late) pane.late = false
      else if (!pane.settling) {
        gesture.cancelled()
        scope.end(pane, BackMotion.CANCEL_MS)
      }
    },
    onBackCompleted = {
      when {
        pane.late || pane.settling -> {
          pane.late = false
          if (pane.settling) {
            pane.again = true
            pane.job?.cancel()
          } else againLater()
        }
        !gesture.moved || gesture.startY == null -> backNow()
        // Another screen came on top under the finger: the gesture showed a page that is gone; nothing pops.
        pane.gestureTop.let { it != null && it != topNow } -> {
          gesture.cancelled()
          scope.end(pane, BackMotion.CANCEL_MS)
        }
        else -> {
          gesture.completed()
          pane.settling = true
          gesture.holding = true
          pane.leaving = topNow
          pane.job =
            scope.end(pane, BackMotion.SETTLE_MS) {
              pane.leaving?.let(popNow)
              if (pane.again) againLater()
            }
        }
      }
    },
  )
  return pane
}

/**
 * Runs [pane]'s settling over [millis], then [then] (also when it is cut short: the panes leave
 * the window, another screen came on top, Back was asked again), and draws the panes at rest.
 */
private fun CoroutineScope.end(pane: PaneBack, millis: Int, then: () -> Unit = {}): Job =
  launch {
    try {
      pane.settle.snapTo(0f)
      pane.settle.animateTo(1f, tween(millis, easing = LinearEasing))
    } finally {
      then()
      pane.leaving = null
      pane.gestureTop = null
      pane.again = false
      pane.gesture.holding = false
      pane.gesture.ending = null
      pane.settling = false
    }
  }
