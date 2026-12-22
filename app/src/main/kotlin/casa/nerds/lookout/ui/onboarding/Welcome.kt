package casa.nerds.lookout.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.DemoTag
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Mark
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.welcome

/** The first screen: what Lookout does, what it looks like, what it asks for, then the two ways in. */
@Composable
internal fun Welcome(onAdd: () -> Unit, onDemo: () -> Unit) {
  Page(
    foot = {
      // Side by side where the window is short (a phone on its side), so the page above keeps most of it.
      if (with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < SHORT) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Ways(onAdd, onDemo, Modifier.weight(1f)) }
      } else Ways(onAdd, onDemo, Modifier.fillMaxWidth())
    }
  ) {
    Mark(56.dp, Modifier.padding(top = 24.dp, bottom = 16.dp))
    Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.welcome, modifier = Modifier.semantics { heading() })
    Text(stringResource(R.string.welcome_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp))
    NowPreview()
    Column(Modifier.padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Promise(R.drawable.ic_device, stringResource(R.string.welcome_no_install))
      Promise(R.drawable.ic_lock, stringResource(R.string.welcome_no_account))
      Promise(R.drawable.ic_shield, stringResource(R.string.welcome_dry_run))
    }
  }
}

private val SHORT = 480.dp

/** The two ways in, each button sized by [each]. */
@Composable
private fun Ways(onAdd: () -> Unit, onDemo: () -> Unit, each: Modifier) {
  Button(onClick = onAdd, modifier = each.heightIn(min = 56.dp)) { Text(stringResource(R.string.settings_add_cluster)) }
  FilledTonalButton(onClick = onDemo, modifier = each.heightIn(min = 56.dp)) { Text(stringResource(R.string.demo_offer_title)) }
}

/** Three items of the demo's Now, in the look of its rows: the picture of the app, with nothing to tap. */
@Composable
private fun NowPreview() {
  Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, Corners.card).padding(16.dp)) {
    Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.tab_now), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
      DemoTag()
    }
    PreviewRow(Health.FAIL, stringResource(R.string.welcome_pod), stringResource(R.string.welcome_pod_why))
    PreviewRow(Health.FAIL, stringResource(R.string.welcome_job), stringResource(R.string.welcome_job_why))
    PreviewRow(Health.WARN, stringResource(R.string.welcome_certificate), stringResource(R.string.welcome_certificate_why))
  }
}

@Composable
private fun PreviewRow(health: Health, name: String, why: String) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    HealthGlyph(health, size = 16.dp)
    Column(Modifier.weight(1f)) {
      Text(name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
      Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** One thing a person asks before handing over a kubeconfig, answered in a line. */
@Composable
private fun Promise(@DrawableRes icon: Int, text: String) {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
