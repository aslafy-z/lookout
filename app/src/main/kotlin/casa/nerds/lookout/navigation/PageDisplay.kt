package casa.nerds.lookout.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.NavigationBackHandler
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.flow.collectLatest

/**
 * The pages of [entries], placed by [strategy]: one slides in over the last, and the back gesture
 * keeps the page it leaves under the finger ([PageTurnScenes]). A gesture that starts while the
 * pages still turn is shown once they are at rest: NavDisplay stops a turn a gesture lands on. Let
 * go before that, it is a Back like a button's.
 */
@Composable
fun PageDisplay(entries: List<NavEntry<NavKey>>, strategy: SceneStrategy<NavKey>, onBack: () -> Unit) {
  // [BackGesture.take] clears how the last gesture ended, which the pages settle from until then.
  val gesture = remember { BackGesture().apply { holding = true } }
  val turns = remember { Turns() }
  val scenes = remember(gesture) { PageTurnScenes(gesture) { turns.stack!! } }
  val sceneState = rememberSceneState(entries, listOf(strategy), listOf(scenes), onBack = onBack)
  val top = sceneState.currentScene.key
  remember(sceneState.entries.map { it.contentKey }, top) {
    val keys = sceneState.entries.map { it.contentKey }
    val below = sceneState.previousScenes.map { it.key }
    turns.stack = turns.stack?.next(keys, top, below) ?: PageStack(keys, top, below, back = false, first = true)
  }
  val finger = rememberNavigationEventState(sceneState)
  // What NavDisplay reads while the gesture is not its own to show: it never leaves idle.
  val noFinger = rememberNavigationEventState(sceneState)
  FollowBackGesture(gesture, finger)
  val topNow by rememberUpdatedState(top)
  LaunchedEffect(gesture) {
    snapshotFlow { gesture.round.takeIf { gesture.event != null && (gesture.taken || gesture.atRest(topNow)) } }.collectLatest { if (it != null) gesture.take() }
  }
  NavigationBackHandler(
    sceneState,
    finger,
    onBackCancelled = { if (gesture.taken) gesture.cancelled() else gesture.over() },
    onBackCompleted = {
      if (gesture.taken) gesture.completed() else gesture.over()
      onBack()
    },
  )
  NavDisplay(
    sceneState,
    if (gesture.taken) finger else noFinger,
    transitionSpec = { still },
    popTransitionSpec = { still },
    predictivePopTransitionSpec = { still },
  )
}

/** The back stack the pages turn on, kept from one composition to the next. */
private class Turns {
  var stack: PageStack? by mutableStateOf(null)
}

/** The pages move by themselves. */
private val still
  get() = ContentTransform(EnterTransition.None, ExitTransition.None)
