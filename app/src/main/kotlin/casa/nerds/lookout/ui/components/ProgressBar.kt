package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * A full-width bar: filled to [fraction] (0 to 1) over one neutral track, without the gap and the
 * dot Material draws by default, or moving while the amount is unknown when [fraction] is null.
 */
@Composable
fun ProgressBar(fraction: (() -> Float)?, modifier: Modifier = Modifier) {
  if (fraction == null) LinearProgressIndicator(modifier.fillMaxWidth())
  else LinearProgressIndicator(
      progress = { fraction().coerceIn(0f, 1f) },
      modifier = modifier.fillMaxWidth(),
      trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
      gapSize = 0.dp,
      drawStopIndicator = {},
    )
}
