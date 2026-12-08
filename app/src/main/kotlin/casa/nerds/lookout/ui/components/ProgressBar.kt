package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.LookoutTheme

/** The share from which what is used of something is worth a look: a bar turns warm, a line says so. */
const val USAGE_WARN = 0.85f

/**
 * A full-width bar: filled to [fraction] (0 to 1) over one neutral track, without the gap and the
 * dot Material draws by default, or moving while the amount is unknown when [fraction] is null.
 * The fill is gray. A bar that measures what is used of a room that can run out passes
 * [warnFrom], and its fill takes the warning color from that share on; [failing] gives it the
 * broken color, for a room about to refuse more, as the page says next to it.
 */
@Composable
fun ProgressBar(fraction: (() -> Float)?, modifier: Modifier = Modifier, warnFrom: Float? = null, failing: Boolean = false) {
  val colors = LookoutTheme.colors
  val track = MaterialTheme.colorScheme.surfaceContainerHighest
  if (fraction == null) LinearProgressIndicator(modifier.fillMaxWidth(), color = colors.usage, trackColor = track)
  else LinearProgressIndicator(
      progress = { fraction().coerceIn(0f, 1f) },
      modifier = modifier.fillMaxWidth(),
      color =
        when {
          failing -> colors.glyphFail
          warnFrom != null && fraction() >= warnFrom -> colors.glyphWarn
          else -> colors.usage
        },
      trackColor = track,
      gapSize = 0.dp,
      drawStopIndicator = {},
    )
}
