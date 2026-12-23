package casa.nerds.lookout.navigation

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.navigation3.runtime.NavKey
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.NavigationEventState
import androidx.navigationevent.compose.rememberNavigationEventState
import casa.nerds.lookout.ui.theme.BackMotion
import casa.nerds.lookout.ui.theme.raisePage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How a back gesture ended: [committed] or cancelled, at [progress] of it, the page Back leaves [distance] px from its place. */
data class BackEnding(val committed: Boolean, val progress: Float, val distance: Float)

/**
 * The system's back gesture as [state] tells it: the event while the finger moves, where it
 * started, and how it ended ([ending]), for the pages to draw what Back is about to do.
 */
@Stable
class BackGesture {
  internal var state: NavigationEventState<*>? by mutableStateOf(null)

  /** Where the finger first touched, px across the screen; null between gestures. */
  internal var startX: Float? = null
  private var lastProgress = 0f
  private var lastTravel = 0f

  /** The pages in the window by their scene, and whether Navigation says they are settled. */
  internal val shown = mutableStateMapOf<Any, Boolean>()

  /** Whether [scene] is alone in the window, in its place: a page that comes in can still move once the one it follows is gone. */
  internal fun atRest(scene: Any): Boolean = shown.size == 1 && shown[scene] == true

  /**
   * Whether the pages follow the gesture now under way. They do once they are at rest: NavDisplay
   * freezes a turn that a gesture lands on.
   */
  internal var taken by mutableStateOf(false)
    private set

  /** Which gesture this is: one that starts within a frame of the last is another one. */
  internal var round by mutableIntStateOf(0)
    private set

  /** How far the page was from where the finger wants it when the pages took the gesture, px, and how much of that is made up. */
  private var behind = 0f
  private val caughtUp = Animatable(1f)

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

  /** How far the page Back leaves went for where the finger is ([BackFrames.distance]), in px. */
  fun distance(event: NavigationEvent): Float = joined(travel(event))

  private fun travel(event: NavigationEvent): Float {
    val across = event.touchX - (startX ?: event.touchX)
    return BackFrames.distance(if (event.fromRight) -across else across, event.fromRight)
  }

  private fun joined(travel: Float): Float = (travel - behind * (1f - caughtUp.value)).coerceAtLeast(0f)

  /** The pages are at rest: they follow the finger from here, and join it first if it is already on its way. */
  internal suspend fun take() {
    ending = null
    behind = event?.let(::travel) ?: 0f
    caughtUp.snapTo(0f)
    taken = true
    caughtUp.animateTo(1f, tween(BackMotion.JOIN_MS))
  }

  /** [event] as the finger moves, in a window [width] px wide; null when it is off. */
  internal fun track(event: NavigationEvent?, width: Float) {
    if (event == null) {
      startX = null
      return
    }
    if (startX == null) {
      // A busy app reads its first event once the finger is on its way: it came from the edge.
      startX = if (event.progress == 0f) event.touchX else if (event.fromRight) width else 0f
      if (!holding) ending = null
      moved = false
    }
    lastProgress = event.progress
    lastTravel = travel(event)
    if (event.progress > 0f) moved = true
  }

  /** Back was let go past the point of no return: the pages settle on the one under. */
  fun completed() {
    ending = BackEnding(true, lastProgress, joined(lastTravel))
    over()
  }

  /** The finger went back: the pages return to where they were. */
  fun cancelled() {
    ending = BackEnding(false, lastProgress, joined(lastTravel))
    over()
  }

  /** The finger is off: a key or a button right after it is a Back of its own, with no gesture. */
  internal fun over() {
    startX = null
    moved = false
    taken = false
    round++
  }
}

internal val NavigationEvent.fromRight: Boolean
  get() = swipeEdge == NavigationEvent.EDGE_RIGHT

/** [gesture] follows what [state] tells: the event while the finger moves and where it started. */
@Composable
fun FollowBackGesture(gesture: BackGesture, state: NavigationEventState<*>) {
  val width by rememberUpdatedState(LocalWindowInfo.current.containerSize.width.toFloat())
  SideEffect { gesture.state = state }
  // The event as it is now, not as the flow told it: a gesture right after another would start from the last one's.
  LaunchedEffect(gesture) { snapshotFlow { gesture.event }.collect { gesture.track(gesture.event, width) } }
}

/** The look of the page Back leaves ([leaving]) or of the one under it in a [size] px box, the first [distance] px from its place. */
internal fun Density.backLook(size: Size, leaving: Boolean, distance: Float): BackLook {
  val box = BackBox(size.width, BackMotion.RISE.toPx(), BackMotion.PARALLAX)
  return if (leaving) BackFrames.leaving(box, distance) else BackFrames.under(box, distance)
}

/**
 * [content] as Back previews it: [look] says, where it is drawn, where it stands and the scrim
 * under it (over what lies beneath); null draws it as it is.
 */
@Composable
internal fun BackLayer(look: Density.(Size) -> BackLook?, content: @Composable () -> Unit) {
  val scrim = MaterialTheme.colorScheme.scrim
  val scrimMost = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) BackMotion.SCRIM_DARK else BackMotion.SCRIM_LIGHT
  val radius = rememberPageRadius()
  Box(Modifier.fillMaxSize()) {
    Box(
      Modifier.matchParentSize().drawBehind {
        val share = look(size)?.scrim ?: 0f
        if (share > 0f) drawRect(scrim, alpha = scrimMost * share)
      }
    )
    Box(
      Modifier.matchParentSize().graphicsLayer {
        val l = look(size) ?: return@graphicsLayer
            translationX = l.x
        alpha = l.alpha
        raisePage(l.lift, radius)
      }
    ) {
      content()
    }
  }
}

