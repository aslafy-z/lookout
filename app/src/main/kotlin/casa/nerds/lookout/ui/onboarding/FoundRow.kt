package casa.nerds.lookout.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.KubeWay
import casa.nerds.lookout.kube.ServerAddress
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.cloud.short
import casa.nerds.lookout.ui.components.AddressField
import casa.nerds.lookout.ui.components.Caution
import casa.nerds.lookout.ui.components.ClusterColorChoice
import casa.nerds.lookout.ui.components.ColorDot
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * A cluster found in a kubeconfig, with its tick when there is a choice ([ticks]). [stored] is the one it already is on
 * this device, which keeps its name and color: no pencil. [told] and [cautions] add to what is known of the way there;
 * what is [shared] with other rows is a tag here, and [SharedCautions] says what it means.
 */
@Composable
internal fun FoundRow(cluster: FoundCluster, stored: StoredCluster? = null, ticks: Boolean = true, told: List<Txt> = emptyList(), cautions: List<Txt> = emptyList(), shared: List<KubeWay.Open> = emptyList(), onEdit: () -> Unit) {
  val clusters = (LocalContext.current.applicationContext as LookoutApplication).clusters
  val colors by clusters.colors.collectAsStateWithLifecycle()
  val secondary = MaterialTheme.colorScheme.onSurfaceVariant
  // Those one already on this device reads, or was told to leave: the row says what it gains.
  val known = if (stored == null) emptyList() else clusters.namespaces.collectAsStateWithLifecycle().value[stored.key].orEmpty() + clusters.namedNamespaces.collectAsStateWithLifecycle().value[stored.key].orEmpty() + listOfNotNull(cluster.namespace)
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
    val tick = if (ticks) Modifier.clip(Corners.inset).toggleable(value = cluster.ticked, enabled = cluster.opens, role = Role.Checkbox) { cluster.ticked = it } else Modifier
    Row(
      Modifier.weight(1f).then(tick).heightIn(min = 56.dp).padding(vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (ticks) Checkbox(checked = cluster.ticked, onCheckedChange = null, enabled = cluster.opens)
      if (cluster.opens) ColorDot(if (stored != null) colors[stored.key] else cluster.color, size = 16.dp)
      Column(Modifier.weight(1f)) {
        Text(stored?.let { clusterName(it) } ?: cluster.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        val auth = cluster.auth
        when {
          cluster.execProgram != null -> Text(stringResource(R.string.context_unknown_plugin, cluster.execProgram), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
          !cluster.opens -> {
            cluster.line.problem?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            cluster.line.fix?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = secondary) }
          }
          !cluster.ticked -> Text(stringResource(if (stored != null) R.string.import_left else R.string.first_run_not_added), style = MaterialTheme.typography.bodySmall, color = secondary)
          auth is Auth.Cloud -> Text(stringResource(R.string.context_cloud_sign_in, auth.plugin.provider.short()), style = MaterialTheme.typography.bodySmall, color = secondary)
          auth is Auth.Oidc -> Text(stringResource(R.string.context_sign_in), style = MaterialTheme.typography.bodySmall, color = secondary)
          else -> (stored?.server ?: cluster.address)?.let { Text(it.substringAfter("://"), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = secondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) }
        }
        val names = cluster.namespaces - known.toSet()
        if (cluster.ticked && names.isNotEmpty()) Text(namespacesLine(names, more = stored != null).text(), style = MaterialTheme.typography.bodySmall, color = secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (cluster.ticked) {
          (listOfNotNull(cluster.here?.takeIf { stored == null }?.let { txt(R.string.cluster_here, it) }) + cautions + cluster.line.way?.open.orEmpty().map { txt(if (it in shared) it.tag else it.means) }).forEach { Caution(it) }
          (told + cluster.line.way?.told.orEmpty()).forEach { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = secondary) }
        }
      }
    }
    if (cluster.opens && stored == null) {
      IconButton(onClick = onEdit) { Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.cluster_edit, cluster.name), tint = secondary, modifier = Modifier.size(20.dp)) }
    }
  }
}

/** The namespaces a row brings together, counted and named; [more] for a cluster that reads others already. */
internal fun namespacesLine(names: List<String>, more: Boolean): Txt = listOf(plural(if (more) R.plurals.first_run_more_namespaces else R.plurals.first_run_namespaces, names.size, names.size), raw(names.joinToString(", "))).joined(" · ")

/** What the ticked clusters of [found] leave open in more than one row. */
internal fun sharedOf(found: List<FoundCluster>): List<KubeWay.Open> = KubeWay.shared(found.filter { it.ticked }.mapNotNull { it.line.way })

/** Under the rows of a kubeconfig, once: what the tag they share means. */
@Composable
internal fun SharedCautions(shared: List<KubeWay.Open>) = shared.forEach { Caution(txt(it.means)) }

/** The name, the address and the color [cluster] takes once added. An empty name goes back to the context's. A row of several contexts can be told apart again ([onSplit]). */
@Composable
internal fun EditDialog(cluster: FoundCluster, onSplit: () -> Unit, onDismiss: () -> Unit) {
  var name by remember { mutableStateOf(cluster.name) }
  var color by remember { mutableStateOf(cluster.color) }
  var address by remember { mutableStateOf(cluster.address.orEmpty()) }
  val typed = ServerAddress.typed(address)
  val save = {
    if (typed != null) {
      cluster.name = name.trim().ifEmpty { cluster.line.name }
      cluster.color = color
      cluster.address = typed
      onDismiss()
    }
  }
  PaneDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.first_run_edit_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text(stringResource(R.string.cluster_rename_name)) },
          placeholder = { Text(cluster.line.name) },
          supportingText = if (name.trim() == cluster.line.name) null else ({ Text(stringResource(R.string.first_run_context, cluster.line.name)) }),
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
          keyboardActions = KeyboardActions(onDone = { save() }),
          modifier = Modifier.fillMaxWidth(),
        )
        AddressField(address, { address = it }) { save() }
        ClusterColorChoice(color) { color = it }
        val contexts = cluster.contexts.size
        if (contexts > 0)
          TextButton(
            onClick = {
              onSplit()
              onDismiss()
            },
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(pluralStringResource(R.plurals.first_run_split, contexts, contexts))
          }
      }
    },
    confirmButton = { TextButton(onClick = save, enabled = typed != null) { Text(stringResource(R.string.cluster_pool_label_save)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.write_cancel)) } },
  )
}

/** Whether the clusters about to be added start read-only. */
@Composable
internal fun StartReadOnly(on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
  Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer, Corners.card).padding(horizontal = 12.dp, vertical = 4.dp)) {
    SwitchRow(stringResource(R.string.first_run_read_only), on, onChange, supporting = stringResource(R.string.first_run_read_only_text))
  }
}
