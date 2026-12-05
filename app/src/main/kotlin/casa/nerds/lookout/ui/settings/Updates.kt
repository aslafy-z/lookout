package casa.nerds.lookout.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.MainActivity
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.update.Channel
import casa.nerds.lookout.update.UpdateState
import java.time.Instant
import kotlinx.coroutines.launch

/**
 * Turns automatic updates on or off. Turning them on asks once for the notification permission,
 * which tells the owner when a build waits for a tap; updates are on whatever the answer.
 */
@Composable
fun rememberUpdatesToggle(): (Boolean) -> Unit {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { scope.launch { app.updates.setEnabled(true) } }
  return { on ->
    if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
      askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
      scope.launch { app.updates.setEnabled(on) }
    }
  }
}

/** What automatic updates do for a build of [channel], in two sentences. */
@Composable
fun updatesSummary(channel: Channel): String =
  stringResource(R.string.updates_setting_text, stringResource(if (channel == Channel.EDGE) R.string.updates_follow_edge else R.string.updates_follow_stable))

/** The Updates card of Settings: the switch, the installed build, and the check, download and install on request. */
@Composable
fun UpdatesSettings() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val activity = LocalActivity.current as? MainActivity
  val installed = app.updates.installed
  val channel = installed.channel
  val enabled by app.updates.enabled.collectAsStateWithLifecycle()
  val state by app.updater.state.collectAsStateWithLifecycle()
  val error by app.updater.error.collectAsStateWithLifecycle()
  val lastCheck by app.updater.lastCheck.collectAsStateWithLifecycle()
  val toggle = rememberUpdatesToggle()
  val scope = rememberCoroutineScope()
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.updates_setting), style = MaterialTheme.typography.titleMedium)
          Text(
            if (channel == null) stringResource(R.string.updates_local) else updatesSummary(channel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(checked = enabled, onCheckedChange = toggle, enabled = channel != null)
      }
      Column {
        Text(stringResource(R.string.updates_installed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
          if (channel == null) installed.versionName else stringResource(R.string.updates_installed_on, installed.versionName, channel.id),
          style = MaterialTheme.typography.bodyMedium,
          fontFamily = Mono,
        )
      }
      if (channel == null) return@Column

      val status =
        when (val s = state) {
          UpdateState.Idle ->
            when {
              error != null -> null
              lastCheck == null -> stringResource(R.string.updates_never)
              else -> stringResource(R.string.updates_current, agoPhrase(lastCheck?.let(Instant::ofEpochMilli), Instant.now()))
            }
          UpdateState.Checking -> stringResource(R.string.updates_checking)
          is UpdateState.Available -> stringResource(R.string.updates_available, s.release.versionName)
          is UpdateState.Downloading -> stringResource(R.string.updates_downloading, s.release.versionName, (s.progress * 100).toInt())
          is UpdateState.Ready ->
            stringResource(if (app.packageManager.canRequestPackageInstalls()) R.string.updates_ready else R.string.updates_ready_allow, s.release.versionName)
          is UpdateState.Installing -> stringResource(R.string.updates_installing, s.release.versionName)
        }
      status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
      error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
      (state as? UpdateState.Downloading)?.let { LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth()) }

      when (state) {
        UpdateState.Idle, UpdateState.Checking ->
          FilledTonalButton(onClick = { scope.launch { app.updater.check() } }, enabled = state == UpdateState.Idle) { Text(stringResource(R.string.updates_check)) }
        // Check now stays next to the action: the release found may have been replaced since.
        is UpdateState.Available ->
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { downloadAndInstall(app, activity) }) { Text(stringResource(R.string.updates_download)) }
            OutlinedButton(onClick = { scope.launch { app.updater.check() } }) { Text(stringResource(R.string.updates_check)) }
          }
        is UpdateState.Ready ->
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { activity?.installUpdate() }) { Text(stringResource(R.string.updates_install)) }
            OutlinedButton(onClick = { scope.launch { app.updater.check() } }) { Text(stringResource(R.string.updates_check)) }
          }
        is UpdateState.Downloading, is UpdateState.Installing -> Unit
      }
    }
  }
}

/** Downloads the release found, then starts its install. On the application's scope: it goes on when the screen is left. */
private fun downloadAndInstall(app: LookoutApplication, activity: MainActivity?) {
  app.appScope.launch {
    app.updater.download()
    // An activity destroyed during the download cannot ask for the install; the prompt of the next one offers it.
    if (app.updater.state.value is UpdateState.Ready) activity?.runOnUiThread { if (!activity.isDestroyed) activity.installUpdate() }
  }
}

/**
 * The in-app prompt for a newer release, found or already downloaded: Update downloads it if
 * needed and starts the install, Later hides the prompt for that release until the next app
 * start. It shows nothing when there is no update, so it can sit over any screen.
 */
@Composable
fun UpdatePrompt(modifier: Modifier = Modifier) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val activity = LocalActivity.current as? MainActivity
  val state by app.updater.state.collectAsStateWithLifecycle()
  val error by app.updater.error.collectAsStateWithLifecycle()
  val postponed by app.updater.postponed.collectAsStateWithLifecycle()
  val release =
    when (val s = state) {
      is UpdateState.Available -> s.release
      is UpdateState.Downloading -> s.release
      is UpdateState.Ready -> s.release
      is UpdateState.Installing -> s.release
      UpdateState.Idle, UpdateState.Checking -> return
    }
  if (postponed == release.versionCode) return
  val waiting = state is UpdateState.Available || state is UpdateState.Ready
  Surface(shape = RoundedCornerShape(24.dp), color = LookoutTheme.colors.machineContainer, shadowElevation = 6.dp, modifier = modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(stringResource(R.string.updates_prompt_title, release.versionName), style = MaterialTheme.typography.titleMedium, color = LookoutTheme.colors.onMachineContainer)
      val text =
        when (val s = state) {
          is UpdateState.Downloading -> stringResource(R.string.updates_downloading, release.versionName, (s.progress * 100).toInt())
          is UpdateState.Installing -> stringResource(R.string.updates_installing, release.versionName)
          is UpdateState.Ready -> stringResource(if (app.packageManager.canRequestPackageInstalls()) R.string.updates_prompt_ready else R.string.updates_prompt_allow)
          else -> stringResource(R.string.updates_prompt_available, app.updates.installed.versionName)
        }
      Text(text, style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.onMachineContainer)
      error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
      (state as? UpdateState.Downloading)?.let { LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth()) }
      if (waiting) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(onClick = { if (state is UpdateState.Ready) activity?.installUpdate() else downloadAndInstall(app, activity) }) { Text(stringResource(R.string.updates_prompt_update)) }
          TextButton(onClick = { app.updater.postpone(release) }) { Text(stringResource(R.string.updates_prompt_later)) }
        }
      }
    }
  }
}
