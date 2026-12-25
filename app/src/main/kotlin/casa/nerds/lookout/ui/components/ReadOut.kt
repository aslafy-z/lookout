package casa.nerds.lookout.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/** How long a part of a page shows before it is marked as a live region: Compose looks for what changed ten times a second. */
private val KNOWN_AFTER = 200.milliseconds

/**
 * Has a screen reader read this part of the page out as it comes, and again when [of], what it
 * says, changes: at once or when the reader is idle, as [mode] says, never when it is null. What
 * it holds is read in one go. Compose tells a screen reader of a change only in a part it already
 * knew, so the part comes first and is marked as a live region [KNOWN_AFTER] later: the mark is
 * the change that is told. A row that scrolls back into its list is not read again.
 */
@Composable
fun Modifier.readOut(mode: LiveRegionMode?, of: Any? = null): Modifier {
  if (mode == null) return this
  var known by rememberSaveable(of) { mutableStateOf(false) }
  LaunchedEffect(of) {
    delay(KNOWN_AFTER)
    known = true
  }
  return semantics(mergeDescendants = true) { if (known) liveRegion = mode }
}

/** The tap of a row that opens something when [opens]. Another is no control: a screen reader reads what it holds in one go, without the word "disabled". */
fun Modifier.tapWhen(opens: Boolean, onClick: () -> Unit): Modifier =
  if (opens) clickable(onClick = onClick) else semantics(mergeDescendants = true) {}

/** Marks the row whose page shows beside the list, for the eye and for a screen reader. */
@Composable
fun Modifier.shownBeside(selected: Boolean): Modifier =
  if (selected) background(MaterialTheme.colorScheme.primaryContainer).semantics { this.selected = true } else this
