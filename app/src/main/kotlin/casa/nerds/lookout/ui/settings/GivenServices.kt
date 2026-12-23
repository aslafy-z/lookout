package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.integrations.GivenService
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.MetricsGap
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.components.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Says that a person named [service], with the way to forget it: one more line of its row. */
@Composable
internal fun GivenRow(service: GivenService, onRemove: (GivenService) -> Unit) {
  Line(stringResource(R.string.integration_given), stringResource(R.string.given_remove)) { onRemove(service) }
}

/** Runs a discovery for the cluster in use, whatever becomes of the screen that asked. */
internal fun LookoutApplication.discoverAgain() {
  appScope.launch { val _ = runCatching { currentData()?.discover(Priority.USER) } }
}

/** The way to name a service discovery did not find, after those it did. */
@Composable
internal fun GiveServiceRow(app: LookoutApplication) {
  var asking by rememberSaveable { mutableStateOf(false) }
  Line(stringResource(R.string.given_other), stringResource(R.string.given_add)) { asking = true }
  if (asking) GiveService(app, null) { asking = false }
}

/**
 * In the place of the metrics store the cluster has none of: how many Services were read for one,
 * and with [gives] those that look like one, each a tap from being added.
 */
@Composable
internal fun MetricsGapRows(app: LookoutApplication, gap: MetricsGap, gives: Boolean) {
  Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.Center) {
    Text(stringResource(R.string.metrics_gap), style = MaterialTheme.typography.titleSmall)
    val read = if (gap.services == 0) stringResource(R.string.metrics_gap_no_service) else pluralStringResource(R.plurals.metrics_gap_services, gap.services, gap.services)
    Text(read, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
  if (!gives) return
  var picked by rememberSaveable { mutableStateOf<String?>(null) }
  gap.near.forEach { service -> Line(service.service.toString(), stringResource(R.string.given_add)) { picked = service.address } }
  gap.near.firstOrNull { it.address == picked }?.let { GiveService(app, it) { picked = null } }
}

/** Asks for a service, [first] filled in, and adds it to the cluster in use. */
@Composable
private fun GiveService(app: LookoutApplication, first: GivenService?, onDone: () -> Unit) {
  GiveServiceSheet(
    first,
    unseen = { app.integrations.unseen(it.service) },
    check = { service ->
      val data = app.currentData()
      try {
        data?.check(service)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        data?.failure(e)?.told()
      }
    },
    onSave = { service ->
      app.integrations.give(service)
      // What a store holds, the clusters that write to it among it, is found by asking it.
      app.discoverAgain()
    },
    onDone,
  )
}

@Composable
private fun Line(said: String, action: String, onAction: () -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(said, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = onAction) { Text(action) }
  }
}

/**
 * Asks for the address of a service and for what answers there, [first] filled in. The service is asked once
 * ([check]) before it is saved; one that does not answer as it should, or that [unseen] says is
 * not in the cluster, may be saved all the same: it may come later.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun GiveServiceSheet(first: GivenService?, unseen: (GivenService) -> Boolean, check: suspend (GivenService) -> Txt?, onSave: (GivenService) -> Unit, onDone: () -> Unit) {
  var typed by rememberSaveable { mutableStateOf(first?.address.orEmpty()) }
  var kind by rememberSaveable { mutableStateOf(first?.kind ?: IntegrationKind.PROMETHEUS) }
  val service = GivenService.of(kind, typed)
  val scope = rememberCoroutineScope()
  // What is wrong with a service that was asked: it holds for that service only.
  var wrong by remember { mutableStateOf<Pair<GivenService, Txt>?>(null) }
  var asking by remember { mutableStateOf(false) }
  val said = wrong?.takeIf { it.first == service }?.second
  fun save() {
    if (service == null || asking) return
    if (said != null) {
      onSave(service)
      onDone()
      return
    }
    asking = true
    scope.launch {
      val answer = check(service)
      asking = false
      if (answer != null) wrong = service to answer
      else {
        onSave(service)
        onDone()
      }
    }
  }
  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      SheetTitle(stringResource(R.string.given_title))
      Text(stringResource(R.string.given_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GivenService.KINDS.forEach { k -> FilterChip(selected = k == kind, enabled = !asking, onClick = { kind = k }, label = { Text(k.title) }, modifier = Modifier.heightIn(min = 48.dp)) }
      }
      InsetField(
        value = typed,
        onValueChange = { typed = it },
        enabled = !asking,
        placeholder = "https://prometheus.monitoring:9090/path",
        label = stringResource(R.string.given_address),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        onDone = { save() },
      )
      if (service == null) {
        if (typed.isNotBlank()) Text(stringResource(R.string.given_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      } else if (said != null) {
        Text(said.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      } else if (unseen(service)) {
        Text(stringResource(R.string.given_unseen, service.service.name, service.service.namespace, service.service.port), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Button(enabled = service != null && !asking, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (asking) stringResource(R.string.given_asking) else if (said != null) stringResource(R.string.given_anyway) else stringResource(R.string.given_save, kind.title))
      }
    }
  }
}
