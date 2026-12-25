package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.ui.components.GlyphRoom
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.talos.FindingLevel
import casa.nerds.lookout.talos.FleetFinding
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import java.time.Instant

/**
 * What the fleet's health rules found, one line per finding: a warning with its glyph, in the
 * first text color, a note (a skew within support, an upgrade staged or under way) in the second.
 * [selectable] is for lines that stand on the page; on a row that a tap opens they are not, and
 * the machine's own page has what they say to copy. The page names the unhealthy [services] in a
 * line before them; a row has a chip for each.
 */
@Composable
fun FindingLines(findings: List<FleetFinding>, modifier: Modifier = Modifier, selectable: Boolean = false, services: List<String> = emptyList()) {
  if (findings.isEmpty() && services.isEmpty()) return
  val now = Instant.now()
  Selectable(modifier, enabled = selectable) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      if (services.isNotEmpty()) FindingLine(stringResource(R.string.fleet_services_unhealthy, services.joinToString(", ")), warn = true)
      findings.forEach { FindingLine(it.line(now).text(), warn = it.level == FindingLevel.WARN) }
    }
  }
}

@Composable
internal fun FindingLine(text: String, warn: Boolean) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (warn) HealthGlyph(Health.WARN, Modifier.padding(top = 2.dp)) else GlyphRoom()
    Text(
      text,
      style = MaterialTheme.typography.bodySmall,
      color = if (warn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
