package casa.nerds.lookout.ui.objects

import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.components.rememberSheetCluster
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.kube.SecretText
import casa.nerds.lookout.text.resolve
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.kube.CreateForm
import casa.nerds.lookout.kube.EditForm
import casa.nerds.lookout.kube.FormNames
import casa.nerds.lookout.kube.InlineCredentials
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.SchemaSkeleton
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.PodTurns
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.kube.YamlView
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.builtIn
import casa.nerds.lookout.store.DraftId
import casa.nerds.lookout.store.DraftStore
import casa.nerds.lookout.store.KeptDraft
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.machines.rememberClusterData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * The YAML texts being written, by cluster and object. A page that reads its object again, or
 * fails to for a moment, leaves and comes back: the text a person typed is held here meanwhile,
 * until it is sent or given up. [store] holds it too, for a process that ends before that; a
 * text that may hold a credential is in memory only.
 */
object YamlDrafts {
  private val drafts = mutableMapOf<DraftId, YamlDraft>()

  /** Where the texts outlive the process, set as the app starts. */
  @Volatile var store: DraftStore? = null

  @Synchronized fun has(id: DraftId): Boolean = id in drafts || store?.has(id) == true

  /** The draft of [id], opened on [base] when there is none yet. */
  fun of(id: DraftId, base: JsonObject): YamlDraft = start(id) { YamlDraft(base) }

  /** The draft of [id], [start] when there is none yet: a text of new objects, which has no object to start from. */
  @Synchronized
  fun start(id: DraftId, start: () -> YamlDraft): YamlDraft =
    drafts.getOrPut(id) { store?.read(id)?.let { (d, at) -> YamlDraft(d.base, d.opened, d.hints?.let(::YamlGhosts), typed = d.text, keptAt = at) } ?: start() }

  /** The text typed for [id] and not sent; null when there is none. */
  @Synchronized fun typed(id: DraftId): String? = drafts[id]?.let { it.kept()?.text } ?: store?.read(id)?.first?.text

  /** Has [store] hold [kept], what [draft] is now; or nothing, when it is null or may hold a credential. Not once the draft was dropped. Blocks. */
  fun keep(id: DraftId, draft: YamlDraft, kept: KeptDraft?) {
    val store = store ?: return
    val sealed = kept?.takeUnless { InlineCredentials.mayShow(it.text) || InlineCredentials.mayShow(it.opened) || YamlView.hides(it.base) }?.let { runCatching { store.seal(it) }.getOrNull() }
    synchronized(this) {
      if (drafts[id] !== draft) return
      // A text that cannot be written stays in memory.
      if (sealed == null) store.drop(id) else { val _ = runCatching { store.write(id, sealed) } }
    }
  }

  @Synchronized
  fun drop(id: DraftId) {
    drafts.remove(id)
    store?.drop(id)
  }

  /** Drops every text of [clusters], removed from the app. */
  @Synchronized
  fun forget(clusters: Collection<String>) {
    drafts.keys.removeAll { it.cluster in clusters }
    store?.forget(clusters)
  }

  @VisibleForTesting @Synchronized internal fun clearMemory() = drafts.clear()
}

/** Keeps the text of [draft] on disk as it is typed, once typing pauses. */
@Composable
internal fun KeepTyped(id: DraftId, draft: YamlDraft) {
  LaunchedEffect(id, draft) {
    snapshotFlow { draft.kept() }.collectLatest { kept ->
      delay(KEEP_AFTER_MS)
      withContext(Dispatchers.IO) { YamlDrafts.keep(id, draft, kept) }
    }
  }
}

private const val KEEP_AFTER_MS = 500L

/** The plain fields of `spec` a form offers, from the schema of the kind: being read, read, or not readable. */
sealed interface SchemaRead {
  data object Reading : SchemaRead

  data class Ready(val fields: List<SchemaField>) : SchemaRead

  data object Failed : SchemaRead
}

