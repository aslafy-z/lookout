package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Composable
import casa.nerds.lookout.kube.AdmissionView
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.store.StoredCluster

/**
 * The YAML texts being written, by cluster and object. A page that reads its object again, or
 * fails to for a moment, leaves and comes back: the text a person typed is held here meanwhile,
 * until it is sent or given up.
 */
object YamlDrafts {
  private val drafts = mutableMapOf<String, YamlDraft>()

  fun has(id: String): Boolean = id in drafts

  /** The draft of [id], opened on [base] when there is none yet. */
  fun of(id: String, base: JsonObject): YamlDraft = drafts.getOrPut(id) { YamlDraft(base) }

  /** The draft of [id], [start] when there is none yet: a text of new objects, which has no object to start from. */
  fun start(id: String, start: () -> YamlDraft): YamlDraft = drafts.getOrPut(id, start)

  fun drop(id: String) {
    drafts.remove(id)
  }
}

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
  val id = "$cluster ${source.path}"
  // An edit goes to the cluster it was started on, even if another is picked while editing.
  val sendTo = remember { target }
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
