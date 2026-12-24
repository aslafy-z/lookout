package casa.nerds.lookout.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle

/**
 * Why what a button asked for failed, in red near it, or in [color] where red does not read (a
 * toast). It is a live region, for a screen reader to read it out: the focus is still on the
 * button, where nothing changed.
 */
@Composable
fun AnswerError(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium, color: Color = MaterialTheme.colorScheme.error) {
  Selectable { Text(text, style = style, color = color, modifier = modifier.semantics { liveRegion = LiveRegionMode.Assertive }) }
}