/**
 * Editing the object [key] of [cluster], read as [source]: the list of its edits, then the form
 * of one or the YAML editor, then [ConfirmWrite] on top of it. [fields] reads the schema of the
 * kind when the list opens, for the kinds whose plain `spec` fields get a form. Leaving the confirmation without
 * sending comes back to the form or the text as it was, and [refresh] reads the object again,
 * so an edit refused as stale starts from the object as it is. A form sends the version of the
 * latest read: it lets an edit through only while that read holds the value it was filled with,
 * or once the person kept theirs over it. The form of all the fields ([EditForm]) sends its
 * differences the way the YAML editor does. Both show the values of a Secret as text
 * ([SecretText]): they open after the device unlock, each time. [opensOn] is the form it opens on,
 * the list one step back. [onDone] gets what was done to
 * say on the page, or null when nothing was.
 */
@Composable
fun EditFlow(
  source: ObjectEdits.Source,
  key: ObjectKey,
  cluster: String,
  managed: Notice?,
  write: suspend (WriteAction, dryRun: Boolean, Proof?) -> Sent,
  fields: suspend () -> List<SchemaField>,
  refresh: () -> Unit,
  /** The cluster [write] goes to, which the sheets name; null for the one in use when they open. */
  target: StoredCluster? = null,
  /** What the object goes through at admission, which its confirmation tells. */
  admission: AdmissionView? = null,
  /** The object left the cluster: a text being written stays, to be copied, and anything else closes. */
  gone: Boolean = false,
  opensOn: EditOpening? = null,
  onDone: (String?) -> Unit,
) {
  // An edit goes to the cluster it was started on, even if another is picked while editing.
  val sendTo = remember { target }
  val id = DraftId(sendTo?.key ?: cluster, source.path)
  val send = remember { write }
  val secret = remember { ObjectEdits.secret(source.obj) }
  // The text of a Secret waits for the unlock again: a page that comes back shows none of it.
  var yaml by remember { mutableStateOf(!secret && YamlDrafts.has(id)) }
  var review by remember { mutableStateOf<WriteAction?>(null) }
  val namespace = key.namespace.orEmpty()
  var schema by remember { mutableStateOf<SchemaRead>(SchemaRead.Reading) }
  if (ObjectEdits.Kind.FIELD in source.kinds) {
    LaunchedEffect(source.path) {
      schema =
        try {
          SchemaRead.Ready(fields())
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          SchemaRead.Failed
        }
    }
  }
  LaunchedEffect(gone) {
    if (!gone) return@LaunchedEffect
    review = null
    if (!yaml) onDone(null)
  }
  val live = remember(source.obj) { SecretText.open(YamlEdit.clean(source.obj)) }
  val type = source.type
  val whole = rememberKindSchema(remember(type) { type?.let { ExplainKey(it.kind, it.group.takeIf { g -> g.isNotEmpty() }, it.version) } })
  val start by produceState<EditForm.Start?>(null, type, whole, live) { value = if (type != null && whole != null) withContext(Dispatchers.Default) { EditForm.of(type, whole, live) } else null }
  var form by if (secret) remember { mutableStateOf(false) } else rememberSaveable { mutableStateOf(false) }
  var refused by remember { mutableStateOf<String?>(null) }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val on = rememberSheetCluster(target)
  val title = listOf(namespace, key.name).filter { it.isNotEmpty() }.joinToString("/")
  var asking by remember { mutableStateOf(false) }
  fun unlocked(open: () -> Unit) {
    if (!secret) return open()
    if (asking) return
    asking = true
    scope.launch {
      refused = null
      try {
        val _ = requireUnlock(context, context.getString(R.string.edit), title, on)
        open()
      } catch (e: UnlockException) {
        refused = e.txt.resolve(context.resources)
      } finally {
        asking = false
      }
    }
  }
  val opened = start
  if (yaml) {
    val draft = remember(id) { YamlDrafts.of(id, live) }
    KeepTyped(id, draft)
    YamlEditor(
      draft,
      name = title,
      live = live,
      gone = gone,
      onClose = {
        YamlDrafts.drop(id)
        onDone(null)
      },
    ) { edited ->
      review = WriteAction.EditYaml(source.path, namespace, key.name, SecretText.close(draft.base), SecretText.close(edited), PodTurns.ofEdit(key.builtIn.orEmpty(), source.obj, edited))
    }
  } else if (form && opened != null && type != null && whole != null) {
    EditFormWindow(
      type,
      title,
      namespace,
      opened,
      whole,
      onYaml = { base, edited ->
        val _ = YamlDrafts.start(id) { YamlDraft(base, typed = YamlEdit.write(edited, base)) }
        yaml = true
      },
      onClose = { onDone(null) },
    ) { base, edited ->
      review = WriteAction.EditYaml(source.path, namespace, key.name, SecretText.close(base), SecretText.close(edited), PodTurns.ofEdit(key.builtIn.orEmpty(), source.obj, edited))
    }
  } else {
    EditSheet(source, schema = schema, refused = refused, onCancel = { onDone(null) }, onYaml = { unlocked { yaml = true } }, onForm = { unlocked { form = true } }.takeIf { opened != null }, opensOn = opensOn) { edit ->
      review = WriteAction.Edit(source.path, namespace, key.name, ObjectEdits.mark(source.obj, edit), edit, PodTurns.of(key.builtIn.orEmpty(), source.obj))
    }
  }
  review?.takeIf { !gone }?.let { action ->
    ConfirmWrite(action, managed, send, sendTo, admission) { message ->
      review = null
      if (message == null) {
        refresh()
      } else {
        YamlDrafts.drop(id)
        onDone(message)
      }
    }
  }
}

