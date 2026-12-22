package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoProblem
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant

/**
 * What Argo CD says is wrong with an app, a row each: what it is, for how long, and the cause.
 * A tap opens where a problem leads ([ways], by type), or else unfolds its type and its whole
 * message, with Copy.
 */
@Composable
internal fun ArgoProblems(problems: List<ArgoProblem>, now: Instant, ways: Map<String, () -> Unit>) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column {
      problems.forEachIndexed { i, p ->
        if (i > 0) Hairline(Modifier.padding(horizontal = 12.dp))
        ProblemRow(p, now, "$i-${p.type}", ways[p.type])
      }
    }
  }
}

@Composable
private fun ProblemRow(p: ArgoProblem, now: Instant, key: String, way: (() -> Unit)?) {
  var open by rememberSaveable("argo-problem-$key") { mutableStateOf(false) }
  val message = p.message.takeIf { way == null }
  val tap = way ?: message?.let { { open = !open } }
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().then(if (tap != null) Modifier.clickable(onClick = tap) else Modifier).heightIn(min = 56.dp).padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      HealthGlyph(if (p.error) Health.FAIL else Health.WARN, Modifier.align(Alignment.Top).padding(top = 4.dp))
      Column(Modifier.weight(1f).align(Alignment.Top), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(p.title?.text() ?: p.type, style = MaterialTheme.typography.bodyMedium, fontFamily = if (p.title == null) Mono else null, modifier = Modifier.weight(1f))
          p.since?.let { Text(ObjectFacts.age(Duration.between(it, now).coerceAtLeast(Duration.ZERO)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (!open) p.line?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = CAUSE_LINES, overflow = TextOverflow.Ellipsis) }
      }
      if (way != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
      else if (message != null) FoldChevron(open)
    }
    // The whole width of the card: the message is long.
    if (open && message != null) {
      Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
        Selectable(Modifier.weight(1f)) {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (p.title != null) Text(p.type, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        CopyButton(stringResource(R.string.argo_condition_copy)) { message }
      }
    }
  }
}

private const val CAUSE_LINES = 5
