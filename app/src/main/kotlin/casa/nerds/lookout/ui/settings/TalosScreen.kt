package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.TalosFleetTypesKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.store.StoredTalos
import casa.nerds.lookout.talos.TalosCertificate
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.integrations.rememberViews
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

/** The guide's part on the path a phone needs to the Talos API and on a talosconfig made for it. */
private const val TALOS_GUIDE = About.REPOSITORY + "/blob/main/docs/reaching-a-cluster.md#talos"

/**
 * Talos for the cluster in use: whether a talosconfig is paired with it and what Kubernetes says
 * of its nodes, the talosconfig contexts kept on this phone, one of which the cluster uses, and
 * the ways to add one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TalosScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val cluster by app.clusters.selected.collectAsStateWithLifecycle()
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val configs by app.talos.configs.collectAsStateWithLifecycle()
  val views = rememberViews().filter { it.kind == IntegrationKind.TALOS }
  val scope = rememberCoroutineScope()
  var notice by remember { mutableStateOf<String?>(null) }
  var removing by remember { mutableStateOf<StoredTalos?>(null) }
  val imports = rememberConfigImports { notice = it }
  val key = cluster?.key
  val paired = configs.firstOrNull { it.key == pairs[key] }
  val detected = found?.firstOrNull { it.kind == IntegrationKind.TALOS }
  // A context without endpoints is reached where the cluster's API server is.
  val apiHost = remember(cluster?.server) { cluster?.server?.let { runCatching { URI(it).host?.trim('[', ']') }.getOrNull() } }
  val now = remember { System.currentTimeMillis() / 1000 }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.talos_title), cluster?.context, onBack)
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp)) {
      item(key = "state") {
        Surface(shape = Corners.card, color = LookoutTheme.colors.machineContainer, contentColor = LookoutTheme.colors.onMachineContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
          Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (paired != null) R.string.talos_paired else R.string.talos_not_paired), style = MaterialTheme.typography.titleLarge)
            // While the nodes are still being read there is nothing to say of them.
            if (found != null) Text(detected?.detail?.text() ?: stringResource(R.string.talos_none_reported), style = MaterialTheme.typography.bodyMedium)
            if (paired == null) Text(stringResource(R.string.talos_adds), style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
      if (paired != null) {
        item(key = "links") {
          FlowRow(Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = { openTab(TopLevel.ORBIT) }, label = { Text(stringResource(R.string.tab_orbit)) })
            views.forEach { view -> AssistChip(onClick = { navigate(view.key) }, label = { Text(view.title.text()) }) }
            AssistChip(onClick = { navigate(TalosFleetTypesKey) }, label = { Text(stringResource(R.string.fleet_talos_resources)) })
          }
        }
      }

      if (configs.isNotEmpty()) {
        item(key = "contexts") {
          Column {
            Section(stringResource(R.string.talos_on_phone))
            Text(stringResource(R.string.talos_pick), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp))
          }
        }
        itemsIndexed(configs, key = { _, t -> t.key }) { i, t ->
          Column {
            if (i > 0) Hairline()
            Row(verticalAlignment = Alignment.CenterVertically) {
              ContextRow(t, selected = t.key == paired?.key, enabled = key != null && t.problem == null, apiHost = apiHost, now = now, modifier = Modifier.weight(1f)) { app.talos.pair(key!!, t.key) }
              TextButton(onClick = { removing = t }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
          }
        }
        item(key = "none") {
          Column {
            Hairline()
            ChoiceRow(selected = paired == null, enabled = key != null, onClick = { app.talos.pair(key!!, null) }) {
              Text(stringResource(R.string.talos_none), style = MaterialTheme.typography.titleMedium)
              Text(stringResource(R.string.talos_none_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }

      item(key = "add") {
        Column {
          Section(stringResource(R.string.config_add_talos))
          AddConfigButtons(
            onFile = { imports.pickTalosconfig(key) },
            onPaste = { imports.paste(key) },
            onScan = { imports.scan(key) },
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp),
            primary = configs.isEmpty(),
            enabled = key != null,
          )
          notice?.let { ImportNotice(it) }
          // The padding of the page's rows, so the link starts on the gutter.
          TextButton(onClick = { openBrowser(context, TALOS_GUIDE) }, contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.talos_guide)) }
        }
      }
    }
  }

  removing?.let { t ->
    // What goes with it: its file when it holds no other context, and the pairing of the clusters that use it.
    val others = configs.filter { it.fileId == t.fileId && it.context != t.context }.map { it.context }
    val users = clusters.filter { pairs[it.key] == t.key }.map { it.context }
    val goes = if (others.isEmpty()) stringResource(R.string.talos_remove_last) else stringResource(R.string.talos_remove_one, others.joinToString())
    val falls = if (users.isEmpty()) null else pluralStringResource(R.plurals.talos_remove_paired, users.size, users.joinToString())
    AlertDialog(
      onDismissRequest = { removing = null },
      title = { Text(stringResource(R.string.fleet_remove_title, t.context)) },
      text = { Text(listOfNotNull(goes, falls).joinToString(" ")) },
      confirmButton = {
        TextButton(onClick = {
          removing = null
          scope.launch { app.talos.remove(t) }
        }) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.write_cancel)) } },
    )
  }
}

/**
 * One choice of what the cluster uses for Talos: the whole row is the radio button, so a tap on
 * its text picks it and a screen reader reads one choice.
 */
