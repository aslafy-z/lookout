package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Mimir
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.theme.Mono

/** The tenant the Mimir of the cluster in use is asked as, and the way to name another. */
@Composable
internal fun MimirTenantRow(app: LookoutApplication) {
  val tenant by app.integrations.mimirTenant.collectAsStateWithLifecycle()
  var editing by rememberSaveable { mutableStateOf(false) }
  Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.mimir_tenant), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Selectable(Modifier.weight(1f)) { Text(tenant, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
      TextButton(onClick = { editing = true }) { Text(stringResource(R.string.mimir_tenant_change)) }
    }
  }
  if (editing) MimirTenantSheet(tenant, onSave = app.integrations::setMimirTenant) { editing = false }
}

/** Asks for the tenant; nothing typed is Mimir's own default, and what Mimir would refuse cannot be saved. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MimirTenantSheet(current: String, onSave: (String) -> Unit, onDone: () -> Unit) {
  var typed by rememberSaveable { mutableStateOf(current) }
  val tenant = Mimir.tenant(typed)
  fun save() {
    if (tenant == null) return
    onSave(tenant)
    onDone()
  }
  ModalBottomSheet(onDismissRequest = onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(stringResource(R.string.mimir_tenant_title), style = MaterialTheme.typography.headlineSmall)
      Text(stringResource(R.string.mimir_tenant_hint, Mimir.TENANT_HEADER, Mimir.DEFAULT_TENANT), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
          BasicTextField(
            value = typed,
            onValueChange = { typed = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontFamily = Mono),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
      if (tenant == null) Text(stringResource(R.string.mimir_tenant_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      Button(enabled = tenant != null, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.mimir_tenant_save, tenant ?: typed.trim())) }
    }
  }
}
