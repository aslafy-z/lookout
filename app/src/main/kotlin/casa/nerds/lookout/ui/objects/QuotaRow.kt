package casa.nerds.lookout.ui.objects

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.QuotaShare
import casa.nerds.lookout.kube.QuotaUse
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.STACKED_FONT
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.ui.components.breakable
import casa.nerds.lookout.ui.logs.CopiesWithoutBreaks
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/**
 * What a namespace uses of one resource a quota caps: its name, what is used of what (under the
 * name at a large font), and a gray bar that turns amber from [USAGE_WARN] and red where the row
 * says with a red glyph that the API server is about to refuse more ([QuotaUse.full]). With
 * several quotas in the namespace ([named]), the one it comes from closes the row. [fullWords]
 * say what a full one refuses. When the workloads that take the most of it are known, a tap
 * unfolds them, and each opens its page.
 */
@Composable
internal fun QuotaRow(q: QuotaUse, named: Boolean, @StringRes fullWords: Int = R.string.quota_full, navigate: (NavKey) -> Unit = {}) {
  var open by rememberSaveable(q.quota, q.resource) { mutableStateOf(false) }
  val folds = q.shares.isNotEmpty()
  Column(Modifier.fillMaxWidth()) {
    ListRow(onClick = if (folds) ({ open = !open }) else null, modifier = Modifier.bleed(), edge = BLEED) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CopiesWithoutBreaks {
          // A row that unfolds keeps its taps.
          Selectable(enabled = !folds) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              // At a large font, beside its use, the name would be cut in the middle of a word.
              if (LocalDensity.current.fontScale >= STACKED_FONT) {
                Column(Modifier.weight(1f)) {
                  CappedResource(q)
                  UsedOfCap(q)
                }
              } else {
                CappedResource(q, Modifier.weight(1f))
                UsedOfCap(q)
              }
              if (folds) FoldChevron(open)
            }
          }
        }
        q.fraction?.let { f -> ProgressBar({ f }, warnFrom = USAGE_WARN, failing = q.full) }
        if (q.full) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HealthGlyph(Health.FAIL, size = 10.dp)
            Text(stringResource(fullWords), style = MaterialTheme.typography.bodySmall)
          }
        }
        if (named) Text(stringResource(R.string.quota_from, q.quota), style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
      }
    }
    if (open) q.shares.forEach { ShareRow(it, navigate) }
  }
}

/** A workload that takes part of a quota: what it takes, over how many pods; a tap opens it. */
@Composable
private fun ShareRow(s: QuotaShare, navigate: (NavKey) -> Unit) {
  val w = s.workload
  ListRow(onClick = { navigate(ObjectKey(w.kind, w.namespace, w.name)) }, modifier = Modifier.bleed(), edge = BLEED) {
    NameLine(w.name) { OpensChevron() }
    Text(
      listOfNotNull(s.amount, s.pods?.let { pluralStringResource(R.plurals.fleet_pods, it, it) }, w.kind).joinToString(" · "),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun CappedResource(q: QuotaUse, modifier: Modifier = Modifier) {
  Text(breakable(q.resource), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = modifier)
}

@Composable
private fun UsedOfCap(q: QuotaUse) {
  Text(stringResource(R.string.machine_used_of, q.used, q.hard), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
