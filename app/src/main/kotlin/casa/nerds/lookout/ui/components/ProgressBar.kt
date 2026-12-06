package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * A full-width bar: filled to [fraction] (0 to 1) without the dot Material draws at the end of
 * the track, or moving while the amount is unknown when [fraction] is null.
 */
@Composable
fun ProgressBar(fraction: (() -> Float)?, modifier: Modifier = Modifier) {
  if (fraction == null) LinearProgressIndicator(modifier.fillMaxWidth())
  else LinearProgressIndicator(progress = { fraction().coerceIn(0f, 1f) }, modifier = modifier.fillMaxWidth(), drawStopIndicator = {})
}
