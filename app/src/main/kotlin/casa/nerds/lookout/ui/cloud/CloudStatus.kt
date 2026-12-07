package casa.nerds.lookout.ui.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import casa.nerds.lookout.cloud.CloudCredentials
import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.cloud.CloudProvider
import casa.nerds.lookout.cloud.CloudSession
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.oidc.rememberOidcStatus
import casa.nerds.lookout.ui.theme.Corners

/** The cloud session of [cluster]; null for a cluster that signs in another way, and until its stored credentials are read. */
@Composable
fun rememberCloudSession(cluster: StoredCluster?): CloudSession? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val session by produceState<CloudSession?>(null, cluster) { value = cluster?.takeIf { it.cloud != null }?.let { app.cloudSession(it) } }
  return session
}

/** Where the sign-in of [cluster] stands, at its cloud or its OpenID Connect issuer; null for a cluster that holds its credential in the kubeconfig. */
@Composable
fun rememberSignInStatus(cluster: StoredCluster?): OidcStatus? =
  if (cluster?.cloud != null) rememberCloudSession(cluster)?.status?.collectAsStateWithLifecycle()?.value else rememberOidcStatus(cluster)

/** The cloud's name, as the person knows it. */
@Composable
fun CloudProvider.title(): String =
  stringResource(
    when (this) {
      CloudProvider.EKS -> R.string.cloud_eks
      CloudProvider.GKE -> R.string.cloud_gke
      CloudProvider.AKS -> R.string.cloud_aks
      CloudProvider.DIGITALOCEAN -> R.string.cloud_digitalocean
      CloudProvider.RANCHER -> R.string.cloud_rancher
    }
  )

/** What the kubeconfig names: the cluster at its cloud, as its plugin would ask for it. */
fun CloudPlugin.target(): String? =
  when (this) {
    is CloudPlugin.Eks -> listOfNotNull(clusterId, region).joinToString(" · ")
    is CloudPlugin.Gke -> listOfNotNull(project, location, cluster).joinToString(" · ").ifEmpty { null }
    is CloudPlugin.Aks -> serverId
    is CloudPlugin.DigitalOcean -> clusterId
    is CloudPlugin.Rancher -> listOfNotNull(host, clusterId).joinToString(" · ")
  }

/** The kind of credentials stored, never their values. */
@Composable
fun CloudCredentials.method(): String =
  when (this) {
    is CloudCredentials.AwsKeys -> if (roleArn != null) stringResource(R.string.cloud_method_aws_keys_role, roleArn) else stringResource(R.string.cloud_method_aws_keys)
    is CloudCredentials.AwsSso -> stringResource(R.string.cloud_method_aws_sso, roleName, accountId)
    is CloudCredentials.Google -> stringResource(R.string.cloud_method_google)
    is CloudCredentials.AzureUser -> stringResource(R.string.cloud_method_azure_user)
    is CloudCredentials.AzureServicePrincipal -> stringResource(R.string.cloud_method_azure_spn)
    is CloudCredentials.DigitalOcean -> stringResource(R.string.cloud_method_digitalocean)
    is CloudCredentials.Rancher -> stringResource(R.string.cloud_method_rancher)
  }

/**
 * Shown where a cluster's content would be while it has no cloud credentials, or they were
 * refused: why, and the button that opens its sheet. Nothing once signed in.
 */
@Composable
fun CloudSignInCard(cluster: StoredCluster, modifier: Modifier = Modifier) {
  val status = rememberSignInStatus(cluster) ?: return
  var signingIn by rememberSaveable(cluster.key) { mutableStateOf(false) }
  if (status.needsSignIn()) {
    val again = status != OidcStatus.SignedOut
    Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(if (again) R.string.cloud_card_lapsed else R.string.cloud_card_signed_out), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.cloud_card_text, cluster.cloud!!.title()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { signingIn = true }, modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(if (again) R.string.oidc_sign_in_again else R.string.oidc_sign_in)) }
      }
    }
  }
  if (signingIn) CloudSignInSheet(cluster) { signingIn = false }
}
