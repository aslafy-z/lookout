package casa.nerds.lookout.ui.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.CloudInput
import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.oidc.SignInState
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.oidc.DeviceCode
import casa.nerds.lookout.ui.settings.PhoneIdentityLink
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * Asks for the credentials of [cluster]'s cloud, in place of the exec plugin its kubeconfig
 * runs, and checks them with the cloud before keeping them. Secrets are typed into masked fields
 * held in memory only (never in the saved state of the screen), and never shown again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudSignInSheet(cluster: StoredCluster, onClose: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val plugin by produceState<CloudPlugin?>(null, cluster.key) { value = app.cloudPlugin(cluster) }
  val running by app.cloudSignIns.running.collectAsStateWithLifecycle()
  val state = running?.takeIf { it.cluster == cluster.key }?.state
  var noBrowser by rememberSaveable { mutableStateOf(false) }
  val browse: (String) -> Unit = { noBrowser = !openBrowser(context, it) }
  val submit: (CloudInput) -> Unit = { input -> scope.launch { app.cloudSignIn(cluster, input) } }
  val close = {
    app.cloudSignIns.stop()
    onClose()
  }
  // Google's sign-in has nothing to read first: its browser opens on its own, once.
  var opened by rememberSaveable { mutableStateOf<String?>(null) }
  LaunchedEffect(state) {
    if (state is SignInState.Browser && opened != state.url) {
      opened = state.url
      browse(state.url)
    }
  }

  ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(
      Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(cluster.cloud?.let { stringResource(R.string.cloud_sheet_title, it.short()) } ?: stringResource(R.string.oidc_sheet_title, app.clusters.nameOf(cluster)), style = MaterialTheme.typography.headlineSmall)
      val found = plugin
      if (found == null) {
        Waiting(stringResource(R.string.cloud_reading))
      } else {
        Text(stringResource(R.string.cloud_sheet_lead, app.clusters.nameOf(cluster), found.provider.short()), style = MaterialTheme.typography.bodyMedium)
        Details(listOf(stringResource(R.string.cloud_card_details, found.command())))
        when (state) {
          is SignInState.Device -> {
            DeviceCode(state)
            MainButton(stringResource(R.string.oidc_open_browser)) { browse(state.openUri) }
          }
          is SignInState.Browser -> {
            Text(stringResource(R.string.oidc_browser_text), style = MaterialTheme.typography.bodyMedium)
            MainButton(stringResource(R.string.oidc_open_browser)) { browse(state.url) }
          }
          is SignInState.Done -> {
            Text(state.who?.let { stringResource(R.string.oidc_done, it) } ?: stringResource(R.string.oidc_done_anonymous), style = MaterialTheme.typography.bodyLarge)
            MainButton(stringResource(R.string.oidc_close), onClick = close)
          }
          // The form stays while the cloud checks it, so a refusal leaves what was typed in place.
          null, SignInState.Starting, is SignInState.Failed -> {
            if (state == SignInState.Starting) Waiting(stringResource(R.string.cloud_checking, found.provider.title()))
            (state as? SignInState.Failed)?.let { Selectable { Text(it.message.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
            Form(found) { input -> if (state != SignInState.Starting) submit(input) }
          }
        }
        if (noBrowser) Text(stringResource(R.string.oidc_no_browser), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      }
      if (state !is SignInState.Done) TextButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

/** The fields of [plugin]'s cloud, and the button that checks them. */
@Composable
private fun Form(plugin: CloudPlugin, submit: (CloudInput) -> Unit) {
  when (plugin) {
    is CloudPlugin.Eks -> EksForm(plugin, submit)
    is CloudPlugin.Gke -> GkeForm(submit)
    is CloudPlugin.Aks -> AksForm(plugin, submit)
    is CloudPlugin.DigitalOcean -> {
      var token by remember { mutableStateOf("") }
      Text(stringResource(R.string.cloud_digitalocean_text), style = MaterialTheme.typography.bodyMedium)
      Field(token, { token = it }, stringResource(R.string.cloud_field_digitalocean_token), secret = true)
      Kept()
      MainButton(stringResource(R.string.cloud_check), enabled = token.isNotBlank()) { submit(CloudInput.DigitalOcean(token.trim())) }
    }
    is CloudPlugin.Rancher -> {
      var key by remember { mutableStateOf("") }
      val cluster = plugin.clusterId
      Text(
        when {
          !plugin.direct -> stringResource(R.string.cloud_rancher_text, plugin.host)
          cluster != null -> stringResource(R.string.cloud_rancher_direct_text, plugin.host, cluster)
          else -> stringResource(R.string.cloud_rancher_direct_text_unnamed, plugin.host)
        },
        style = MaterialTheme.typography.bodyMedium,
      )
      Field(key, { key = it }, stringResource(R.string.cloud_field_rancher_key), secret = true)
      Kept()
      MainButton(stringResource(R.string.cloud_check), enabled = ':' in key) { submit(CloudInput.Rancher(key.trim())) }
    }
  }
}

@Composable
private fun EksForm(plugin: CloudPlugin.Eks, submit: (CloudInput) -> Unit) {
  var sso by rememberSaveable { mutableStateOf(false) }
  var region by rememberSaveable { mutableStateOf(plugin.region.orEmpty()) }
  Choices(listOf(stringResource(R.string.cloud_aws_keys), stringResource(R.string.cloud_aws_sso)), if (sso) 1 else 0) { sso = it == 1 }
  plugin.profile?.let { Text(stringResource(R.string.cloud_aws_profile, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  if (!sso) {
    var id by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var session by remember { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf(plugin.roleArn.orEmpty()) }
    Text(stringResource(R.string.cloud_aws_keys_text), style = MaterialTheme.typography.bodyMedium)
    Field(id, { id = it }, stringResource(R.string.cloud_field_aws_key_id))
    Field(secret, { secret = it }, stringResource(R.string.cloud_field_aws_secret), secret = true)
    Field(session, { session = it }, stringResource(R.string.cloud_field_aws_session), secret = true, hint = stringResource(R.string.cloud_field_optional))
    Field(role, { role = it }, stringResource(R.string.cloud_field_aws_role), hint = stringResource(R.string.cloud_field_aws_role_hint))
    Field(region, { region = it }, stringResource(R.string.cloud_field_aws_region))
    Kept()
    MainButton(stringResource(R.string.cloud_check), enabled = id.isNotBlank() && secret.isNotBlank() && region.isNotBlank()) {
      submit(CloudInput.AwsKeys(id.trim(), secret.trim(), session.trim().ifEmpty { null }, role.trim().ifEmpty { null }, region.trim()))
    }
  } else {
    var start by rememberSaveable { mutableStateOf("") }
    var ssoRegion by rememberSaveable { mutableStateOf(plugin.region.orEmpty()) }
    var account by rememberSaveable { mutableStateOf(plugin.accountId.orEmpty()) }
    var roleName by rememberSaveable { mutableStateOf("") }
    Text(stringResource(R.string.cloud_aws_sso_text), style = MaterialTheme.typography.bodyMedium)
    Field(start, { start = it }, stringResource(R.string.cloud_field_sso_start), keyboard = KeyboardType.Uri)
    Field(ssoRegion, { ssoRegion = it }, stringResource(R.string.cloud_field_sso_region))
    Field(account, { account = it }, stringResource(R.string.cloud_field_sso_account), keyboard = KeyboardType.Number)
    Field(roleName, { roleName = it }, stringResource(R.string.cloud_field_sso_role))
    Field(region, { region = it }, stringResource(R.string.cloud_field_aws_region))
    Kept()
    MainButton(stringResource(R.string.cloud_get_code), enabled = start.startsWith("https://") && ssoRegion.isNotBlank() && account.isNotBlank() && roleName.isNotBlank() && region.isNotBlank()) {
      submit(CloudInput.AwsSso(start.trim(), ssoRegion.trim(), account.trim(), roleName.trim(), region.trim()))
    }
  }
}

@Composable
private fun GkeForm(submit: (CloudInput) -> Unit) {
  var id by rememberSaveable { mutableStateOf("") }
  var secret by remember { mutableStateOf("") }
  Text(stringResource(R.string.cloud_google_text), style = MaterialTheme.typography.bodyMedium)
  Field(id, { id = it }, stringResource(R.string.cloud_field_google_client))
  Field(secret, { secret = it }, stringResource(R.string.cloud_field_google_secret), secret = true)
  Kept()
  MainButton(stringResource(R.string.cloud_google_sign_in), enabled = id.isNotBlank() && secret.isNotBlank()) { submit(CloudInput.Google(id.trim(), secret.trim())) }
}

@Composable
private fun AksForm(plugin: CloudPlugin.Aks, submit: (CloudInput) -> Unit) {
  var spn by rememberSaveable { mutableStateOf(plugin.servicePrincipal) }
  var tenant by rememberSaveable { mutableStateOf(plugin.tenantId ?: if (plugin.servicePrincipal) "" else "organizations") }
  // The way the laptop signs in, when Lookout takes another, and the way out when that is not the same identity.
  plugin.note?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium) }
  if (plugin.identityElsewhere) PhoneIdentityLink()
  Choices(listOf(stringResource(R.string.cloud_azure_user), stringResource(R.string.cloud_azure_spn)), if (spn) 1 else 0) { spn = it == 1 }
  if (!spn) {
    var client by rememberSaveable { mutableStateOf(plugin.personClient ?: KUBELOGIN_CLIENT) }
    Text(stringResource(R.string.cloud_azure_user_text), style = MaterialTheme.typography.bodyMedium)
    Field(tenant, { tenant = it }, stringResource(R.string.cloud_field_azure_tenant))
    Field(client, { client = it }, stringResource(R.string.cloud_field_azure_client))
    Kept()
    MainButton(stringResource(R.string.cloud_get_code), enabled = tenant.isNotBlank() && client.isNotBlank()) { submit(CloudInput.AzureUser(tenant.trim(), client.trim())) }
  } else {
    var client by rememberSaveable { mutableStateOf(plugin.principalClient.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    Text(stringResource(R.string.cloud_azure_spn_text), style = MaterialTheme.typography.bodyMedium)
    Field(tenant, { tenant = it }, stringResource(R.string.cloud_field_azure_tenant))
    Field(client, { client = it }, stringResource(R.string.cloud_field_azure_client))
    Field(secret, { secret = it }, stringResource(R.string.cloud_field_azure_secret), secret = true)
    Kept()
    MainButton(stringResource(R.string.cloud_check), enabled = tenant.isNotBlank() && client.isNotBlank() && secret.isNotBlank()) {
      submit(CloudInput.AzureServicePrincipal(tenant.trim(), client.trim(), secret.trim()))
    }
  }
}

/** One of two ways to sign in. */
@Composable
private fun Choices(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    labels.forEachIndexed { i, label -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp)) }
  }
}

/**
 * A field of the form. A [secret] one shows dots only, and asks the keyboard for a password so
 * it keeps and suggests nothing of it.
 */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, secret: Boolean = false, hint: String? = null, keyboard: KeyboardType = KeyboardType.Ascii) {
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    supportingText = hint?.let { { Text(it) } },
    singleLine = true,
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else keyboard),
    modifier = Modifier.fillMaxWidth(),
  )
}

/** Where what is entered goes, said before it is sent. */
@Composable
private fun Kept() {
  Text(stringResource(R.string.cloud_kept), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Waiting(text: String) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun MainButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
  Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(label) }
}

/** The public client of Azure's kubelogin for the device code flow, its default `--client-id`. */
private const val KUBELOGIN_CLIENT = "80faf920-1908-4b52-b5ef-a8e7bedfc67a"
