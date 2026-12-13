package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.Access
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What the credentials of [cluster] cannot list or read, shown only when there is something:
 * every list refused across the cluster, and the integrations whose read Now could not make, so
 * Now's "see the cluster's access" always lands on what it means, and admission webhooks and
 * policies when none may be listed. When they cannot list across
 * the cluster, the namespaces the person added follow, with the way to add one: Lookout reads
 * those after the namespace of the kubeconfig context.
 */
@Composable
internal fun AccessSection(app: LookoutApplication, cluster: StoredCluster) {
  val data = remember(cluster.key) { app.data(cluster) }
  val inUse = remember(cluster.key) { app.integrations.knownFor(cluster.key).let { (found, disabled) -> found.orEmpty().filter { it.id !in disabled && !it.unread }.map { it.kind }.toSet() } }
  val refusedReads by remember(data, inUse) { data.refusedIntegrations(inUse) }.collectAsStateWithLifecycle(emptyList())
  // A list refused across the cluster is learned when it is read, by any page: the access is read again after each one settles.
  LaunchedEffect(data) {
    combine(listOf(data.nodes, data.pods, data.metadata).map { r -> r.last.map { it.fetchedAt to it.error } }) { it.toList() }.distinctUntilChanged().collect { data.access.stale(Priority.BACKGROUND) }
  }
  // The admission read as the object pages last made it: this page does not read it.
  val admissionRefused = data.admission.last.collectAsStateWithLifecycle().value.value?.refused == true
  val access = data.access.collectOnPage().value.value ?: return
  if (!access.limited && refusedReads.isEmpty() && !admissionRefused) return
  val added = app.clusters.namespaces.collectAsStateWithLifecycle().value[cluster.key].orEmpty()
  fun keep(namespaces: List<String>) {
    app.clusters.setNamespaces(cluster.key, namespaces)
    // On the application's scope: the lists are read again even when this page closes meanwhile.
    app.appScope.launch { data.namespacesChanged() }
  }
  Column {
    Section(stringResource(R.string.access_section))
    Selectable(Modifier.padding(horizontal = 4.dp)) { Text(accessLine(access, refusedReads, admissionRefused), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (access.everyNamespace) return@Column
    FlatRows(added, Modifier.padding(top = 4.dp)) { namespace ->
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f)) { Text(namespace, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
        TextButton(onClick = { keep(added - namespace) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.access_namespace_remove)) }
      }
    }
    AddNamespace(taken = access.namespaces) { keep(added + it) }
  }
}

/**
 * The access of a connection in a few sentences: which namespaces are read, whether nodes are
 * missing, the other lists refused across the cluster, the integrations Now could not read, and
 * whether no admission webhook or policy may be listed ([admissionRefused]), which leaves every
 * page without an Admission tab.
 */
@Composable
private fun accessLine(access: AccessView, refusedReads: List<IntegrationKind>, admissionRefused: Boolean): String {
  // Where nothing is listed across the cluster the namespaces line says it for every list.
  val lists = if (access.everyNamespace) refusedNames(access.refused - Listed.NODES) else emptyList()
  return listOfNotNull(
      when {
        access.everyNamespace -> null
        access.namespaces.isEmpty() -> stringResource(R.string.access_limited_no_namespace)
        else -> stringResource(R.string.access_limited_namespaces, access.namespaces.joinToString())
      },
      when {
        access.nodes -> null
        access.everyNamespace -> stringResource(R.string.access_limited_no_nodes)
        else -> stringResource(R.string.access_no_nodes)
      },
      lists.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.access_refused_lists, it.joinToString()) },
      refusedReads.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.access_refused_reads, it.joinToString { k -> k.title }) },
      stringResource(R.string.access_refused_admission).takeIf { admissionRefused },
    )
    .joinToString(" ")
}

/** Lists as kubectl names them: the resource, then its API group when it has one (`jobs.batch`). */
internal fun refusedNames(lists: Collection<Listed>): List<String> = lists.map { if (it.group.isEmpty()) it.resource else "${it.resource}.${it.group}" }.sorted()

/** A field for the name of a namespace and its Add button, which takes only a name the API server would and that is not among [taken]. */
@Composable
private fun AddNamespace(taken: List<String>, onAdd: (String) -> Unit) {
  var typed by rememberSaveable { mutableStateOf("") }
  val name = typed.trim()
  val valid = Access.isNamespaceName(name) && name !in taken
  fun add() {
    if (!valid) return
    onAdd(name)
    typed = ""
  }
  val label = stringResource(R.string.access_namespace_field)
  Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    InsetField(
      value = typed,
      onValueChange = { typed = it },
      modifier = Modifier.weight(1f),
      placeholder = label,
      label = label,
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { add() }),
    )
    TextButton(onClick = ::add, enabled = valid, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.access_namespace_add)) }
  }
}
