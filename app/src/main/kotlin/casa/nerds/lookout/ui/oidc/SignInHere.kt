package casa.nerds.lookout.ui.oidc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.oidc.SignInState
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.cloud.CloudSignInSheet
import casa.nerds.lookout.ui.cloud.rememberSignInStatus
import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.Button

/** Whether [cluster] answers nothing before the person signs in to it. */
@Composable
fun rememberSignedOut(cluster: StoredCluster?): Boolean = rememberSignInStatus(cluster)?.needsSignIn() == true

/**
 * What opens the sign-in of [cluster] over the page or the sheet that calls it, which stays as it
 * is with all that was typed in it; null when it is not [needed], or when the cluster signs nobody
 * in. Once the person is signed in it closes by itself, and [onSignedIn] runs.
 */
@Composable
fun rememberSignIn(cluster: StoredCluster?, needed: Boolean = rememberSignedOut(cluster), onSignedIn: () -> Unit = {}): (() -> Unit)? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  var open by rememberSaveable(cluster?.key) { mutableStateOf(false) }
  val then by rememberUpdatedState(onSignedIn)
  if (cluster == null || (cluster.cloud == null && cluster.oidcIssuer == null)) return null
  val stop = { if (cluster.cloud != null) app.cloudSignIns.stop() else app.signIns.stop() }
  if (open) {
    val running by (if (cluster.cloud != null) app.cloudSignIns.running else app.signIns.running).collectAsStateWithLifecycle()
    val through = running?.let { it.cluster == cluster.key && it.state is SignInState.Done } == true
    LaunchedEffect(through) {
      if (through) {
        stop()
        open = false
        then()
      }
    }
    if (cluster.cloud != null) CloudSignInSheet(cluster) { open = false } else SignInSheet(cluster) { open = false }
  }
  val start = {
    // What an earlier sign-in ended on is not the outcome of this one.
    stop()
    open = true
  }
  return start.takeIf { needed }
}

/** In place of a sheet's own button while nobody is signed in: that it is so, and [signIn], the way back in. */
@Composable
fun SignInFirst(signIn: () -> Unit, modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    AnswerError(stringResource(R.string.notice_sign_in))
    Button(onClick = signIn, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.notice_fix_sign_in)) }
  }
}
