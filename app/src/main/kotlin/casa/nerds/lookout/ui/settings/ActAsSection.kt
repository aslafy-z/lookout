package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Impersonation
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.ActAsFields
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberActAs
import casa.nerds.lookout.ui.components.rememberActAsDraft
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * Who every call to [cluster] acts as, as `kubectl --as`: the user and what goes with it, where
 * it comes from (the kubeconfig, or the person), and Change, which opens [ActAsSheet].
 */
@Composable
internal fun ActAsSection(app: LookoutApplication, cluster: StoredCluster) {
  val actAs = rememberActAs(cluster)
  val set by app.clusters.actAs.collectAsStateWithLifecycle()
  val fromFile = cluster.key !in set && !actAs.empty
  var editing by rememberSaveable(cluster.key) { mutableStateOf(false) }
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Section(stringResource(R.string.act_as))
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        val user = actAs.user
        if (user != null) Selectable { Text(user, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
        else Text(stringResource(R.string.act_as_unset), style = MaterialTheme.typography.bodyMedium)
        val more =
          listOfNotNull(
            actAs.groupsText.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.act_as_groups_line, it) },
            actAs.uid?.let { stringResource(R.string.act_as_uid_line, it) },
            actAs.extra.values.sumOf { it.size }.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.act_as_extra_line, it, it) },
            if (fromFile) stringResource(R.string.act_as_from_kubeconfig) else null,
          )
        if (more.isNotEmpty()) Text(more.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      actAs.user?.let { user -> CopyButton(stringResource(R.string.act_as_user)) { user } }
      TextButton(onClick = { editing = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.act_as_change)) }
    }
  }
  if (editing) ActAsSheet(app, cluster, actAs) { editing = false }
}

/**
 * Changes who [cluster] acts as. Saving forgets what was read as the identity before and reads
 * anew; Clear acts as the credentials themselves, and a kubeconfig with `as` fields can be gone
 * back to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActAsSheet(app: LookoutApplication, cluster: StoredCluster, current: Impersonation, onDone: () -> Unit) {
  val draft = rememberActAsDraft(current, cluster.key)
  val value = draft.value
  fun save(impersonation: Impersonation?) {
    app.appScope.launch { app.setActAs(cluster, impersonation) }
    onDone()
  }
  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.act_as), style = MaterialTheme.typography.titleLarge)
      Text(stringResource(R.string.act_as_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      ActAsFields(draft)
      Button(onClick = { save(value) }, enabled = value.problem == null && value != current, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(if (value.empty) stringResource(R.string.act_as_save_none) else stringResource(R.string.act_as_save, value.user.orEmpty()))
      }
      // A kubeconfig that sets `as` stays the way back once the person changed it.
      if (!cluster.kubeconfigActAs.empty && current != cluster.kubeconfigActAs) {
        TextButton(onClick = { save(null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.act_as_kubeconfig, cluster.kubeconfigActAs.user.orEmpty())) }
      }
      TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}