@Composable
private fun ChoiceRow(selected: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Corners.inset).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null, enabled = enabled)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
  }
}

/**
 * A talosconfig context: its name, where the Talos API is reached with it, and what its client
 * certificate says, the roles it carries and how long it lasts. One that cannot be used says why.
 */
@Composable
private fun ContextRow(t: StoredTalos, selected: Boolean, enabled: Boolean, apiHost: String?, now: Long, modifier: Modifier = Modifier, onPick: () -> Unit) {
  ChoiceRow(selected, enabled, onPick, modifier) {
    Text(t.context, fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
    if (t.problem != null) {
      Text(t.problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    } else {
      // Where the Talos API is reached: the endpoints the file lists, else the host of the cluster's API server, said to be that.
      val reached = t.endpoints.joinToString().ifEmpty { apiHost.orEmpty() }
      if (reached.isNotEmpty()) Text(reached, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (t.endpoints.isEmpty()) Text(stringResource(R.string.talos_reached_api_server), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      t.certificate?.let { certificate ->
        val left = certificate.left(now)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
          if (left != TalosCertificate.Left.Fine) HealthGlyph(if (left == TalosCertificate.Left.Over) Health.FAIL else Health.WARN)
          Text(allowed(certificate, left), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}

/** The roles of [certificate] as Talos writes them, then until when it is valid: flagged in its last days and once it is over. */
@Composable
private fun allowed(certificate: TalosCertificate, left: TalosCertificate.Left): AnnotatedString {
  val day = remember(certificate.expires) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(Instant.ofEpochSecond(certificate.expires).atZone(ZoneId.systemDefault())) }
  val until =
    when (left) {
      TalosCertificate.Left.Fine -> stringResource(R.string.talos_certificate_until, day)
      is TalosCertificate.Left.Soon -> if (left.days == 0) stringResource(R.string.talos_certificate_today) else pluralStringResource(R.plurals.talos_certificate_soon, left.days, left.days)
      TalosCertificate.Left.Over -> stringResource(R.string.talos_certificate_over, day)
    }
  val flag =
    when (left) {
      TalosCertificate.Left.Fine -> null
      is TalosCertificate.Left.Soon -> LookoutTheme.colors.healthWarn
      TalosCertificate.Left.Over -> MaterialTheme.colorScheme.error
    }
  val roles = certificate.roles.joinToString()
  return buildAnnotatedString {
    if (roles.isNotEmpty()) {
      withStyle(SpanStyle(fontFamily = Mono)) { append(roles) }
      append(" · ")
    }
    if (flag != null) withStyle(SpanStyle(color = flag)) { append(until) } else append(until)
  }
}
