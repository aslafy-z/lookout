package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** What [a] does and to what, "Scale web": the title of its sheet, and the line of the screen lock that follows. */
internal fun titleOf(a: WriteAction): Txt =
  when (a) {
    is ModuleWrite -> txt(a.title, a.name)
    is WriteAction.Restart -> txt(R.string.write_restart_title, a.name)
    is WriteAction.Scale -> txt(R.string.write_scale_title, a.name)
    is WriteAction.AutoscalerRange -> txt(R.string.write_range_title, a.name)
    is WriteAction.Delete -> if (a.force) txt(R.string.delete_force_title, a.name) else txt(R.string.delete_title, a.kind, a.name)
    is WriteAction.DeleteNodeShell -> txt(R.string.node_shell_delete_title, a.name)
    is WriteAction.Cordon -> txt(if (a.cordon) R.string.write_cordon_title else R.string.write_uncordon_title, a.name)
    is WriteAction.Evict -> txt(R.string.write_evict_title, a.name)
    is WriteAction.RunCronJob -> txt(R.string.write_run_now_title, a.name)
    is WriteAction.CronSuspend -> txt(if (a.suspend) R.string.write_suspend_title else R.string.write_resume_title, a.name)
    is WriteAction.Rollback -> txt(R.string.write_rollback_title, a.name)
    is WriteAction.RolloutPause -> txt(if (a.pause) R.string.write_rollout_pause_title else R.string.write_rollout_resume_title, a.name)
    is WriteAction.EditYaml -> txt(R.string.write_yaml_title, a.name)
    is WriteAction.Create -> txt(R.string.create_title, a.kind, a.name)
    is WriteAction.Edit ->
      when (val e = a.edit) {
        is ObjectEdit.Image -> txt(R.string.write_edit_image_title, a.name)
        is ObjectEdit.Size -> txt(R.string.write_edit_size_title, a.name)
        is ObjectEdit.Env -> txt(if (e.value == null) R.string.write_edit_env_remove_title else R.string.write_edit_env_title, e.variable, a.name)
        is ObjectEdit.Resources -> txt(if (e.quantity == null) R.string.write_edit_resources_remove_title else R.string.write_edit_resources_title, a.name)
        is ObjectEdit.Data -> txt(if (e.value == null) R.string.write_edit_data_remove_title else R.string.write_edit_data_title, e.key, a.name)
        is ObjectEdit.Field -> txt(if (e.value == null) R.string.write_edit_field_remove_title else R.string.write_edit_field_title, e.field.name, a.name)
        is ObjectEdit.Meta ->
          if (e.annotation) txt(if (e.value == null) R.string.write_edit_annotation_remove_title else R.string.write_edit_annotation_title, e.key, a.name)
          else txt(if (e.value == null) R.string.write_edit_label_remove_title else R.string.write_edit_label_title, e.key, a.name)
      }
  }

/** From which revision [a] goes to which, and the images that go back with it: `Revision 14 → 13 · image 1.5 → 1.4`. */
internal fun revisionsOf(a: WriteAction.Rollback): Txt =
  (listOf(txt(R.string.write_rollback_revisions, a.from, a.revision)) + a.history.firstOrNull { it.revision == a.revision }?.moved.orEmpty().map(::raw)).joined(" · ")

/** What the page of the object says once the API server took [a]: what it changed, or what it asked for when a controller has still to do it. Never the value of a variable or of a key. */
internal fun doneOf(a: WriteAction): Txt =
  when (a) {
    is ModuleWrite -> txt(a.done)
    is WriteAction.Restart -> txt(R.string.write_restart_done)
    is WriteAction.Scale -> txt(R.string.write_scale_done, a.from, a.to)
    is WriteAction.AutoscalerRange -> txt(R.string.write_range_done, a.min, a.max)
    is WriteAction.Delete -> txt(R.string.delete_done, a.name)
    is WriteAction.DeleteNodeShell -> txt(R.string.delete_done, a.name)
    is WriteAction.Cordon -> txt(if (a.cordon) R.string.write_cordon_done else R.string.write_uncordon_done)
    is WriteAction.Evict -> txt(R.string.write_evict_done)
    is WriteAction.RunCronJob -> txt(R.string.write_job_created, a.job)
    is WriteAction.CronSuspend -> txt(if (a.suspend) R.string.write_suspend_done else R.string.write_resume_done)
    is WriteAction.Rollback -> txt(R.string.write_rollback_done, a.revision)
    is WriteAction.RolloutPause -> txt(if (a.pause) R.string.write_rollout_pause_done else R.string.write_rollout_resume_done)
    is WriteAction.EditYaml -> txt(R.string.write_yaml_done)
    is WriteAction.Create -> txt(R.string.create_step_created, a.name)
    is WriteAction.Edit ->
      when (val e = a.edit) {
        is ObjectEdit.Image -> txt(R.string.write_edit_image_done, KindPages.shortImage(e.image))
        is ObjectEdit.Size -> txt(R.string.write_edit_size_done, e.quantity)
        is ObjectEdit.Env -> txt(if (e.value == null) R.string.write_edit_env_remove_done else R.string.write_edit_env_done, e.variable)
        is ObjectEdit.Resources ->
          if (e.quantity == null) txt(if (e.limit) R.string.write_edit_limit_remove_done else R.string.write_edit_request_remove_done, e.resource)
          else txt(if (e.limit) R.string.write_edit_limit_done else R.string.write_edit_request_done, e.resource, e.quantity)
        is ObjectEdit.Data -> txt(if (e.value == null) R.string.write_edit_data_remove_done else R.string.write_edit_data_done, e.key)
        is ObjectEdit.Field -> txt(if (e.value == null) R.string.write_edit_field_remove_done else R.string.write_edit_field_done, e.field.name)
        is ObjectEdit.Meta ->
          if (e.annotation) txt(if (e.value == null) R.string.write_edit_annotation_remove_done else R.string.write_edit_annotation_done, e.key)
          else txt(if (e.value == null) R.string.write_edit_label_remove_done else R.string.write_edit_label_done, e.key)
      }
  }

/** What the button that sends [a] says: the unlock it asks for, then the word of the button that opened the sheet. */
@Composable
internal fun unlockTo(a: WriteAction): String =
  when {
    a is WriteAction.Edit || a is WriteAction.EditYaml -> stringResource(R.string.write_unlock_change)
    // Its button names the file it opens: Logs, Contents.
    a is ModuleWrite && a.fetch != null -> stringResource(R.string.write_unlock_read)
    else -> unlockTo(stringResource(labelOf(a)))
  }

/** "Unlock and restore", for a sheet whose button opened on [verb]. */
@Composable
internal fun unlockTo(verb: String): String = stringResource(R.string.write_unlock_to, verb.replaceFirstChar { it.lowercase() })
