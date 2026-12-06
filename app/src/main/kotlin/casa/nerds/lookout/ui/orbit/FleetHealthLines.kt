package casa.nerds.lookout.ui.orbit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.talos.FindingLevel
import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.time.Instant

/**
 * What the fleet's health rules found, one line per finding: a warning with its glyph and its
 * color, a note (a skew within support, an upgrade staged or under way) in the quiet color.
 * [selectable] is for lines that stand on the page; on a row that a tap opens they are not, and
 * the machine's own page has what they say to copy.
 */
@Composable
fun FindingLines(findings: List<FleetFinding>, modifier: Modifier = Modifier, selectable: Boolean = false) {
  if (findings.isEmpty()) return
  val now = Instant.now()
  Selectable(modifier, enabled = selectable) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      findings.forEach { finding ->
        val warn = finding.level == FindingLevel.WARN
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          if (warn) HealthGlyph(Health.WARN, Modifier.padding(top = 3.dp), size = 10.dp) else Spacer(Modifier.width(10.dp))
          Text(
            finding.line(now).text(),
            style = MaterialTheme.typography.bodySmall,
            color = if (warn) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}