/**
 * All the fields [live] sets, in the form of a new object: what is typed stays while the page
 * goes on reading the object, and a change of the cluster to a field being edited is told over
 * the buttons. [onReview] and [onYaml] get the object it was typed over and that object edited.
 */
@Composable
private fun EditFormWindow(
  type: ResourceType,
  name: String,
  namespace: String,
  live: EditForm.Start,
  schema: KindSchema,
  onYaml: (base: JsonObject, edited: JsonObject) -> Unit,
  onClose: () -> Unit,
  onReview: (base: JsonObject, edited: JsonObject) -> Unit,
) {
  // What is typed over a Secret, or where a credential can be, stays out of the state saved for the screen.
  val state = if (ObjectEdits.secret(live.obj) || CreateForm.secret(type)) remember { CreateFormState.of(live) } else rememberSaveable(saver = remember { CreateFormState.saver(live) }) { CreateFormState.of(live) }
  LaunchedEffect(live) { state.follow(live) }
  val from = state.from ?: live
  val data = rememberClusterData()
  val catalog = data?.catalog?.state?.collectAsStateWithLifecycle()?.value?.value
  val edited = { EditForm.edited(from, from.fields + state.added, state.typed) }
  // What the cluster changed elsewhere in the object goes along with the edit.
  val clash = from.obj != live.obj && remember(from, live, state.added, state.typed) { !YamlEdit.fits(live.obj, from.obj, edited()) }
  CreateFormWindow(
    type,
    name,
    from.fields,
    state,
    onYaml = { onYaml(from.obj, edited()) },
    onReview = { onReview(from.obj, edited()) },
    onClose = onClose,
    body = remember(from) { SchemaSkeleton.nodeOf(from.obj) as SchemaSkeleton.Node.Fields },
    schema = schema,
    offers = { f ->
      val port = FormNames.port(type, f, state::text)
      if (data == null) emptyList() else if (port != null) portsOf(data, port, namespace) else namesOf(data, catalog, FormNames.of(type, f), namespace) + wordsOf(catalog, type, f)
    },
    notice =
      if (!clash) null
      else {
        {
          Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            Text(stringResource(R.string.yaml_changed), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              TextButton(onClick = { state.restart(live) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_start_over)) }
              if (from.fits(live)) TextButton(onClick = { state.keep(live) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.edit_keep)) }
            }
          }
        }
      },
  )
}
