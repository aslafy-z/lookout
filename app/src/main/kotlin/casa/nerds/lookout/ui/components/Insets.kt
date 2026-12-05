package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView

/**
 * Bottom padding for the part of the keyboard that covers this content. Content placed above a
 * bottom bar ends short of the window's bottom, so the full keyboard height would leave a gap.
 */
@Composable
fun Modifier.keyboardPadding(): Modifier {
  val density = LocalDensity.current
  val window = LocalView.current.rootView
  val keyboard = WindowInsets.ime.getBottom(density)
  var below by remember { mutableIntStateOf(0) }
  val overlap = (keyboard - below).coerceAtLeast(0)
  return onGloballyPositioned { below = (window.height - (it.positionInWindow().y + it.size.height)).toInt().coerceAtLeast(0) }
    .padding(bottom = with(density) { overlap.toDp() })
}
