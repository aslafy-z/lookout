package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Loki
import casa.nerds.lookout.integrations.Mimir
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.theme.Mono

/** The tenant the Mimir or the Loki of the cluster in use is asked as, and the way to name another: one more line of its row, none for another [kind]. */
@Composable
internal fun TenantRow(app: LookoutApplication, kind: IntegrationKind) {
  if (kind != IntegrationKind.MIMIR && kind != IntegrationKind.LOKI) return
  val loki = kind == IntegrationKind.LOKI
  val tenant by (if (loki) app.integrations.lokiTenant else app.integrations.mimirTenant).collectAsStateWithLifecycle()
  var editing by rememberSaveable { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.mimir_tenant), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (tenant.isEmpty()) Text(stringResource(R.string.loki_tenant_unnamed), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    else Selectable(Modifier.weight(1f)) { Text(tenant, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    TextButton(onClick = { editing = true }) { Text(stringResource(R.string.mimir_tenant_change)) }
  }
  if (editing) TenantSheet(loki, tenant, onSave = { typed ->
    if (loki) app.integrations.setLokiTenant(typed)
    else {
      app.integrations.setMimirTenant(typed)
      if (app.integrations.storeUnasked()) app.discoverAgain()
    }
  }) { editing = false }
}

/** Asks for the tenant; nothing typed is Mimir's own default, or none for a [loki], and what they would refuse cannot be saved. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TenantSheet(loki: Boolean, current: String, onSave: (String) -> Unit, onDone: () -> Unit) {
  var typed by rememberSaveable { mutableStateOf(current) }
  val tenant = if (loki) Loki.tenant(typed) else Mimir.tenant(typed)
  fun save() {
    if (tenant == null) return
    onSave(tenant)
    onDone()
  }
  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      SheetTitle(stringResource(if (loki) R.string.loki_tenant_title else R.string.mimir_tenant_title))
      Text(if (loki) stringResource(R.string.loki_tenant_hint, Mimir.TENANT_HEADER) else stringResource(R.string.mimir_tenant_hint, Mimir.TENANT_HEADER, Mimir.DEFAULT_TENANT), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      InsetField(
        value = typed,
        onValueChange = { typed = it },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
        onDone = { save() },
      )
      if (tenant == null) Text(stringResource(R.string.mimir_tenant_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      Button(enabled = tenant != null, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (tenant == Loki.NO_TENANT) stringResource(R.string.loki_tenant_send_nothing) else stringResource(R.string.mimir_tenant_save, tenant ?: typed.trim())) }
    }
  }
}
