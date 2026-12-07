package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.kube.Access
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * What the credentials of [cluster] cannot list, in one line, shown only when their access is
 * limited. When they cannot list across the cluster, the namespaces the person added follow,
 * with the way to add one: Lookout reads those after the namespace of the kubeconfig context.
 */
@Composable
internal fun AccessSection(app: LookoutApplication, cluster: StoredCluster) {
  val data = remember(cluster.key) { app.data(cluster) }
  val access = produceState(Loaded<AccessView>(), cluster.key) { data.access.state.collect { value = it } }.value.value ?: return
  if (!access.limited) return
  val added = app.clusters.namespaces.collectAsStateWithLifecycle().value[cluster.key].orEmpty()
  fun keep(namespaces: List<String>) {
    app.clusters.setNamespaces(cluster.key, namespaces)
    // On the application's scope: the lists are read again even when this page closes meanwhile.
    app.appScope.launch { data.namespacesChanged() }
  }
  Column {
    Section(stringResource(R.string.access_section))
    Selectable(Modifier.padding(horizontal = 4.dp)) { Text(accessLine(access), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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

/** The access of a connection in one sentence: which namespaces are read, and whether nodes are missing. */
@Composable
private fun accessLine(access: AccessView): String =
  listOfNotNull(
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
    )
    .joinToString(" ")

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
    Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
      Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
        if (typed.isEmpty()) Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BasicTextField(
          value = typed,
          onValueChange = { typed = it },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontFamily = Mono),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
          keyboardActions = KeyboardActions(onDone = { add() }),
          modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
      }
    }
    TextButton(onClick = ::add, enabled = valid, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.access_namespace_add)) }
  }
}
