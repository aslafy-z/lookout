package casa.nerds.lookout.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.RenderVectorGroup
import androidx.compose.ui.graphics.vector.VectorConfig
import androidx.compose.ui.graphics.vector.VectorProperty
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.vectorResource

/** How far a tab's icon sinks under the finger. */
private const val PRESSED_SCALE = 0.86f

/**
 * The icon of [tab] in the bar or the rail. It sinks a little while [interaction] is pressed, and
 * plays its own short motion ([TabMotion]) once when the tab becomes [selected], by a tap or a
 * swipe: the tab that changed is the one that moves. It stays still when it first shows, and with
 * the system's animations off (Compose then jumps to the end, the drawing at rest).
 */
@Composable
fun TabIcon(tab: TopLevel, selected: Boolean, interaction: InteractionSource) {
  val pressed by interaction.collectIsPressedAsState()
  val press by animateFloatAsState(if (pressed) PRESSED_SCALE else 1f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium), label = "tabPress")
  // 1 is the drawing at rest; the motion runs it from 0.
  val time = remember { Animatable(1f) }
  // What the tab was when last seen: the icon moves only when it turns selected, not when it shows.
  var was by remember { mutableStateOf(selected) }
  LaunchedEffect(selected) {
    val turned = selected && !was
    was = selected
    if (turned) {
      time.snapTo(0f)
      time.animateTo(1f, tween(TabMotion.MS, easing = LinearEasing))
    } else {
      time.snapTo(1f)
    }
  }
  val image = ImageVector.vectorResource(tab.icon)
  val configs = remember(tab) { TabMotion.parts(tab).associateWith { part -> PartConfig(tab, part) { time.value } } }
  val painter =
    rememberVectorPainter(
      defaultWidth = image.defaultWidth,
      defaultHeight = image.defaultHeight,
      viewportWidth = image.viewportWidth,
      viewportHeight = image.viewportHeight,
      name = image.name,
      autoMirror = image.autoMirror,
    ) { _, _ -> RenderVectorGroup(image.root, configs) }
  Icon(
    painter,
    contentDescription = null,
    modifier = Modifier.graphicsLayer {
      scaleX = press
      scaleY = press
    },
  )
}

/** One named part of a tab's icon, posed by [TabMotion] at the time [time] reads. */
private class PartConfig(private val tab: TopLevel, private val part: String, private val time: () -> Float) : VectorConfig {
  @Suppress("UNCHECKED_CAST")
  override fun <T> getOrDefault(property: VectorProperty<T>, defaultValue: T): T {
    val pose = TabMotion.pose(tab, part, time())
    return when (property) {
      is VectorProperty.TrimPathEnd -> pose.trimEnd as T
      is VectorProperty.TranslateY -> pose.translateY as T
      is VectorProperty.Rotation -> pose.rotation as T
      else -> defaultValue
    }
  }
}
