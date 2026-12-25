package casa.nerds.lookout.ui.objects

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.RollbackTarget
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.RolloutPhase
import casa.nerds.lookout.kube.RolloutSide
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Caution
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

/**
 * The rollout of a workload, one block at the top of its Overview while there is one to tell:
 * where it stands and how far it is, the new pods against the old ones, what holds it, and what
 * the workload's conditions say when it does not go as expected: as a notice when it failed.
 */
@Composable
internal fun RolloutSection(rollout: Rollout, navigate: (NavKey) -> Unit) {
  val (title, health) =
    when (rollout.told) {
      RolloutPhase.RUNNING -> R.string.rollout_running to Health.PENDING
      RolloutPhase.PAUSED -> R.string.rollout_paused to Health.WARN
      RolloutPhase.FAILED -> R.string.rollout_failed to Health.FAIL
      RolloutPhase.COMPLETE -> R.string.rollout_complete to Health.OK
    }
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // A failure the notice below tells keeps no glyph here: it is told once.
        if (rollout.failure == null) HealthGlyph(health)
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        rollout.summary?.let { Text(it.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      val fraction = rollout.fraction
      if (fraction == null) ProgressBar(null, Modifier.padding(horizontal = 12.dp))
      else {
        // The bar fills as pods come up: what moves is what changed.
        val shown by animateFloatAsState(fraction, label = "rollout")
        ProgressBar({ shown }, Modifier.padding(horizontal = 12.dp))
      }
      if (rollout.sides.isNotEmpty()) Column { rollout.sides.forEach { SideRow(it, navigate) } }
      rollout.notes.forEach { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp)) }
      rollout.care?.let { Box(Modifier.padding(horizontal = 12.dp)) { Caution(it) } }
      // A failure in the conditions' words is a notice in the block; what a rollout under way says stays gray.
      val failure = rollout.failure
      if (failure != null) NoticeView(failure, Modifier.padding(horizontal = 12.dp))
      else rollout.said?.let { said ->
        Selectable(Modifier.padding(horizontal = 12.dp)) { Text(said.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
    }
  }
}

/**
 * The revisions [action] can go back to, newest first, each with its age, its images, what differs
 * from now and the cause its change was given, and the one it goes to marked: a tap on another has
 * [onPick] take it, while [enabled].
 */
@Composable
internal fun RollbackHistory(action: WriteAction.Rollback, enabled: Boolean = true, onPick: (RollbackTarget) -> Unit) {
  val now = Instant.now()
  Column {
    Text(stringResource(R.string.write_rollback_pick), style = MaterialTheme.typography.labelLarge)
    action.history.ifEmpty { listOf(RollbackTarget(action.holder, action.revision, action.images)) }.forEach { target ->
      val picked = target.revision == action.revision
      Row(
        Modifier.fillMaxWidth().clip(Corners.inset).selectable(selected = picked, enabled = enabled, role = Role.RadioButton) { onPick(target) }.heightIn(min = 56.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        RadioButton(selected = picked, onClick = null, enabled = enabled)
        Column(Modifier.weight(1f)) {
          val created = target.created?.let { runCatching { Instant.parse(it) }.getOrNull() }
          Text(
            if (created != null) stringResource(R.string.write_rollback_revision_age, target.revision, agoPhrase(created, now)) else stringResource(R.string.write_rollback_revision, target.revision),
            style = MaterialTheme.typography.titleMedium,
          )
          Text(target.images.joinToString("\n").ifEmpty { stringResource(R.string.write_rollback_no_image) }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          target.changes?.let { Text(changesLine(it), style = MaterialTheme.typography.labelMedium) }
          target.cause?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
      }
    }
  }
}

/** What a revision changes, on a line: the first [CHANGES_SHOWN], and how many more. */
@Composable
private fun changesLine(changes: List<String>): String {
  if (changes.isEmpty()) return stringResource(R.string.write_rollback_same)
  val more = (changes.size - CHANGES_SHOWN).takeIf { it > 0 }?.let { stringResource(R.string.events_more, it) }
  return (changes.take(CHANGES_SHOWN) + listOfNotNull(more)).joinToString(" · ")
}

private const val CHANGES_SHOWN = 8

/** One side of a rollout on a line; one that is an object (a ReplicaSet) opens it. */
@Composable
private fun SideRow(side: RolloutSide, navigate: (NavKey) -> Unit) {
  val target = side.target?.let { ObjectKey(it.kind, it.namespace, it.name, it.group) }
  val row = if (target != null) Modifier.padding(horizontal = 4.dp).clip(Corners.inset).clickable { navigate(target) }.heightIn(min = 48.dp).padding(horizontal = 8.dp) else Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
  Row(row.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(side.label.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(64.dp))
    Selectable(Modifier.weight(1f), enabled = target == null) {
      Text(side.name.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    }
    side.detail?.let { Text(it.text(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
