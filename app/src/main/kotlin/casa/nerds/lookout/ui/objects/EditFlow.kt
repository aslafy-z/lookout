package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.kube.YamlEdit
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.serialization.json.JsonObject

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

  fun drop(id: String) {
    drafts.remove(id)
  }
}

/**
 * Editing the object [key] of [cluster], read as [source]: the list of its edits, then the form
 * of one or the YAML editor, then [ConfirmWrite] on top of it. Leaving the confirmation without
 * sending comes back to the form or the text as it was, and [refresh] reads the object again,
 * so an edit refused as stale starts from the object as it is. [onDone] gets what was done to
 * say on the page, or null when nothing was.
 */
@Composable
fun EditFlow(
  source: ObjectEdits.Source,
  key: ObjectKey,
  cluster: String,
  gitOpsOwner: String?,
  write: suspend (WriteAction, dryRun: Boolean) -> Sent,
  refresh: () -> Unit,
  onDone: (String?) -> Unit,
) {
  val id = "$cluster ${source.path}"
  var yaml by remember { mutableStateOf(YamlDrafts.has(id)) }
  var review by remember { mutableStateOf<WriteAction?>(null) }
  val namespace = key.namespace.orEmpty()
  if (yaml) {
    val live = remember(source.obj) { YamlEdit.clean(source.obj) }
    val draft = remember(id) { YamlDrafts.of(id, live) }
    YamlEditor(
      draft,
      name = listOf(namespace, key.name).filter { it.isNotEmpty() }.joinToString("/"),
      live = live,
      onClose = {
        YamlDrafts.drop(id)
        onDone(null)
      },
    ) { edited ->
      review = WriteAction.EditYaml(source.path, namespace, key.name, draft.base, edited)
    }
  } else {
    EditSheet(source, yaml = YamlEdit.editable(key.group.orEmpty(), key.kind), onCancel = { onDone(null) }, onYaml = { yaml = true }) { edit ->
      review = WriteAction.Edit(source.path, namespace, key.name, source.resourceVersion, edit)
    }
  }
  review?.let { action ->
    ConfirmWrite(action, cluster, gitOpsOwner, write) { message ->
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
