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
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * The write [action] makes on [target], the page's object, before a dry run has given its
 * request: a delete, a scale, else an update. Null for an action that writes another object (a
 * run that creates a Job, a backup, a copy, an eviction), which the page's checks do not tell.
 */
internal fun opBefore(action: WriteAction, target: AdmissionTarget): AdmissionOp? =
  when {
    action.name != target.name || action.namespace != target.namespace.orEmpty() -> null
    action is WriteAction.Create || action is WriteAction.RunCronJob || action is WriteAction.Evict -> null
    action is WriteAction.Delete -> AdmissionOp("DELETE")
    action is WriteAction.Scale -> AdmissionOp("UPDATE", "scale")
    else -> AdmissionOp("UPDATE")
  }

/** Whether [action] makes new pods of its workload for certain: a restart, a scale up, a rollback, a rollout resumed. */
internal fun makesPods(action: WriteAction): Boolean =
  when (action) {
    is WriteAction.Restart, is WriteAction.Rollback -> true
    is WriteAction.Scale -> action.to > action.from
    is WriteAction.RolloutPause -> !action.pause
    else -> false
  }

/**
 * "Through admission" on a write sheet: the webhooks and policies of [view] that catch [action],
 * by the request its dry run gave ([request]) or else by what the action is. Those whose webhook
 * is down are a row each, red when the write fails for it, amber when it goes through unchecked;
 * the others are named on one line. When the action makes new pods, the checks down that turn
 * them away follow. Nothing when no check catches it.
 */
@Composable
internal fun AdmissionThroughBlock(view: AdmissionView?, action: WriteAction, request: Sent?) {
  val target = view?.target ?: return
  val op = request?.let { Admission.opOf(it.method, it.path, target) } ?: opBefore(action, target)
  val through = view.through(op, makesPods(action)) ?: return
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.write_adm_title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      through.down.forEach { ThroughRow(it) }
      if (through.others.isNotEmpty()) {
        val names = through.others.joinToString { it.match.check.name }
        Text(stringResource(if (through.down.isEmpty()) R.string.write_adm_answering else R.string.write_adm_also, names), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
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
