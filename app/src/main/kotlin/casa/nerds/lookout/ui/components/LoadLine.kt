package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.R
import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.data.Wait
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest

/** How long a page waits on its own before the line shows: a read that answers sooner shows nothing. */
val SHOW_AFTER = 500.milliseconds

/** How long the line stays once shown, so a read that ends just after it showed does not flash it. */
val MIN_SHOWN = 500.milliseconds

/**
 * The wait to show for the page's waits [this]: a person's or a change's at once, an overdue
 * read only once it lasted [showAfter]; once shown, for [minShown] at least. A wait that comes
 * while the line is still shown keeps it, so two reads in a row make one line.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun Flow<Wait?>.lineShown(showAfter: Duration = SHOW_AFTER, minShown: Duration = MIN_SHOWN, time: TimeSource = TimeSource.Monotonic): Flow<Wait?> = flow {
  var shownAt: TimeMark? = null
  emitAll(
    distinctUntilChanged().transformLatest { wait ->
      val since = shownAt
      if (wait != null) {
        if (since == null) {
          if (wait == Wait.OVERDUE) delay(showAfter)
          shownAt = time.markNow()
        }
        emit(wait)
      } else if (since != null) {
        delay(minShown - since.elapsedNow())
        shownAt = null
        emit(null)
      }
    }
  )
}

/**
 * The line along the top of a page while it is brought up to date: an indeterminate bar, gray
 * as every bar of progress, 2 dp over the top of the header, which it never moves. A screen
 * reader hears "Updating" when a person or a change waits for it, not for an overdue read.
 */
@Composable
fun LoadLine(page: PageReads, modifier: Modifier = Modifier) {
  val shown by remember(page) { page.waiting.lineShown() }.collectAsStateWithLifecycle(null)
  val wait = shown ?: return
  val updating = stringResource(R.string.load_updating)
  LinearProgressIndicator(
    modifier =
      modifier.fillMaxWidth().height(2.dp).semantics {
        contentDescription = updating
        if (wait != Wait.OVERDUE) liveRegion = LiveRegionMode.Polite
      },
    color = LookoutTheme.colors.usage,
    trackColor = Color.Transparent,
    strokeCap = StrokeCap.Butt,
    gapSize = 0.dp,
  )
}
