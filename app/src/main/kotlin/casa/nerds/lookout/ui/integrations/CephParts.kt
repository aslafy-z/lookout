package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.ui.components.GlyphRoom
import androidx.compose.runtime.remember
import casa.nerds.lookout.data.Priority
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.integrations.CephPgs
import casa.nerds.lookout.integrations.CephReads
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.PgThreat
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.integrations.StoreCircuit
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.KindColumn
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.rememberMetricsStore
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.machines.loaded
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/** The metrics [store] in use, and what it last answered about Ceph. Without a store nothing is asked. */
internal class CephSeries(val store: Integration?, val state: Loaded<List<Series>>, val retry: () -> Unit = {})

/**
 * The Ceph series of the metrics store in use, as one read the Ceph screens share. It goes
 * through the store's [StoreCircuit], like the charts: a store found down is not asked again
 * for a while.
 */
@Composable
internal fun rememberCephSeries(): CephSeries {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val store = rememberMetricsStore() ?: return CephSeries(null, Loaded())
  val key = StoreCircuit.key(store)
  val read = rememberRead("ceph-metrics|$key") { app.integrations.metricsCircuit.call(key) { CephReads.series(kube(), store) } }
  // Asked again now, past the store's circuit, as a metrics panel's Retry does.
  val retry = remember(read) { { app.integrations.metricsCircuit.retry(); read?.refresh(Priority.USER); Unit } }
  return CephSeries(store, loaded(read), retry)
}

/** The name of a section, with what it counts at the end of the line. */
@Composable
internal fun CephSection(title: String, count: String? = null, warn: Boolean = false) {
  SectionTitle(title, trailing = count?.let { { Selectable { Text(it, style = MaterialTheme.typography.bodySmall, color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) } } })
}

/**
 * A row of a flat list: a [name] the cluster gave, a [note] next to it, a line of [detail]
 * under it ([bad] when it says what is wrong; with a [state], only that word starts the line in
 * the failing color, the rest in the second), a glyph for [health] and a [pill] only when
 * something is wrong. A list of objects of several kinds gives each its [kind], in the kind
 * column in place of the glyph. With [onClick] it opens something and shows a chevron; without,
 * it is data to read and select.
 */
@Composable
internal fun CephRow(name: String, note: String? = null, detail: String? = null, bad: Boolean = false, state: String? = null, health: Health? = null, pill: Pair<String, Health>? = null, kind: String? = null, onClick: (() -> Unit)? = null) {
  val content =
    @Composable {
      Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
          kind != null -> KindColumn(kind)
          health != null -> HealthGlyph(health)
          else -> GlyphRoom()
        }
        Column(Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
          }
          if (state != null) {
            val error = MaterialTheme.colorScheme.error
            val line = buildAnnotatedString {
              if (bad) withStyle(SpanStyle(color = error)) { append(state) } else append(state)
              if (detail != null) append(" · ", detail)
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
          } else if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (pill != null) StatusPill(pill.first, pill.second)
        if (onClick != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
      }
    }
  if (onClick != null) Surface(onClick = onClick, shape = Corners.inset, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) { content() } else Selectable { content() }
}

/** How many placement groups there are and serve, then one line per state that is not the good one, the worst first. */
@Composable
internal fun PgLines(pgs: CephPgs) {
  Column {
    Selectable {
      Text(
        if (pgs.states.isEmpty() && pgs.active == pgs.total && pgs.clean == pgs.total) pluralStringResource(R.plurals.ceph_pgs_fine, pgs.total, pgs.total)
        else stringResource(R.string.ceph_pgs_summary, pgs.total, pgs.active, pgs.clean),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
      )
    }
    FlatRows(pgs.states) { s ->
      Selectable {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          HealthGlyph(
            when (s.threat) {
              PgThreat.DATA -> Health.FAIL
              PgThreat.MARGIN -> Health.WARN
              PgThreat.WORK -> Health.PENDING
            }
          )
          Text(s.state, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
          Text(s.count.toString(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
        }
      }
    }
  }
}
