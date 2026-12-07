package casa.nerds.lookout.ui.oidc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.oidc.OidcSession
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.cloud.CloudSignInCard
import casa.nerds.lookout.ui.theme.Corners

/**
 * The OpenID Connect session of [cluster]; null for a cluster that signs in another way, and
 * until its stored tokens are read.
 */
@Composable
fun rememberOidcSession(cluster: StoredCluster?): OidcSession? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val session by produceState<OidcSession?>(null, cluster) { value = cluster?.takeIf { it.oidcIssuer != null }?.let { app.oidcSession(it) } }
  return session
}

/** Where the sign-in of [cluster] stands, or null as [rememberOidcSession] is. */
@Composable
fun rememberOidcStatus(cluster: StoredCluster?): OidcStatus? = rememberOidcSession(cluster)?.status?.collectAsStateWithLifecycle()?.value

/**
 * Whether no request can be signed before the person signs in. The status only moves when a
 * request is made, so an ID token that ran out since, with nothing to renew it, counts too.
 */
fun OidcStatus.needsSignIn(nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean =
  when (this) {
    OidcStatus.SignedOut, is OidcStatus.Lapsed -> true
    is OidcStatus.SignedIn -> !renews && expiresAt != null && expiresAt <= nowSeconds
  }

/**
 * Shown where a cluster's content would be while nobody is signed in to it: why, and the button
 * that opens the sign-in, at its issuer or its cloud. Nothing for a cluster that is signed in
 * or holds its credential in the kubeconfig.
 */
@Composable
fun SignInCard(cluster: StoredCluster, modifier: Modifier = Modifier) {
  if (cluster.cloud != null) return CloudSignInCard(cluster, modifier)
  val status = rememberOidcStatus(cluster) ?: return
  var signingIn by rememberSaveable(cluster.key) { mutableStateOf(false) }
  if (status.needsSignIn()) {
    val again = status != OidcStatus.SignedOut
    Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(if (again) R.string.oidc_card_lapsed else R.string.oidc_card_signed_out), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.oidc_card_text, cluster.oidcIssuer.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { signingIn = true }, modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(if (again) R.string.oidc_sign_in_again else R.string.oidc_sign_in)) }
      }
    }
  }
  // Outside the card: the sheet stays to say who signed in once the card is gone.
  if (signingIn) SignInSheet(cluster) { signingIn = false }
}
