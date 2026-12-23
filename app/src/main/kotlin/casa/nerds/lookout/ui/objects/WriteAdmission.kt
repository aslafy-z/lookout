package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.kube.AdmissionRow
import casa.nerds.lookout.kube.AdmissionState
import casa.nerds.lookout.kube.AdmissionTarget
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The write [action] makes on [target], the page's object, when no dry run gave its request (not
 * yet, or it failed). Null for an action that writes another object (a run that creates a Job, a
 * backup, a restore, a copy, an eviction, an autoscaler's range), which the page's checks do not
 * tell.
 */
internal fun opBefore(action: WriteAction, target: AdmissionTarget): AdmissionOp? {
  if (action.name != target.name || action.namespace != target.namespace.orEmpty()) return null
  return when (action) {
    is WriteAction.Delete, is WriteAction.DeleteNodeShell -> AdmissionOp("DELETE")
    is WriteAction.Scale -> AdmissionOp("UPDATE", "scale")
    // Written to the object's status.
    is WriteAction.RenewCertificate, is WriteAction.DatabasePromote -> AdmissionOp("UPDATE", "status")
    is WriteAction.Restart,
    is WriteAction.Rollback,
    is WriteAction.RolloutPause,
    is WriteAction.CronSuspend,
    is WriteAction.Cordon,
    is WriteAction.Edit,
    is WriteAction.EditYaml,
    is WriteAction.ArgoRefresh,
    is WriteAction.ArgoSync,
    is WriteAction.ArgoTerminate,
    is WriteAction.FluxReconcile,
    is WriteAction.FluxSuspend,
    is WriteAction.CrossplanePause,
    is WriteAction.VeleroPause,
    is WriteAction.KopiurSuspend,
    is WriteAction.DatabaseRestart -> AdmissionOp("UPDATE")
    else -> null
  }
}

/**
 * Whether [action] makes new pods of its workload for certain: a restart, a scale up, a rollback,
 * a rollout or a CronJob resumed, a CronJob run now, an image, a variable or a resource changed,
 * or a YAML edit that raises the replicas or changes the pod template.
 */
internal fun makesPods(action: WriteAction): Boolean =
  when (action) {
    is WriteAction.Restart, is WriteAction.Rollback, is WriteAction.RunCronJob -> true
    is WriteAction.CronSuspend -> !action.suspend
    is WriteAction.Scale -> action.to > action.from
    is WriteAction.RolloutPause -> !action.pause
    is WriteAction.Edit -> action.edit is ObjectEdit.Image || action.edit is ObjectEdit.Env || action.edit is ObjectEdit.Resources
    is WriteAction.EditYaml -> {
      val spec = { o: JsonObject -> o["spec"] as? JsonObject }
      val replicas = { o: JsonObject -> ((spec(o)?.get("replicas") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()) ?: 1 }
      spec(action.edited)?.get("template") != null && (spec(action.edited)?.get("template") != spec(action.base)?.get("template") || replicas(action.edited) > replicas(action.base))
    }
    else -> false
  }

/**
 * "Through admission" on a write sheet: the webhooks and policies of [view] that catch [action],
 * by the request its dry run gave ([request]) or, with none, by what the action is. While none
 * is down, they are only named, on one quiet line. Those whose webhook is down are a row
 * each in a block, red when the write fails for it, amber when it goes through unchecked, the
 * others named under them. When the action makes new pods, the checks down that turn them away
 * follow. Nothing when no check catches it.
 */
@Composable
internal fun AdmissionThroughBlock(view: AdmissionView?, action: WriteAction, request: Sent?) {
  val target = view?.target ?: return
  val op = if (request != null) Admission.opOf(request.method, request.path, target) else opBefore(action, target)
  val through = view.through(op, makesPods(action)) ?: return
  val names = listOfNotNull(
    through.answering.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.write_adm_answering, it.joinToString { r -> r.match.check.name }) },
    through.unsure.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.write_adm_unsure, it.joinToString { r -> r.match.check.name }) },
  )
  if (through.down.isEmpty() && through.pods.isEmpty()) {
    Text(stringResource(R.string.write_adm_quiet, through.rows.joinToString { it.match.check.name }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    return
  }
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.write_adm_title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      through.down.forEach { ThroughRow(it) }
      names.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      if (through.pods.isNotEmpty()) {
        Text(stringResource(R.string.write_adm_pods), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        through.pods.forEach { ThroughRow(it) }
      }
    }
  }
}

/** A check down: its name, then what it is and what becomes of the writes it catches, in the colors of its row on the Admission tab. */
@Composable
private fun ThroughRow(r: AdmissionRow) {
  val blocks = r.state == AdmissionState.BLOCKS
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(if (blocks) Health.FAIL else Health.WARN, Modifier.padding(top = 4.dp), size = 10.dp)
    Column {
      Selectable { Text(r.match.check.name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      val words = listOfNotNull(AdmissionPages.kindWord(r.match.check.kind), AdmissionPages.how(r.match.check, r.state), AdmissionPages.doubt(r.match)).joined(" · ")
      Text(words.text(), style = MaterialTheme.typography.bodySmall, color = if (blocks) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
  }
}
