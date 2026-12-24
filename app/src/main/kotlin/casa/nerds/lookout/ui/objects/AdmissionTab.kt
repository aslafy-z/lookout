package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.kube.AdmissionRow
import casa.nerds.lookout.kube.AdmissionState
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.PageTabItem
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Mono

/** The Admission tab of a page (an object's, a machine's): how it reads in the row, and what it shows. */
class AdmissionTab(val item: PageTabItem, val content: @Composable () -> Unit)

/**
 * The Admission tab of [view], the last of its page's row: "Admission N", behind a glyph while
 * webhooks that apply for certain have no ready endpoint, so they are told without opening the
 * tab: red when one of them fails closed (writes it catches fail), amber when they all fail open
 * (writes go through unchecked). Null when no check applies: the page has no such tab.
 */
@Composable
internal fun admissionTab(view: AdmissionView?, navigate: (NavKey) -> Unit): AdmissionTab? {
  if (view == null || !view.shows) return null
  val label = stringResource(R.string.adm_tab, view.count)
  val down = view.down.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.adm_down, it, it) }
  val item = PageTabItem(label, alert = down?.let { if (view.blocking) Health.FAIL else Health.WARN }, said = down?.let { "$label, $it" })
  return AdmissionTab(item) { AdmissionChecks(view, navigate) }
}

/** Every check of an object, those that stop writes first, each opening its configuration or policy. */
@Composable
private fun AdmissionChecks(view: AdmissionView, navigate: (NavKey) -> Unit) {
  LazyColumn(contentPadding = PaddingValues(16.dp)) {
    item(key = "line") { Text(stringResource(R.string.adm_tab_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp)) }
    rowList("admission-rows", view.rows) { r -> AdmissionRowView(r, navigate) }
    // What its own writes go through without: the webhooks down that turn its new pods away.
    if (view.pods.isNotEmpty()) {
      item(key = "pods-line") { Text(stringResource(if (view.target?.resource == "cronjobs") R.string.adm_pods_line_cron else R.string.adm_pods_line), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) }
      rowList("admission-pods", view.pods) { r -> AdmissionRowView(r, navigate) }
    }
    if (view.unread.isNotEmpty()) item(key = "unread") { EmptyNote(stringResource(R.string.adm_unread)) }
  }
}

/**
 * One admission check: its name, what it is and the writes it catches, how it stands (its Service
 * down, or what it does if it goes down) and why it only may apply. Its glyph tells its Service:
 * red when it fails closed with no ready endpoint, amber when it is skipped for that, a ring when
 * it could not be told.
 */
@Composable
private fun AdmissionRowView(r: AdmissionRow, navigate: (NavKey) -> Unit) {
  val c = r.match.check
  val health =
    when (r.state) {
      AdmissionState.ANSWERS -> Health.OK
      AdmissionState.BLOCKS -> Health.FAIL
      AdmissionState.SKIPPED -> Health.WARN
      AdmissionState.UNKNOWN, AdmissionState.EXTERNAL -> Health.PENDING
    }
  val target = AdmissionPages.refOf(c).let { ObjectKey(it.kind, it.namespace, it.name, it.group) }
  ListRow(onClick = { navigate(target) }, modifier = Modifier.bleed(), edge = BLEED, verticalAlignment = Alignment.Top, leading = { RowGlyph(health) }) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(c.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      OpensChevron()
    }
    Text(AdmissionPages.what(r.match).text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    AdmissionPages.how(c, r.state)?.let { how ->
      val color =
        when (r.state) {
          AdmissionState.BLOCKS -> MaterialTheme.colorScheme.error
          AdmissionState.SKIPPED -> MaterialTheme.colorScheme.onSurface
          else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
      Text(how.text(), style = MaterialTheme.typography.bodySmall, color = color)
    }
    AdmissionPages.doubt(r.match)?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
