package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.CreateProblem
import casa.nerds.lookout.kube.CreateRead
import casa.nerds.lookout.kube.NewObject
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.YamlCreate
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.kube.YamlProblem
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Where a creation starts: [namespace], the one the screen is in, for documents that name none;
 * [kind] (with its [group]) for a skeleton of that kind, or [from], an object to copy. [id] keeps
 * the text apart from the other creations of the cluster while it is written.
 */
data class CreateStart(val id: String, val namespace: String?, val kind: String? = null, val group: String? = null, val from: JsonObject? = null) {
  companion object {
    /** Keeps a start that copies no object across a screen built again (a configuration change), as an edit's text is kept. */
    val Saver: Saver<CreateStart?, Any> =
      listSaver(save = { s -> s?.let { listOf(it.id, it.namespace, it.kind, it.group) }.orEmpty() }, restore = { l -> l.firstOrNull()?.let { CreateStart(it, l[1], l[2], l[3]) } })
  }
}

/**
 * Creating objects from YAML on the cluster in use: the YAML editor over the screen, then
 * [ConfirmCreate] on top of it. Each document goes to the collection of its kind; a namespaced
 * one without a namespace goes to the one [start] names, else `default`. Leaving the
 * confirmation before anything was sent comes back to the text; [navigate] opens an object
 * that was created; [onDone] closes it all.
 */
@Composable
fun CreateFlow(start: CreateStart, navigate: (NavKey) -> Unit, onDone: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  // The cluster in use when the flow opened: the text, the dry runs and the requests all go to it.
  val data by produceState<ClusterData?>(null) { value = app.currentData() }
  val cluster = remember { app.clusters.selected.value?.context.orEmpty() }
  val d = data ?: return
  val catalog by d.catalog.state.collectAsStateWithLifecycle()
  // Built-in kinds need no catalog: a cluster whose discovery fails can still create them.
  val known = catalog.value != null || catalog.error != null
  val namespace = start.namespace ?: DEFAULT_NAMESPACE
  val id = "$cluster create ${start.id}"
  if (!known) {
    YamlEditorWindow(remember { YamlDraft(JsonObject(emptyMap()), "") }, stringResource(R.string.create_yaml), "$namespace · $cluster", null, stringResource(R.string.create_reading), canReview = false, onClose = onDone, onReview = {}) {}
    return
  }
  val draft =
    remember(id) {
      YamlDrafts.of(id) {
        start.from?.let { YamlCreate.duplicate(it) }?.let(YamlEdit::write) ?: YamlCreate.skeleton(start.kind?.let { typeOf(it, start.group, catalog.value) }, start.namespace)
      }
    }
  var read by remember { mutableStateOf<Pair<String, CreateRead>?>(null) }
  var review by remember { mutableStateOf<List<NewObject>?>(null) }
  val text = draft.value.text
  LaunchedEffect(text, catalog.value) {
    // Typing in a row is read once it pauses.
    delay(READ_AFTER_MS)
    read = text to withContext(Dispatchers.Default) { YamlCreate.read(text, catalog.value, namespace) }
  }
  val current = read?.takeIf { it.first == text }?.second
  val objects = (current as? CreateRead.Ok)?.objects?.takeIf { it.isNotEmpty() }
  val problem = (current as? CreateRead.Bad)?.let { b -> b.line to said(b) }
  val close = {
    YamlDrafts.drop(id)
    onDone()
  }
  YamlEditorWindow(
    draft,
    stringResource(R.string.create_yaml),
    "$namespace · $cluster",
    problem,
    hint = if (text.isBlank()) stringResource(R.string.create_hint, namespace) else null,
    canReview = objects != null,
    onClose = close,
    onReview = { review = objects },
  ) {}
  review?.let { list ->
    ConfirmCreate(list, cluster, d::write, onBack = { review = null }, onOpen = { key ->
      close()
      navigate(key)
    }, onDone = close)
  }
}

@Composable
private fun said(b: CreateRead.Bad): String =
  when (val p = b.problem) {
    is CreateProblem.Yaml ->
      when (val y = p.problem) {
        is YamlProblem.Syntax -> stringResource(R.string.yaml_bad_syntax, b.line, y.message)
        YamlProblem.NotAnObject -> stringResource(R.string.yaml_bad_root, b.line)
        is YamlProblem.Identity -> stringResource(R.string.yaml_bad_identity, b.line, y.field, y.expected)
      }
    is CreateProblem.Missing -> stringResource(R.string.create_bad_missing, b.line, p.field)
    is CreateProblem.UnknownKind -> stringResource(R.string.create_bad_kind, b.line, p.kind, p.apiVersion)
    is CreateProblem.Twice -> stringResource(R.string.create_bad_twice, b.line, p.document)
  }

/**
 * What the page of [key] offers to create: in a Namespace, new objects there; on any other
 * object, read as [obj], a copy of it. Not a copy of a Secret, whose values the text would show.
 */
fun createStart(key: ObjectKey, obj: JsonObject?): CreateStart? =
  when {
    key.kind == "Namespace" && key.group.isNullOrEmpty() -> CreateStart("in ${key.name}", key.name)
    obj != null && YamlEdit.editable(key.group.orEmpty(), key.kind) -> CreateStart("copy $key", key.namespace, from = obj)
    else -> null
  }

/**
 * The row of Search that starts a creation: on the browse page, and over a list of one kind or
 * one namespace, which [start] names under its title. Dimmed, saying why, on a read-only cluster.
 */
@Composable
fun CreateRow(start: CreateStart, onClick: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  val enabled = selected?.key !in readOnly
  Surface(onClick = onClick, enabled = enabled, shape = Corners.card, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
    Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.create_yaml), style = MaterialTheme.typography.bodyMedium, color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        when {
          !enabled -> Text(stringResource(R.string.read_only_reason), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          start.kind != null || start.namespace != null ->
            Text(listOfNotNull(start.kind, start.namespace).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}

/** The kind a word names (`Deployment`, `deploy`, `certificates.cert-manager.io`), in [group] when given: Lookout's own first, then the cluster's. */
private fun typeOf(word: String, group: String?, catalog: ApiCatalog?): ResourceType? =
  ResourceTypes.forKind(word)?.takeIf { group == null || it.group == group } ?: catalog?.find(word, group)?.type ?: catalog?.resolve(word, group)?.type

/** Where a namespaced object goes when neither its document nor the screen names a namespace, as kubectl does without one in its context. */
private const val DEFAULT_NAMESPACE = "default"

private const val READ_AFTER_MS = 250L
