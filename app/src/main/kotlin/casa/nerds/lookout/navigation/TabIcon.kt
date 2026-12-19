package casa.nerds.lookout.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource

/** How far a tab's icon sinks under the finger. */
private const val PRESSED_SCALE = 0.86f

/** How far the icon of the tab just opened swells before it settles. */
private const val OPENED_SCALE = 1.14f

/** How long the icon of the tab just opened takes to swell and settle. */
private const val OPENED_MS = 280

/**
 * The icon of [tab] in the bar or the rail. It sinks a little while [interaction] is pressed, and
 * swells then settles once when the tab becomes [selected], by a tap or a swipe: the tab that
 * changed is the one that moves. It stays still when it first shows, and with the system's
 * animations off (Compose then jumps to the end).
 */
@Composable
fun TabIcon(tab: TopLevel, selected: Boolean, interaction: InteractionSource) {
  val pressed by interaction.collectIsPressedAsState()
  val press by animateFloatAsState(if (pressed) PRESSED_SCALE else 1f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium), label = "tabPress")
  val opened = remember { Animatable(1f) }
  // What the tab was when last seen: the icon moves only when it turns selected, not when it shows.
  var was by remember { mutableStateOf(selected) }
  LaunchedEffect(selected) {
    val turned = selected && !was
    was = selected
    if (!turned) {
      opened.snapTo(1f)
      return@LaunchedEffect
    }
    opened.animateTo(
      1f,
      keyframes {
        durationMillis = OPENED_MS
        1f at 0 using FastOutSlowInEasing
        OPENED_SCALE at OPENED_MS / 3 using FastOutSlowInEasing
      },
    )
  }
  Icon(
    painterResource(tab.icon),
    contentDescription = null,
    modifier = Modifier.graphicsLayer {
      val scale = press * opened.value
      scaleX = scale
      scaleY = scale
    },
  )
}
