package casa.nerds.lookout.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.oidc.SignInCard
import casa.nerds.lookout.ui.settings.AddConfigCard
import casa.nerds.lookout.ui.settings.ClusterRow
import casa.nerds.lookout.ui.settings.ImportNotice
import casa.nerds.lookout.ui.settings.rememberConfigImports
import casa.nerds.lookout.ui.settings.rememberUpdatesToggle
import casa.nerds.lookout.ui.settings.updatesSummary
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/**
 * The button that moves on from a step. [skips] is set while the step still offers something
 * that was not done: the button then steps back visually, so the offer stays the main action.
 */
class Forward(@StringRes val label: Int, val skips: Boolean = false)

/**
 * A page of the introduction. [forward] can follow what the step has set up so far ("Skip for
 * now" until a cluster is in, "Next" after).
 */
class OnboardingStep(val forward: @Composable () -> Forward, val content: @Composable () -> Unit)

private val Welcome =
  OnboardingStep(forward = { Forward(R.string.onboarding_start) }) {
    StepPage(
      stringResource(R.string.onboarding_welcome_title),
      stringResource(R.string.onboarding_welcome_text),
      lead = { Icon(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, tint = LookoutTheme.colors.machine, modifier = Modifier.size(96.dp)) },
    ) {
      Feature(R.drawable.ic_now, R.string.tab_now, R.string.onboarding_now_text)
      Feature(R.drawable.ic_orbit, R.string.tab_orbit, R.string.onboarding_machines_text)
      Feature(R.drawable.ic_events, R.string.onboarding_events_title, R.string.onboarding_events_text)
      Feature(R.drawable.ic_search, R.string.tab_search, R.string.onboarding_search_text)
    }
  }

@Composable
private fun Feature(@DrawableRes icon: Int, @StringRes title: Int, @StringRes text: Int) {
  Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    Column {
      Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
      Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

private val Cluster =
  OnboardingStep(
    forward = {
      val app = LocalContext.current.applicationContext as LookoutApplication
      val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
      if (clusters.isEmpty()) Forward(R.string.onboarding_skip, skips = true) else Forward(R.string.onboarding_next)
    }
  ) {
    val app = LocalContext.current.applicationContext as LookoutApplication
    val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
    val selected by app.clusters.selected.collectAsStateWithLifecycle()
    val pairs by app.talos.pairs.collectAsStateWithLifecycle()
    val talosConfigs by app.talos.configs.collectAsStateWithLifecycle()
    var notice by remember { mutableStateOf<String?>(null) }
    val imports = rememberConfigImports { notice = it }
    val paired = talosConfigs.firstOrNull { it.key == pairs[selected?.key] }

    StepPage(stringResource(R.string.settings_add_cluster), stringResource(R.string.settings_add_text)) {
      if (clusters.isNotEmpty()) {
        Text(stringResource(R.string.onboarding_pick), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        clusters.forEach { c -> ClusterRow(c, c == selected, onSelect = { app.clusters.select(c) }) }
        selected?.let { SignInCard(it) }
      }
      notice?.let { ImportNotice(it) }
      AddConfigCard(stringResource(R.string.config_add_kube), stringResource(R.string.config_add_kube_text), onFile = imports.pickKubeconfig, onPaste = { imports.paste(null) })
      // A talosconfig is paired with the cluster in use, so there has to be one.
      AddConfigCard(
        stringResource(R.string.config_add_talos),
        when {
          paired != null -> stringResource(R.string.fleet_talos_paired, paired.context)
          selected == null -> stringResource(R.string.config_add_talos_needs_cluster)
          else -> stringResource(R.string.config_add_talos_text)
        },
        onFile = { imports.pickTalosconfig(null) },
        onPaste = { imports.paste(null) },
        machine = true,
        enabled = selected != null,
      )
    }
  }

private val Lock =
  OnboardingStep(
    forward = {
      val app = LocalContext.current.applicationContext as LookoutApplication
      val enabled by app.lock.enabled.collectAsStateWithLifecycle()
      if (enabled) Forward(R.string.onboarding_next) else Forward(R.string.lock_not_now, skips = true)
    }
  ) {
    StepPage(stringResource(R.string.onboarding_lock_title), stringResource(R.string.onboarding_lock_text)) { LockSettings() }
  }

/** Offered only to a build installed outside an app store, which has a release channel to follow. */
private val Updates =
  OnboardingStep(
    forward = {
      val app = LocalContext.current.applicationContext as LookoutApplication
      val enabled by app.updates.enabled.collectAsStateWithLifecycle()
      if (enabled) Forward(R.string.onboarding_next) else Forward(R.string.lock_not_now, skips = true)
    }
  ) {
    val app = LocalContext.current.applicationContext as LookoutApplication
    val enabled by app.updates.enabled.collectAsStateWithLifecycle()
    val toggle = rememberUpdatesToggle()
    StepPage(stringResource(R.string.onboarding_updates_title), stringResource(R.string.onboarding_updates_text)) {
      Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.updates_setting), style = MaterialTheme.typography.titleMedium)
            app.updates.installed.channel?.let { Text(updatesSummary(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
          Switch(checked = enabled, onCheckedChange = toggle)
        }
      }
    }
  }

private val Done =
  OnboardingStep(forward = { Forward(R.string.onboarding_open) }) {
    val app = LocalContext.current.applicationContext as LookoutApplication
    val selected by app.clusters.selected.collectAsStateWithLifecycle()
    val pairs by app.talos.pairs.collectAsStateWithLifecycle()
    val talosConfigs by app.talos.configs.collectAsStateWithLifecycle()
    val locked by app.lock.enabled.collectAsStateWithLifecycle()
    val updates by app.updates.enabled.collectAsStateWithLifecycle()
    val paired = talosConfigs.firstOrNull { it.key == pairs[selected?.key] }

    StepPage(stringResource(R.string.onboarding_done_title), stringResource(R.string.onboarding_done_text)) {
      Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Fact(stringResource(R.string.onboarding_done_cluster), selected?.context ?: stringResource(R.string.onboarding_none), mono = selected != null)
          Fact(stringResource(R.string.onboarding_done_talos), paired?.context ?: stringResource(R.string.onboarding_none), mono = paired != null)
          Fact(stringResource(R.string.lock_setting), stringResource(if (locked) R.string.onboarding_on else R.string.onboarding_off))
          if (app.updates.available) Fact(stringResource(R.string.updates_section), stringResource(if (updates) R.string.onboarding_on else R.string.onboarding_off))
        }
      }
    }
  }

@Composable
private fun Fact(label: String, value: String, mono: Boolean = false) {
  Row {
    // One width for every label, so the values line up.
    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(112.dp))
    Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = if (mono) Mono else null, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
  }
}

/**
 * The introduction in order, with the Updates step only when [updates] are available. A new step
 * is one more entry here: the pager, the dots and Back follow the list.
 */
fun onboardingSteps(updates: Boolean): List<OnboardingStep> = listOfNotNull(Welcome, Cluster, Lock, Updates.takeIf { updates }, Done)
