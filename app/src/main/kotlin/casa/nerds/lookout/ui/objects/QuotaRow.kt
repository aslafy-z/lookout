package casa.nerds.lookout.ui.objects

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.QuotaUse
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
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
 * say what a full one refuses.
 */
@Composable
internal fun QuotaRow(q: QuotaUse, named: Boolean, @StringRes fullWords: Int = R.string.quota_full, navigate: (NavKey) -> Unit = {}) {
  Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    CopiesWithoutBreaks {
      Selectable {
        // At a large font, beside its use, the name would be cut in the middle of a word.
        if (LocalDensity.current.fontScale >= STACKED_FONT) {
          Column {
            CappedResource(q)
            UsedOfCap(q)
          }
        } else {
          Row(verticalAlignment = Alignment.CenterVertically) {
            CappedResource(q, Modifier.weight(1f))
            UsedOfCap(q)
          }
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

@Composable
private fun CappedResource(q: QuotaUse, modifier: Modifier = Modifier) {
  Text(breakable(q.resource), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = modifier)
}

@Composable
private fun UsedOfCap(q: QuotaUse) {
  Text(stringResource(R.string.machine_used_of, q.used, q.hard), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
