package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.painterResource
import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontFamily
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
 * those after the namespace of the kubeconfig context, or `default` when it names none.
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
  Column {
    Section(stringResource(R.string.access_section))
    Selectable(Modifier.padding(horizontal = 4.dp)) {
      Column {
        accessLine(access, admissionRefused).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        // Where nothing is listed across the cluster the line above says it of every list.
        if (access.everyNamespace) Names(stringResource(R.string.access_refused_lists), refusedNames(access.refused - Listed.NODES), Mono)
        Names(stringResource(R.string.access_refused_reads), refusedReads.map { it.title }, null)
      }
    }
    if (access.everyNamespace) return@Column
    if (access.namespaces.isNotEmpty()) NamesTitle(stringResource(R.string.access_namespaces_read), Modifier.padding(horizontal = 4.dp))
    FlatRows(access.namespaces) { namespace ->
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f)) { Text(namespace, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
        if (namespace in added) TextButton(onClick = { keepNamespaces(app, cluster, added - namespace) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.access_namespace_remove)) }
        else Text(stringResource(if (access.byDefault) R.string.access_namespace_default else if (namespace in access.closed) R.string.access_namespace_closed else R.string.access_namespace_context), Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    AddNamespace(taken = access.namespaces, offered = namedNamespaces(app, cluster) - access.namespaces.toSet(), mayRead = data::mayRead) { keepNamespaces(app, cluster, added + it) }
  }
}

/** Asks for the first namespace to read of [cluster], which its credentials may not list across and whose context names none that can be read; those of [access] were tried, so they are not offered. */
@Composable
internal fun FirstNamespace(app: LookoutApplication, cluster: StoredCluster, access: AccessView) {
  val data = remember(cluster.key) { app.data(cluster) }
  Column { AddNamespace(taken = emptyList(), offered = namedNamespaces(app, cluster) - access.namespaces.toSet(), mayRead = data::mayRead) { keepNamespaces(app, cluster, app.clusters.namespaces.value[cluster.key].orEmpty() + it) } }
}

/** The namespaces its kubeconfig names for [cluster]: in the file as it is kept, and in those imported for it. */
@Composable
private fun namedNamespaces(app: LookoutApplication, cluster: StoredCluster): List<String> = (cluster.namespacesBeside + app.clusters.namedNamespaces.collectAsStateWithLifecycle().value[cluster.key].orEmpty()).distinct()

/** Reads [namespaces] of [cluster] from now on, after the one of its context. */
private fun keepNamespaces(app: LookoutApplication, cluster: StoredCluster, namespaces: List<String>) {
  app.clusters.setNamespaces(cluster.key, namespaces.distinct())
  // On the application's scope: the lists are read again even when the page closes meanwhile.
  app.appScope.launch { app.data(cluster).namespacesChanged() }
}

/** [names] one under the other, each on a line of its own, under what they share; nothing when there is none. */
@Composable
private fun Names(title: String, names: List<String>, font: FontFamily?) {
  if (names.isEmpty()) return
  NamesTitle(title)
  names.forEach { Text(it, fontFamily = font, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun NamesTitle(title: String, modifier: Modifier = Modifier) {
  Text(title, modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * What the access of a connection means, in a few sentences: whether the cluster is read
 * namespace by namespace, whether nodes are missing, whether some lists show a part only, and
 * whether no admission webhook or policy may be listed ([admissionRefused]), which leaves every
 * page without an Admission tab. The names are rows under it.
 */
@Composable
private fun accessLine(access: AccessView, admissionRefused: Boolean): String = accessSentences(access, admissionRefused).map { stringResource(it) }.joinToString(" ")

internal fun accessSentences(access: AccessView, admissionRefused: Boolean): List<Int> =
  listOfNotNull(
    when {
      access.everyNamespace -> null
      access.namespaces.isEmpty() -> R.string.access_limited_no_namespace
      else -> R.string.access_limited_namespaces
    },
    when {
      access.nodes -> null
      access.everyNamespace -> R.string.access_limited_no_nodes
      else -> R.string.access_no_nodes
    },
    R.string.access_limited_lists.takeIf { access.everyNamespace && (access.refused - Listed.NODES).isNotEmpty() },
    R.string.access_refused_admission.takeIf { admissionRefused },
  )

/** Lists as kubectl names them: the resource, then its API group when it has one (`jobs.batch`). */
internal fun refusedNames(lists: Collection<Listed>): List<String> = lists.map { if (it.group.isEmpty()) it.resource else "${it.resource}.${it.group}" }.sorted()

/**
 * A field for the name of a namespace and its Add button, which takes only a name the API server
 * would and that is not among [taken]; those [offered] are a tap away. One where the credentials
 * may read nothing ([mayRead]), a wrong name most of the time, is not added, and says so.
 */
@Composable
private fun AddNamespace(taken: List<String>, offered: List<String>, mayRead: suspend (String) -> Boolean, onAdd: (String) -> Unit) {
  var typed by rememberSaveable { mutableStateOf("") }
  var asking by remember { mutableStateOf(false) }
  var unread by rememberSaveable { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val name = typed.trim()
  val valid = Access.isNamespaceName(name) && name !in taken && !asking
  fun add(namespace: String) {
    if (asking) return
    asking = true
    unread = null
    scope.launch {
      try {
        if (mayRead(namespace)) {
          onAdd(namespace)
          if (typed.trim() == namespace) typed = ""
        } else unread = namespace
      } finally {
        asking = false
      }
    }
  }
  if (offered.isNotEmpty()) {
    NamesTitle(stringResource(R.string.access_namespaces_beside), Modifier.padding(horizontal = 4.dp))
    LazyRow(contentPadding = PaddingValues(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      items(offered, key = { it }) { namespace ->
        AssistChip(
          onClick = { add(namespace) },
          enabled = !asking,
          label = { Text(namespace, fontFamily = Mono) },
          leadingIcon = { Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.access_namespace_add), modifier = Modifier.size(20.dp)) },
        )
      }
    }
  }
  val label = stringResource(if (taken.isEmpty()) R.string.access_namespace_first else R.string.access_namespace_field)
  Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    InsetField(
      value = typed,
      onValueChange = {
        typed = it
        unread = null
      },
      modifier = Modifier.weight(1f),
      placeholder = label,
      label = label,
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
      onDone = { if (valid) add(name) },
    )
    TextButton(onClick = { add(name) }, enabled = valid, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.access_namespace_add)) }
  }
  unread?.let { Text(stringResource(R.string.access_namespace_nothing, it), Modifier.padding(start = 4.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
}
