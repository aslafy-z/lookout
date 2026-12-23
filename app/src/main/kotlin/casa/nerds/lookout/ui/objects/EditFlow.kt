package casa.nerds.lookout.ui.objects

import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Composable
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.kube.InlineCredentials
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.store.DraftId
import casa.nerds.lookout.store.DraftStore
import casa.nerds.lookout.store.KeptDraft
import casa.nerds.lookout.store.StoredCluster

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
    val sealed = kept?.takeUnless { InlineCredentials.named(it.text) || InlineCredentials.named(it.opened) }?.let { runCatching { store.seal(it) }.getOrNull() }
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
 * or once the person kept theirs over it. [onDone] gets what was done to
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
  onDone: (String?) -> Unit,
) {
  // An edit goes to the cluster it was started on, even if another is picked while editing.
  val sendTo = remember { target }
  val id = DraftId(sendTo?.key ?: cluster, source.path)
  val send = remember { write }
  var yaml by remember { mutableStateOf(YamlDrafts.has(id)) }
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
  if (yaml) {
    val live = remember(source.obj) { YamlEdit.clean(source.obj) }
    val draft = remember(id) { YamlDrafts.of(id, live) }
    KeepTyped(id, draft)
    YamlEditor(
      draft,
      name = listOf(namespace, key.name).filter { it.isNotEmpty() }.joinToString("/"),
      live = live,
      gone = gone,
      onClose = {
        YamlDrafts.drop(id)
        onDone(null)
      },
    ) { edited ->
      review = WriteAction.EditYaml(source.path, namespace, key.name, draft.base, edited)
    }
  } else {
    EditSheet(source, yaml = YamlEdit.editable(key.group.orEmpty(), key.kind), schema = schema, onCancel = { onDone(null) }, onYaml = { yaml = true }) { edit ->
      review = WriteAction.Edit(source.path, namespace, key.name, source.resourceVersion, edit)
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
