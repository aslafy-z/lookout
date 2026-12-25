package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.ui.theme.LookoutColors
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Corners

/**
 * Back arrow, title and one line under it: the header of every pushed screen. A title that names
 * what the page is about (an object, a machine, an alert) is data, [titleIsData], and so is a
 * subtitle read from the cluster, [subtitleIsData]; a screen's own name is neither. [secondary],
 * data too, is a line between them: the name the title stands for, when it is another. [health]
 * is the state of what the page is about, beside its name.
 */
@Composable
fun ScreenHeader(title: String, subtitle: String?, onBack: () -> Unit, titleIsData: Boolean = false, subtitleIsData: Boolean = false, secondary: String? = null, health: PageHealth? = null, trailing: @Composable () -> Unit = {}) {
  // A large font leaves one line a dozen letters.
  val lines = if (LocalDensity.current.fontScale >= STACKED_FONT) 2 else 1
  val cutName = if (lines > 1) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis
  // The bottom gap keeps a scrolled list from touching the subtitle.
  Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    PageBack(onBack)
    Column(Modifier.weight(1f)) {
      TitleWithHealth(health) { Selectable(enabled = titleIsData) { Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = lines, softWrap = lines > 1, overflow = cutName, modifier = Modifier.semantics { heading() }) } }
      if (secondary != null) {
        Selectable { Text(secondary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, softWrap = lines > 1, overflow = cutName) }
      }
      if (subtitle != null) {
        Selectable(enabled = subtitleIsData) { Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, softWrap = lines > 1, overflow = TextOverflow.Ellipsis) }
      }
    }
    trailing()
    DockActions()
  }
}

/** The [title] of a page and, when its state is not as expected, the glyph of its [health] right after it: a long name is cut before the glyph. */
@Composable
fun TitleWithHealth(health: PageHealth?, title: @Composable () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.weight(1f, fill = false)) { title() }
    if (health != null) HealthGlyph(health.health, size = 16.dp)
  }
}

/**
 * The arrow of a page. A page in the dock has none (Close is at its other end), nor has the page
 * a list shows beside it before anything was opened; a dock that took the window goes back under
 * the panes.
 */
@Composable
fun PageBack(onBack: () -> Unit) {
  val dock = LocalDock.current
  when {
    dock?.expanded == true -> IconButton(onClick = dock.onRestore) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.dock_restore)) }
    dock != null || LocalPane.current.atRest -> Spacer(Modifier.width(12.dp))
    else -> IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
  }
}

/**
 * A page of flat rows or of one column on a large screen: a line as long as a reader takes in,
 * from the start of the pane, not a label at one edge and its value at the other. Nothing on a phone.
 */
@Composable
fun Modifier.readableWidth(): Modifier = if (LocalPane.current.large) widthIn(max = READABLE_WIDTH) else this

/** The widest a page of rows gets: 640 dp of content and its gutters. */
private val READABLE_WIDTH = 672.dp

/** The controls of the dock at the end of the header of the page in it: the whole window, the strip, Close. Nothing on any other page. */
@Composable
fun DockActions() {
  val dock = LocalDock.current ?: return
  if (!dock.expanded) {
    IconButton(onClick = dock.onExpand) { Icon(painterResource(R.drawable.ic_expand), contentDescription = stringResource(R.string.dock_expand)) }
    IconButton(onClick = dock.onStrip) { Icon(painterResource(R.drawable.ic_dock_down), contentDescription = stringResource(R.string.dock_collapse)) }
  }
  IconButton(onClick = dock.onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.dock_close)) }
}

/**
 * The edge a list scrolls under: a hairline between a page's header and its [list], drawn once
 * the list has left its top, so rows cut there read as scrolled away. It keeps its room either way.
 */
@Composable
fun ScrollEdge(list: LazyListState) {
  val scrolled by remember(list) { derivedStateOf { list.canScrollBackward } }
  HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (scrolled) 1f else 0f))
}

/** A rounded label with a health shape, such as "Synced" or "Degraded"; without [health], a gray one for a setting ("auto-sync"). */
@Composable
fun StatusPill(text: String, health: Health?) {
  val (bg, fg) = pillColors(health, MaterialTheme.colorScheme, LookoutTheme.colors)
  // The glyph grows with the font, as its words do (HealthGlyph scales it): it alone tells the state.
  val glyph = 10.dp
  Surface(shape = Corners.pill, color = bg) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      if (health != null) HealthGlyph(health, Modifier.padding(end = 8.dp), size = glyph, describe = false)
      // One line: a pill is a word or two, never broken mid-word.
      Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1, softWrap = false)
    }
  }
}

/**
 * The fill and the label color of a [StatusPill]. Every pill is gray and its glyph alone tells
 * its state, so a red one never reads quieter than an amber one beside it: a broken one under
 * the first text color, one that needs a look under the second, as a healthy one.
 */
internal fun pillColors(health: Health?, scheme: ColorScheme, colors: LookoutColors): Pair<Color, Color> =
  when (health) {
    Health.OK, Health.WARN, null -> scheme.surfaceContainerHigh to scheme.onSurfaceVariant
    Health.FAIL -> scheme.surfaceContainerHigh to scheme.onSurface
    Health.PENDING -> scheme.surfaceContainerHigh to colors.textTertiary
  }

/** Health of an Argo CD sync or health status, or of a Ceph health string. */
fun healthOf(status: String?): Health =
  when (status) {
    "Healthy", "Synced", "HEALTH_OK", "Ready", "Succeeded" -> Health.OK
    "Degraded", "Missing", "HEALTH_ERR", "Failure", "Failed", "Error" -> Health.FAIL
    "OutOfSync", "Progressing", "Suspended", "HEALTH_WARN", "Running" -> Health.WARN
    else -> Health.PENDING
  }
