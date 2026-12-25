package casa.nerds.lookout.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Badge
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.BuildConfig
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.MainActivity
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.update.Channel
import casa.nerds.lookout.update.InstallBlock
import casa.nerds.lookout.update.UpdateSettings
import casa.nerds.lookout.update.UpdateState
import casa.nerds.lookout.update.WhatsNew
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

/** The Updates setting: the switch, the installed build, and the check, download and install on request. */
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
  val context = LocalContext.current
  val supporting =
    when {
      channel != null -> updatesSummary(channel)
      installed.moved -> stringResource(R.string.updates_moved)
      BuildConfig.CHANNEL == "dev" -> stringResource(R.string.updates_dev)
      else -> stringResource(R.string.updates_local)
    }
  Column(Modifier.fillMaxWidth()) {
    SwitchRow(stringResource(R.string.updates_setting), enabled, toggle, supporting = supporting, enabled = channel != null)
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column {
        Text(stringResource(R.string.updates_installed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
          if (channel == null) installed.versionName else stringResource(R.string.updates_installed_on, installed.versionName, channel.id),
          style = MaterialTheme.typography.bodyMedium,
          fontFamily = Mono,
        )
      }
      if (installed.moved) {
        FilledTonalButton(onClick = { downloadEdgeApp(context) }) { Text(stringResource(R.string.updates_moved_download)) }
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
            // A blocked install says why below: no promise of Android's question.
            stringResource(if (error?.blocked != null || app.packageManager.canRequestPackageInstalls()) R.string.updates_ready else R.string.updates_ready_allow, s.release.versionName)
          is UpdateState.Installing -> stringResource(R.string.updates_installing, s.release.versionName)
        }
      status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
      error?.let { e ->
        val blocked = e.blocked
        if (blocked == null) {
          Text(e.words, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        } else {
          val release = (state as? UpdateState.Ready)?.release ?: (state as? UpdateState.Available)?.release
          NoticeView(blocked.notice(), fixes = blockedFixes(activity, release?.tag))
        }
      }
      (state as? UpdateState.Downloading)?.let { ProgressBar({ it.progress }) }
      // Not read at each step of a download, only when another release is told.
      val news = remember(state.release?.versionCode, state == UpdateState.Checking) { if (state == UpdateState.Checking) null else app.updater.news() }
      news?.let { NewsFold(it) }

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

/** What a build changes, folded under its count: the new, then what was fixed, then what got faster. */
@Composable
private fun NewsFold(news: WhatsNew) {
  Details(title = stringResource(R.string.updates_news, news.count)) {
    news.sorts.forEach { (sort, titles) ->
      Text(
        stringResource(sort.title),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
      )
      titles.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
    if (news.older) Text(stringResource(R.string.updates_news_older), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
  }
}

/** What the notice of a blocked install can open: the "Install unknown apps" page, the security settings, the release page of [tag]. */
@Composable
private fun blockedFixes(activity: MainActivity?, tag: String?): Map<Fix, () -> Unit> {
  val context = LocalContext.current
  return buildMap {
    activity?.let { put(Fix.ALLOW_INSTALLS) { it.allowInstalls() } }
    put(Fix.SECURITY_SETTINGS) {
      // A trip of the app's own, once it started: coming back from Settings must not lock the app.
      if (runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }.isSuccess) (context.applicationContext as LookoutApplication).lock.ownTrip()
    }
    put(Fix.RELEASE_PAGE) { val _ = openBrowser(context, InstallBlock.releasePage(tag)) }
  }
}

/** Downloads the release found, then starts its install. On the application's scope: it goes on when the screen is left. */
private fun downloadAndInstall(app: LookoutApplication, activity: MainActivity?) {
  app.appScope.launch {
    app.updater.download()
    // installUpdate goes on only if the activity is still on screen; otherwise the release waits for a tap.
    if (app.updater.state.value is UpdateState.Ready) activity?.runOnUiThread { activity.installUpdate() }
  }
}

/**
 * The Settings gear, with a dot while a newer release is pending (found, downloading, downloaded
 * or installing) and its toast was dismissed: the reminder that stays. The Updates section of Settings is where it is acted on.
 */
@Composable
fun SettingsGear(onClick: () -> Unit, modifier: Modifier = Modifier) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val state by app.updater.state.collectAsStateWithLifecycle()
  val dismissed by app.updater.dismissed.collectAsStateWithLifecycle()
  val waiting = UpdateToastModel.gearDot(state, dismissed)
  val label = stringResource(if (waiting) R.string.settings_update_waiting else R.string.settings_title)
  IconButton(onClick = onClick, modifier = modifier) {
    BadgedBox(badge = { if (waiting) Badge(containerColor = MaterialTheme.colorScheme.primary) }) {
      Icon(painterResource(R.drawable.ic_settings), contentDescription = label)
    }
  }
}

/**
 * A dismissable toast at the bottom of the screen while a newer release waits: Update downloads
 * it if needed and starts the install, the cross hides it for that release, which then keeps only
 * the dot on the Settings gear. While the release downloads it shows the share done in place of
 * Update, and a spinner while Android takes the install; a download or an install that failed
 * gives Update back, with why under the title. It shows nothing otherwise, so it can sit over any
 * screen. A horizontal swipe past the threshold, either way and in every state, does what the
 * cross does; a shorter drag springs back. The cross stays the path TalkBack takes.
 */
@Composable
fun UpdateToast(modifier: Modifier = Modifier) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val activity = LocalActivity.current as? MainActivity
  val state by app.updater.state.collectAsStateWithLifecycle()
  val dismissed by app.updater.dismissed.collectAsStateWithLifecycle()
  val error by app.updater.error.collectAsStateWithLifecycle()
  val toast = UpdateToastModel.of(state, dismissed, error) ?: return
  val content = MaterialTheme.colorScheme.inverseOnSurface
  // One state per release: a swiped one never leaves the next release's toast off screen.
  val swipe = key(toast.release.versionCode) { rememberSwipeToDismissBoxState() }
  SwipeToDismissBox(
    state = swipe,
    backgroundContent = {},
    modifier = modifier,
    onDismiss = { app.updater.dismiss(toast.release) },
  ) {
    Snackbar(
      action = {
        when (toast) {
          is UpdateToastModel.Offer ->
            TextButton(
              onClick = { if (state is UpdateState.Ready) activity?.installUpdate() else downloadAndInstall(app, activity) },
              colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
            ) {
              Text(stringResource(R.string.updates_toast_update))
            }
          is UpdateToastModel.Downloading -> {
            val described = stringResource(R.string.updates_toast_progress, toast.percent)
            // In the place of Update, and as tall, so the toast keeps its size; in the words' color, as it takes no tap.
            Row(
              Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp).clearAndSetSemantics { contentDescription = described },
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CircularProgressIndicator(progress = { toast.progress }, modifier = Modifier.size(24.dp), color = content, trackColor = MaterialTheme.colorScheme.outline)
              Text(stringResource(R.string.updates_toast_percent, toast.percent), color = content, style = MaterialTheme.typography.labelLarge)
            }
          }
          is UpdateToastModel.Installing -> {
            val described = stringResource(R.string.updates_toast_installing_progress)
            Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp).clearAndSetSemantics { contentDescription = described }, contentAlignment = Alignment.Center) {
              CircularProgressIndicator(Modifier.size(24.dp), color = content, trackColor = Color.Transparent)
            }
          }
        }
      },
      dismissAction = {
        IconButton(onClick = { app.updater.dismiss(toast.release) }) {
          Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.updates_toast_dismiss))
        }
      },
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          when (toast) {
            is UpdateToastModel.Offer -> stringResource(R.string.updates_toast, toast.release.versionName)
            is UpdateToastModel.Downloading -> stringResource(R.string.updates_toast_downloading, toast.release.versionName)
            is UpdateToastModel.Installing -> stringResource(R.string.updates_toast_installing, toast.release.versionName)
          }
        )
        (toast as? UpdateToastModel.Offer)?.failure?.let { AnswerError(it, style = MaterialTheme.typography.bodySmall, color = content) }
      }
    }
  }
}

/**
 * Once, on an edge build of the regular app ([casa.nerds.lookout.update.InstalledBuild.moved]):
 * where edge went, with its download. Closing
 * it or following the download hides it for good; the Updates section of Settings keeps saying it.
 */
@Composable
fun MovedToast(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val shows by app.updates.movedToast.collectAsStateWithLifecycle()
  if (!shows) return
  Snackbar(
    modifier = modifier,
    action = {
      TextButton(
        onClick = { downloadEdgeApp(context) },
        colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
      ) {
        Text(stringResource(R.string.updates_moved_toast_download))
      }
    },
    dismissAction = {
      IconButton(onClick = { app.updates.movedSaid() }) {
        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.updates_moved_toast_dismiss))
      }
    },
  ) {
    Text(stringResource(R.string.updates_moved))
  }
}

/** Opens the download of Lookout Edge in the browser; the toast of the move has done its part then. */
private fun downloadEdgeApp(context: Context) {
  (context.applicationContext as LookoutApplication).updates.movedSaid()
  val _ = openBrowser(context, UpdateSettings.EDGE_APP_APK)
}
