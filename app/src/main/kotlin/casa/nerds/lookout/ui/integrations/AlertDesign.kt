package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.integrations.AlertGroups
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.noticeColors
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * Design study AL1 (alert colors by severity), on a design branch only: which option draws the
 * alerts, picked with the `design_alerts` extra. "0" is main as it is; "1" colors every summary
 * by the worst severity; "2" colors a summary only for an alert that pages; "3" is "2" with the
 * alerts told on the thing they name.
 */
object AlertDesign {
  @Volatile var option: String = "0"

  /** The demo's alerts on an ordinary day: its warnings only (the `design_alerts_day` extra, "warnings"). */
  @Volatile var warningsOnly: Boolean = false

  fun demoAlerts(path: String, answer: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement {
    if (!warningsOnly || path != "/api/v2/alerts" || answer !is kotlinx.serialization.json.JsonArray) return answer
    return kotlinx.serialization.json.JsonArray(answer.filter { a -> (a as? kotlinx.serialization.json.JsonObject)?.get("labels")?.let { it as? kotlinx.serialization.json.JsonObject }?.get("severity")?.toString()?.trim('"') == "warning" })
  }

  val main: Boolean
    get() = option == "0"

  /** Option 3: warnings told on the Now item of their object, a paging alert as a strip on its page. */
  val onTheThing: Boolean
    get() = option == "3"

  /** Whether a summary (a tile, a chip, the widget) shows the amber of a warning. */
  val summaryWarns: Boolean
    get() = option == "0" || option == "1"
}

/** Critical, page and error page a person; warning asks for a look; info, none and any other inform. */
fun pages(severity: String?): Boolean = AlertGroups.rank(severity ?: AlertGroups.NO_SEVERITY) <= 1

fun warns(severity: String?): Boolean = AlertGroups.rank(severity ?: AlertGroups.NO_SEVERITY) == 2

/**
 * The glyph a summary of [alerts] carries, the firing ones that count: red when one pages, amber
 * for a warning where the option shows it, none otherwise.
 */
fun summaryHealth(alerts: List<AmAlert>): Health? {
  val counted = alerts.filter { it.counted }
  return summaryHealth(counted.count { pages(it.severity) }, counted.count { warns(it.severity) })
}

fun summaryHealth(paging: Int, warning: Int): Health? =
  when {
    AlertDesign.main -> null
    paging > 0 -> Health.FAIL
    warning > 0 && AlertDesign.summaryWarns -> Health.WARN
    else -> null
  }

/** A pill of the surface gray under the first text color, its [health] glyph alone in color. */
@Composable
fun GlyphPill(text: String, health: Health?) {
  Surface(shape = Corners.pill, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      if (health != null) HealthGlyph(health, Modifier.padding(end = 8.dp), size = 10.dp, describe = false)
      Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
  }
}

/** The alerts chip of an object's page: how many count, with the glyph of the worst where the option shows one. */
@Composable
fun AlertsChip(alerts: List<AmAlert>, onClick: () -> Unit) {
  val counted = alerts.filter { it.counted }
  val paging = counted.count { pages(it.severity) }
  // Option 3: the strip above tells the paging alerts; the chip only leads to the list.
  if (AlertDesign.onTheThing && paging > 0 && paging == counted.size) return
  val health = summaryHealth(counted).takeUnless { AlertDesign.onTheThing && paging > 0 }
  Surface(onClick = onClick, shape = Corners.inset, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = MaterialTheme.colorScheme.surface, modifier = Modifier.heightIn(min = 40.dp)) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      if (health != null) HealthGlyph(health, size = 10.dp)
      Text(stringResource(R.string.link_alerts), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text("${counted.size}", fontFamily = Mono, style = MaterialTheme.typography.labelMedium)
    }
  }
}

/**
 * Option 3: the paging alerts about an object, as a strip at the top of its page in the wash of a
 * critical notice: the alert's name, its summary, and a tap opens it.
 */
@Composable
fun PagingStrip(alerts: List<AmAlert>, onOpen: (AmAlert) -> Unit) {
  val paging = alerts.filter { it.counted && pages(it.severity) }
  val first = paging.firstOrNull() ?: return
  val colors = noticeColors(Tone.CRITICAL)
  Surface(shape = Corners.card, color = colors.wash, border = BorderStroke(1.dp, colors.edge), modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.clickable { onOpen(first) }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      HealthGlyph(Health.FAIL, size = 14.dp)
      Column(Modifier.weight(1f)) {
        val names = paging.map { it.name }.distinct()
        Text(pluralStringResource(R.plurals.now_alerts_on_item, names.size, names.joinToString()), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        first.summary?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
      }
    }
  }
}
