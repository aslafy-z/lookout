package casa.nerds.lookout.ui.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.timeOfDay
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.oidc.rememberOidcStatus
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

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

/** The cloud's short name, as in "Sign in to AWS". */
@Composable
fun CloudProvider.short(): String =
  stringResource(
    when (this) {
      CloudProvider.EKS -> R.string.cloud_short_eks
      CloudProvider.GKE -> R.string.cloud_short_gke
      CloudProvider.AKS -> R.string.cloud_short_aks
      CloudProvider.DIGITALOCEAN -> R.string.cloud_short_digitalocean
      CloudProvider.RANCHER -> R.string.cloud_short_rancher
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

/** The cluster's own name at its cloud, the one to copy: the ARN of an EKS cluster when the kubeconfig tells its account. */
fun CloudPlugin.reference(): String? =
  when (this) {
    is CloudPlugin.Eks -> if (accountId != null && region != null) "arn:aws:eks:$region:$accountId:cluster/$clusterId" else target()
    else -> target()
  }

/** The command the kubeconfig runs, as a person would type it. */
fun CloudPlugin.command(): String =
  when (this) {
    is CloudPlugin.Eks -> "aws eks get-token"
    is CloudPlugin.Gke -> "gke-gcloud-auth-plugin"
    is CloudPlugin.Aks -> "kubelogin get-token --login $login"
    is CloudPlugin.DigitalOcean -> "doctl kubernetes cluster kubeconfig exec-credential"
    is CloudPlugin.Rancher -> "rancher token"
  }

/** The kind of credentials stored, never their values; the role they assume too, unless it has a row of its own ([withRole] false). */
@Composable
fun CloudCredentials.method(withRole: Boolean = true): String =
  when (this) {
    is CloudCredentials.AwsKeys -> if (roleArn != null && withRole) stringResource(R.string.cloud_method_aws_keys_role, roleArn) else stringResource(R.string.cloud_method_aws_keys)
    is CloudCredentials.AwsSso -> roleArn?.takeIf { withRole }?.let { stringResource(R.string.cloud_method_aws_sso_role, roleName, accountId, it) } ?: stringResource(R.string.cloud_method_aws_sso, roleName, accountId)
    is CloudCredentials.Google -> stringResource(R.string.cloud_method_google)
    is CloudCredentials.AzureUser -> stringResource(R.string.cloud_method_azure_user)
    is CloudCredentials.AzureServicePrincipal -> stringResource(R.string.cloud_method_azure_spn)
    is CloudCredentials.DigitalOcean -> stringResource(R.string.cloud_method_digitalocean)
    is CloudCredentials.Rancher -> stringResource(R.string.cloud_method_rancher)
  }

/**
 * The one place that says a cluster cannot be read before a sign-in at its cloud, with the
 * button that opens its sheet; how Lookout does it waits under Details. Nothing once signed in.
 */
@Composable
fun CloudSignInCard(cluster: StoredCluster, modifier: Modifier = Modifier) {
  val session = rememberCloudSession(cluster) ?: return
  val status by session.status.collectAsStateWithLifecycle()
  var signingIn by rememberSaveable(cluster.key) { mutableStateOf(false) }
  if (status.needsSignIn()) {
    val provider = session.plugin.provider
    val again = status != OidcStatus.SignedOut
    val title =
      when {
        !again -> R.string.cloud_card_title
        (status as? OidcStatus.Lapsed)?.ended == true -> R.string.cloud_card_ended
        else -> R.string.cloud_card_refused
      }
    Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
      Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title, provider.short()), style = MaterialTheme.typography.titleMedium)
        session.plugin.target()?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Button(onClick = { signingIn = true }, modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(if (again) R.string.oidc_sign_in_again else R.string.oidc_sign_in)) }
        Details(listOf(stringResource(R.string.cloud_card_details, session.plugin.command())))
      }
    }
  }
  if (signingIn) CloudSignInSheet(cluster) { signingIn = false }
}

/**
 * Who is signed in at the cloud and when the token is made again, then the cluster's name
 * there. Only the data copies; signing in again and out are in the row's menu.
 */
@Composable
fun CloudSignedInRows(session: CloudSession, status: OidcStatus.SignedIn, onSignIn: () -> Unit, onSignOut: () -> Unit) {
  val provider = session.plugin.provider
  val credentials = session.method
  val expiresAt = status.expiresAt
  val token =
    when {
      expiresAt != null -> stringResource(R.string.cloud_renews_at, timeOfDay(Instant.ofEpochSecond(expiresAt - CloudSession.MARGIN_SECONDS)))
      credentials is CloudCredentials.Rancher -> stringResource(R.string.cloud_token_no_expiry)
      else -> stringResource(R.string.cloud_token_next_read)
    }
  Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(
          if (status.who != null) stringResource(R.string.cloud_signed_in_as, provider.short()) else stringResource(R.string.cloud_signed_in, provider.short()),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        status.who?.let { Selectable { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) } }
        Text(listOfNotNull(token, credentials?.method(withRole = false)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      status.who?.let { who -> CopyButton(stringResource(R.string.cloud_identity)) { who } }
      RowMenu(listOf(stringResource(R.string.oidc_sign_in_again) to onSignIn, stringResource(R.string.oidc_sign_out) to onSignOut))
    }
    session.plugin.reference()?.let { reference ->
      Hairline()
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.cloud_cluster), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Selectable { Text(reference, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
        }
        CopyButton(stringResource(R.string.cloud_cluster)) { reference }
      }
    }
    credentials?.assumedRole?.let { role ->
      Hairline()
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.cloud_role_assumed), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Selectable { Text(role, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
        }
        CopyButton(stringResource(R.string.cloud_role_assumed)) { role }
        // The sign-in sheet takes another role with an access key; IAM Identity Center assumes the kubeconfig's.
        if (credentials is CloudCredentials.AwsKeys) TextButton(onClick = onSignIn, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.act_as_change)) }
      }
    }
  }
}

/** The IAM role these AWS credentials assume to make the cluster's token, if any. */
val CloudCredentials.assumedRole: String?
  get() =
    when (this) {
      is CloudCredentials.AwsKeys -> roleArn
      is CloudCredentials.AwsSso -> roleArn
      else -> null
    }

/** The "More actions" menu of one row: [items] by label, the last, a removal, in the error color. */
@Composable
private fun RowMenu(items: List<Pair<String, () -> Unit>>) {
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.actions_more)) }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      items.forEachIndexed { i, (label, action) ->
        DropdownMenuItem(
          text = { Text(label, color = if (i == items.lastIndex) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
          onClick = {
            open = false
            action()
          },
        )
      }
    }
  }
}
