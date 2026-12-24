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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.noticeColors
import casa.nerds.lookout.ui.components.breakableKind
import casa.nerds.lookout.ui.theme.Corners
import java.time.Duration
import java.time.Instant

/** What a count of [firing] alerts counts, on Now and its widget. It says how many are [critical]: the red of the count never tells it alone. */
fun alertsLabel(firing: Int, critical: Int): Txt =
  when (critical) {
    0 -> plural(R.plurals.now_tile_alerts, firing)
    firing -> plural(R.plurals.now_tile_alerts_all_critical, critical)
    else -> plural(R.plurals.now_tile_alerts_critical, critical, critical)
  }

/** How many of [alerts], those about an object, [CriticalAlerts] shows; the others are behind the chip. */
fun shownCritical(alerts: List<AmAlert>): Int = alerts.count { it.critical }.coerceAtMost(MOST)

/**
 * The critical alerts among [alerts], those about the object of a page, under its headline: a row
 * each, in the color of a critical notice, that opens the alert.
 */
@Composable
fun CriticalAlerts(alerts: List<AmAlert>, navigate: (NavKey) -> Unit) {
  val shown = alerts.filter { it.critical }.take(MOST)
  if (shown.isEmpty()) return
  val colors = noticeColors(Tone.CRITICAL)
  val now = Instant.now()
  Surface(shape = Corners.card, color = colors.container, contentColor = colors.content, modifier = Modifier.fillMaxWidth()) {
    Column {
      shown.forEachIndexed { i, alert ->
        if (i > 0) Hairline(Modifier.padding(horizontal = 12.dp))
        Row(Modifier.fillMaxWidth().clickable { navigate(AlertKey(alert.fingerprint)) }.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          HealthGlyph(Health.FAIL)
          Column(Modifier.weight(1f)) {
            Text(breakableKind(alert.name), style = MaterialTheme.typography.titleSmall)
            val since = alert.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { ObjectFacts.age(Duration.between(it, now).coerceAtLeast(Duration.ZERO)) }
            val critical = if (since == null) stringResource(R.string.alert_critical) else stringResource(R.string.alert_critical_for, since)
            Text(listOfNotNull(critical, alert.summary?.trim()?.ifEmpty { null }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
          Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = colors.secondary, modifier = Modifier.size(20.dp))
        }
      }
    }
  }
}

/** More rows than this about one object would push its page away. */
private const val MOST = 3