/** The corners of a page under the finger, in px: the screen's own where it reports one, so the page has the corners of the screen. */
@Composable
private fun rememberPageRadius(): Float {
  val view = LocalView.current
  val density = LocalDensity.current
  return remember(view, density) {
    val screen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0 else 0
    if (screen > 0) screen.toFloat() else with(density) { BackMotion.CORNER.toPx() }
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

  /**
   * Where the back stack stood when the finger went down. The panes are drawn from the gesture only
   * there: once the screen left is off the stack they are at rest, and until then they stay where
   * the settling put them.
   */
  internal var from: Any? by mutableStateOf(null)

  /** Whether the finger is down or the panes settle from a gesture made with the back stack at [place]: the page under shows. */
  fun active(place: Any): Boolean = from == place && (settling || (!late && gesture.event != null) || gesture.ending != null)

  /** The page in the right pane, [leaving] or the one under it, in a [size] px pane. */
  fun look(density: Density, size: Size, leaving: Boolean): BackLook? {
    if (!settling && !late) gesture.event?.let { return density.backLook(size, leaving, gesture.distance(it)) }
    val ending = gesture.ending ?: return null
    return density.backLook(size, leaving, BackFrames.settled(ending, size.width, BackMotion.Settle.transform(settle.value)))
  }

  /** The dock in a [size] px box: its scales across and down, toward its bottom edge. */
  fun sheet(density: Density, size: Size): Pair<Float, Float>? {
    val progress = gesture.event?.progress?.takeIf { !settling && !late } ?: gesture.ending?.let { if (it.committed) it.progress else it.progress * (1f - settle.value) } ?: return null
    return with(density) { BackFrames.sheet(BackMotion.Sheet.transform(progress), size.width, size.height, BackMotion.SHEET_X.toPx(), BackMotion.SHEET_Y.toPx()) }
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
 * [place] tells one state of the back stack from another.
 */
@Composable
internal fun rememberPaneBack(enabled: Boolean, top: NavKey, place: Any, pop: (NavKey) -> Unit, back: () -> Unit): PaneBack {
  val state = rememberNavigationEventState<NavigationEventInfo>(NavigationEventInfo.None)
  val gesture = remember { BackGesture() }
  FollowBackGesture(gesture, state)
  val pane = remember(gesture) { PaneBack(gesture) }
  val scope = rememberCoroutineScope()
  val topNow by rememberUpdatedState(top)
  val placeNow by rememberUpdatedState(place)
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
        if (pane.settling) pane.late = true
        else {
          pane.gestureTop = topNow
          pane.from = placeNow
        }
      }
    }
  }
  LaunchedEffect(place) {
    if (pane.from == null || pane.from == place) return@LaunchedEffect
    // Another screen on top while the panes settle: Back no longer leaves the one it was let go on.
    if (pane.settling) {
      pane.leaving = null
      pane.job?.cancel()
    }
    // The panes show the back stack as it is now: nothing is left to draw of the gesture.
    gesture.ending = null
  }
  NavigationBackHandler(
    state = state,
    // Kept while the panes settle, so a second Back comes here and runs after the first, never beside it.
    isBackEnabled = enabled || pane.settling,
    onBackCancelled = {
      if (pane.late) {
        pane.late = false
        gesture.over()
      } else if (!pane.settling) {
        gesture.cancelled()
        scope.putBack(pane)
      }
    },
    onBackCompleted = {
      when {
        pane.late || pane.settling -> {
          pane.late = false
          gesture.over()
          if (pane.settling) {
            pane.again = true
            pane.job?.cancel()
          } else againLater()
        }
        !gesture.moved || gesture.startX == null -> backNow()
        // Another screen came on top under the finger: the gesture showed a page that is gone; nothing pops.
        pane.gestureTop.let { it != null && it != topNow } -> {
          gesture.cancelled()
          scope.putBack(pane)
        }
        else -> {
          gesture.completed()
          pane.settling = true
          gesture.holding = true
          pane.leaving = topNow
          pane.job =
            scope.settle(pane) {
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
 * Lets [pane] settle on the screen under, then runs [then] (also when it is cut short: the panes
 * leave the window, another screen came on top, Back was asked again). The panes stay drawn as
 * settled until they show the back stack [then] left.
 */
private fun CoroutineScope.settle(pane: PaneBack, then: () -> Unit): Job =
  launch(start = CoroutineStart.UNDISPATCHED) {
    try {
      pane.settle.snapTo(0f)
      pane.settle.animateTo(1f, tween(BackMotion.SETTLE_MS, easing = LinearEasing))
    } finally {
      then()
      pane.leaving = null
      pane.gestureTop = null
      pane.again = false
      pane.gesture.holding = false
      pane.settling = false
    }
  }

/** Puts [pane] back where it was before a cancelled gesture, unless another one starts meanwhile. */
private fun CoroutineScope.putBack(pane: PaneBack): Job =
  launch(start = CoroutineStart.UNDISPATCHED) {
    val ending = pane.gesture.ending
    try {
      pane.settle.snapTo(0f)
      pane.settle.animateTo(1f, tween(BackMotion.CANCEL_MS, easing = LinearEasing))
    } finally {
      if (pane.gesture.ending === ending) pane.gesture.ending = null
    }
  }
