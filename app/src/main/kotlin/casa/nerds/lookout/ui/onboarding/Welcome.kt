package casa.nerds.lookout.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LargeScreen
import casa.nerds.lookout.navigation.NavPlace
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.DemoTag
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Mark
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.FirstRun
import casa.nerds.lookout.ui.theme.Mono

/** The column of a first-run screen: the window's width on a phone, a sheet's in the middle of a larger one. */
@Composable
private fun FirstRunFrame(content: @Composable () -> Unit) {
  CoversApp()
  val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { LargeScreen.of(it.width.toDp(), it.height.toDp()) } }
  val width = if (window.nav == NavPlace.PHONE) Modifier.fillMaxWidth() else Modifier.widthIn(max = 560.dp)
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(width.fillMaxHeight().windowInsetsPadding(WindowInsets.safeDrawing)) { content() } }
  }
}

/** The two buttons at the foot of a welcome: the main way on, and the demo. */
@Composable
private fun WelcomeActions(main: String, onMain: () -> Unit, demo: String, onDemo: () -> Unit, demoTonal: Boolean) {
  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(onClick = onMain, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(main) }
    if (demoTonal) FilledTonalButton(onClick = onDemo, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(demo) }
    else TextButton(onClick = onDemo, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(demo) }
  }
}

/** One line of the preview: a glyph, the name of what fails in Mono, and why. */
@Composable
private fun PreviewRow(health: Health, name: String, why: String) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    HealthGlyph(health, size = 16.dp)
    Column(Modifier.weight(1f)) {
      Text(name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** What Lookout shows first, from the demo: three things that need a person, in the rows of Now. */
@Composable
private fun NowPreview() {
  Surface(shape = FirstRun.hero, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
        Text(stringResource(R.string.aw_welcome_preview_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        DemoTag()
      }
      PreviewRow(Health.FAIL, stringResource(R.string.aw_welcome_row1_name), stringResource(R.string.aw_welcome_row1_why))
      PreviewRow(Health.FAIL, stringResource(R.string.aw_welcome_row2_name), stringResource(R.string.aw_welcome_row2_why))
      PreviewRow(Health.WARN, stringResource(R.string.aw_welcome_row3_name), stringResource(R.string.aw_welcome_row3_why))
    }
  }
}

/** A promise of the welcome, with its icon. */
@Composable
private fun Promise(icon: Int, text: String) {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/**
 * Flow A's welcome: the mark, a headline that says what Lookout does, a preview of Now made of
 * its own rows, three promises that answer "can I trust it", then Add a cluster and the demo.
 */
@Composable
fun WelcomeA(onAdd: () -> Unit, onDemo: () -> Unit) {
  FirstRunFrame {
    Column(Modifier.fillMaxSize()) {
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Mark(FirstRun.markSize)
        Text(stringResource(R.string.aw_welcome_a_title), style = FirstRun.display)
        Text(stringResource(R.string.aw_welcome_a_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        NowPreview()
        Spacer(Modifier.height(8.dp))
        Promise(R.drawable.ic_device, stringResource(R.string.aw_promise_install))
        Promise(R.drawable.ic_lock, stringResource(R.string.aw_promise_device))
        Promise(R.drawable.ic_shield, stringResource(R.string.aw_promise_writes))
      }
      WelcomeActions(stringResource(R.string.settings_add_cluster), onAdd, stringResource(R.string.demo_offer_title), onDemo, demoTonal = true)
    }
  }
}

/**
 * Flow B's welcome: one bold surface in the accent's container with the mark and a short
 * headline, a line under it, Get started, and the demo as a text button.
 */
@Composable
fun WelcomeB(onAdd: () -> Unit, onDemo: () -> Unit) {
  FirstRunFrame {
    Column(Modifier.fillMaxSize()) {
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Surface(shape = FirstRun.hero, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(24.dp).padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.background, Corners.pill), contentAlignment = Alignment.Center) { Mark(FirstRun.markSize) }
            Text(stringResource(R.string.aw_welcome_b_title), style = FirstRun.display, color = MaterialTheme.colorScheme.onPrimaryContainer)
          }
        }
        Text(stringResource(R.string.aw_welcome_b_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Promise(R.drawable.ic_device, stringResource(R.string.aw_promise_install))
          Promise(R.drawable.ic_lock, stringResource(R.string.aw_promise_device))
        }
      }
      WelcomeActions(stringResource(R.string.aw_get_started), onAdd, stringResource(R.string.aw_demo_first), onDemo, demoTonal = false)
    }
  }
}

/**
 * Flow C's welcome, a sheet over the demo already open behind it: what the person looks at, and
 * the two ways on, their own cluster or a look around first.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun WelcomeSheetC(onAdd: () -> Unit, onLook: () -> Unit) {
  Sheet(onDismissRequest = onLook, sheetState = rememberSheetState()) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Mark(48.dp)
      Text(stringResource(R.string.aw_welcome_c_title), style = MaterialTheme.typography.headlineMedium)
      Text(stringResource(R.string.aw_welcome_c_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Promise(R.drawable.ic_device, stringResource(R.string.aw_promise_install))
      Promise(R.drawable.ic_lock, stringResource(R.string.aw_promise_device))
      Spacer(Modifier.height(4.dp))
      Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.aw_add_mine)) }
      TextButton(onClick = onLook, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.aw_look_around)) }
    }
  }
}
