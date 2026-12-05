package casa.nerds.lookout.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import casa.nerds.lookout.LookoutApplication
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import kotlinx.coroutines.launch

/**
 * The introduction, one page per entry of [steps], covering the app. Everything that moves
 * between pages sits in one row at the bottom, under the thumb: Back, the progress dots and
 * the button that moves on. A swipe turns the page too.
 *
 * [onDone] runs after the last step. [onCancel] is set when leaving from the first page should
 * close the introduction (a replay); without it, Back there leaves the app.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit, onCancel: (() -> Unit)?, steps: List<OnboardingStep> = onboardingSteps((LocalContext.current.applicationContext as LookoutApplication).updates.available)) {
  val pager = rememberPagerState { steps.size }
  val scope = rememberCoroutineScope()
  val page = pager.currentPage
  val canGoBack = page > 0 || onCancel != null
  val goBack: () -> Unit = { if (page > 0) scope.launch { pager.animateScrollToPage(page - 1) } else onCancel?.invoke() }

  BackHandler(enabled = canGoBack, onBack = goBack)
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
      HorizontalPager(pager, Modifier.weight(1f), verticalAlignment = Alignment.Top) { steps[it].content() }
      Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = goBack, enabled = canGoBack) { Text(stringResource(R.string.back)) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { StepDots(page, steps.size) }
        val forward = steps[page].forward()
        val goOn: () -> Unit = { if (page < steps.lastIndex) scope.launch { pager.animateScrollToPage(page + 1) } else onDone() }
        if (forward.skips) FilledTonalButton(onClick = goOn) { Text(stringResource(forward.label)) } else Button(onClick = goOn) { Text(stringResource(forward.label)) }
      }
    }
  }
}

/** One dot per step, the current one drawn as a longer pill. */
@Composable
private fun StepDots(current: Int, count: Int) {
  val position = stringResource(R.string.onboarding_progress, current + 1, count)
  Row(Modifier.clearAndSetSemantics { contentDescription = position }, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    repeat(count) { i ->
      val width by animateDpAsState(if (i == current) 24.dp else 8.dp, label = "dot")
      Box(Modifier.size(width, 8.dp).background(if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape))
    }
  }
}

/**
 * The layout every step shares: what the step is about at the top, what there is to tap at the
 * bottom, next to the buttons. Scrolls when the two do not fit.
 */
@Composable
internal fun StepPage(title: String, text: String, lead: @Composable () -> Unit = {}, body: @Composable ColumnScope.() -> Unit) {
  BoxWithConstraints(Modifier.fillMaxSize()) {
    Column(
      Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 20.dp).padding(top = 24.dp, bottom = 8.dp),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lead()
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = body)
    }
  }
}
