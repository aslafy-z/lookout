package casa.nerds.lookout.ui.oidc

import casa.nerds.lookout.ui.components.text
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.oidc.SignInState
import casa.nerds.lookout.oidc.SignInWay
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.timeLeft
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Signs in to the issuer of [cluster]: the code and the address of the device grant, or the
 * browser of the redirect flow. Opening it starts a sign-in, closing it ends the one that runs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignInSheet(cluster: StoredCluster, onClose: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val running by app.signIns.running.collectAsStateWithLifecycle()
  val state = running?.takeIf { it.cluster == cluster.key }?.state
  var noBrowser by rememberSaveable { mutableStateOf(false) }
  val browse: (String) -> Unit = { noBrowser = !openBrowser(context, it) }
  val start: (SignInWay) -> Unit = { way -> scope.launch { app.signIn(cluster, way) } }
  val close = {
    app.signIns.stop()
    onClose()
  }

  // A sign-in that already runs for this cluster (the screen was rebuilt) is shown as it is.
  LaunchedEffect(cluster.key) {
    val shown = app.signIns.running.value?.takeIf { it.cluster == cluster.key }?.state
    if (shown == null || shown is SignInState.Done || shown is SignInState.Failed) app.signIn(cluster, SignInWay.AUTO)
  }
  // The redirect flow has nothing to read first: its browser opens on its own, once.
  var opened by rememberSaveable { mutableStateOf<String?>(null) }
  LaunchedEffect(state) {
    if (state is SignInState.Browser && opened != state.url) {
      opened = state.url
      browse(state.url)
    }
  }

  ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      Text(stringResource(R.string.oidc_sheet_title, cluster.context), style = MaterialTheme.typography.headlineSmall)
      when (state) {
        null, SignInState.Starting ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            Text(stringResource(R.string.oidc_starting, cluster.oidcIssuer.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        is SignInState.Device -> {
          Text(stringResource(R.string.oidc_device_text), style = MaterialTheme.typography.bodyMedium)
          Copyable(stringResource(R.string.oidc_code), state.userCode, large = true)
          Copyable(stringResource(R.string.oidc_address), state.verificationUri)
          val left by produceState(state.expiresAt - System.currentTimeMillis() / 1000, state) {
            while (true) {
              value = state.expiresAt - System.currentTimeMillis() / 1000
              delay(1_000)
            }
          }
          Text(stringResource(R.string.oidc_device_waiting, timeLeft(left)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is SignInState.Browser -> Text(stringResource(R.string.oidc_browser_text), style = MaterialTheme.typography.bodyMedium)
        is SignInState.Done -> Text(state.who?.let { stringResource(R.string.oidc_done, it) } ?: stringResource(R.string.oidc_done_anonymous), style = MaterialTheme.typography.bodyLarge)
        is SignInState.Failed -> Selectable { Text(state.message.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
      }
      if (noBrowser) Text(stringResource(R.string.oidc_no_browser), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

      when (state) {
        is SignInState.Device -> {
          MainButton(stringResource(R.string.oidc_open_browser)) { browse(state.openUri) }
          TextButton(onClick = { start(SignInWay.REDIRECT) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.oidc_use_redirect)) }
        }
        is SignInState.Browser -> MainButton(stringResource(R.string.oidc_open_browser)) { browse(state.url) }
        is SignInState.Done -> MainButton(stringResource(R.string.oidc_close), close)
        is SignInState.Failed -> {
          MainButton(stringResource(R.string.oidc_retry)) { start(SignInWay.AUTO) }
          TextButton(onClick = { start(SignInWay.REDIRECT) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.oidc_use_redirect)) }
        }
        null, SignInState.Starting -> Unit
      }
      if (state !is SignInState.Done) TextButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

@Composable
private fun MainButton(label: String, onClick: () -> Unit) {
  Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(label) }
}

/** A value to type or open elsewhere, selectable, with its copy button. */
@Composable
private fun Copyable(label: String, value: String, large: Boolean = false) {
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Selectable { Text(value, fontFamily = Mono, style = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface) }
      }
      CopyButton(label) { value }
    }
  }
}

/**
 * Opens [url] in a Custom Tab of the phone's browser: the extra asks for one, so the page opens
 * in the app's own task and closing it comes back here. False when no browser takes it.
 */
private fun openBrowser(context: Context, url: String): Boolean {
  val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).putExtras(Bundle().apply { putBinder(EXTRA_CUSTOM_TAB_SESSION, null) })
  return try {
    // A trip of the app's own: coming back from the browser must not lock the app.
    (context.applicationContext as LookoutApplication).lock.ownTrip()
    context.startActivity(intent)
    true
  } catch (e: ActivityNotFoundException) {
    false
  }
}

private const val EXTRA_CUSTOM_TAB_SESSION = "android.support.customtabs.extra.SESSION"
