package casa.nerds.lookout.ui.components

import android.view.View
import android.view.Window
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.store.ClusterColor
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** A cluster as its marks name it: its name and the color the person gave it, if any. */
@Immutable
data class ClusterMark(val key: String, val name: String, val color: ClusterColor?)

/** The mark of [cluster], null for none. */
@Composable
fun markOf(cluster: StoredCluster?): ClusterMark? {
  cluster ?: return null
  val app = LocalContext.current.applicationContext as LookoutApplication
  val colors by app.clusters.colors.collectAsStateWithLifecycle()
  return ClusterMark(cluster.key, clusterName(cluster), colors[cluster.key])
}

/** The fill of [cluster]'s color, null when it has none: then nothing is marked. */
@Composable
fun fillOf(cluster: StoredCluster?): Color? = markOf(cluster)?.color?.let { LookoutTheme.colors.fill(it) }

/** The fill of the cluster in use, null when it has no color. */
@Composable
fun inUseFill(): Color? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  return fillOf(app.clusters.selected.collectAsStateWithLifecycle().value)
}

/** A cluster's color beside its name, where clusters are picked from and on a change sheet; a hollow ring for none. */
@Composable
fun ColorDot(color: ClusterColor?, modifier: Modifier = Modifier, size: Dp = 12.dp) {
  val dot = modifier.size(size)
  if (color == null) Box(dot.border(1.dp, MaterialTheme.colorScheme.outline, Corners.pill)) else Box(dot.background(LookoutTheme.colors.fill(color), Corners.pill))
}

/**
 * The cluster a change sheet acts on, named on it and in its unlock: [cluster] when the sheet is
 * given one, else the cluster in use when it opened. It is kept while the sheet is open, as the
 * sheet keeps the write it opened with: a switch meanwhile changes neither.
 */
@Composable
fun rememberSheetCluster(cluster: StoredCluster?): StoredCluster? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  return remember { cluster ?: app.clusters.selected.value }
}

/**
 * Under the title of a sheet that changes [cluster]: where the change goes, "On ● homelab", its
 * color first, and who it is made as when the cluster acts as another user ("as alice"). The
 * [namespace] of the object the title names comes before it: "shop on ● homelab".
 */
@Composable
fun OnCluster(cluster: StoredCluster?, modifier: Modifier = Modifier, namespace: String = "") {
  if (namespace.isEmpty()) return ClusterLine(cluster, R.string.write_on, modifier)
  FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Selectable { Text(namespace, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
    ClusterLine(cluster, R.string.write_on_after)
  }
}

@Composable
private fun ClusterLine(cluster: StoredCluster?, @StringRes on: Int, modifier: Modifier = Modifier) {
  val mark = markOf(cluster) ?: return
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(on), style = MaterialTheme.typography.titleMedium)
    mark.color?.let { ColorDot(it) }
    Selectable(Modifier.weight(1f, fill = false)) { Text(mark.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
    // Who the change is made as, when not the credentials themselves.
    actAsLabel(rememberActAs(cluster))?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
  }
}

/**
 * On a cluster's page, under Safety: its color, one of [ClusterColor] or none. The status bar
 * and the navigation edge take it while the cluster is in use.
 */
@Composable
fun ClusterColorRow(clusterKey: String) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val colors by app.clusters.colors.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(R.string.cluster_color), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.cluster_color_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ClusterColorChoice(colors[clusterKey]) { app.clusters.setColor(clusterKey, it) }
  }
}

/** None and every [ClusterColor], the [picked] one ringed in the first text color. */
@Composable
fun ClusterColorChoice(picked: ClusterColor?, onPick: (ClusterColor?) -> Unit) {
  FlowRow {
    (listOf<ClusterColor?>(null) + ClusterColor.entries).forEach { option ->
      val label = stringResource(option?.let(::colorName) ?: R.string.cluster_color_none)
      Box(
        Modifier.size(48.dp).semantics {
          contentDescription = label
          selected = option == picked
        }.clickable(role = Role.RadioButton) { onPick(option) },
        contentAlignment = Alignment.Center,
      ) {
        val ring = if (option == picked) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, Corners.pill).padding(4.dp) else Modifier.padding(4.dp)
        ColorDot(option, ring, size = 32.dp)
      }
    }
  }
}

/** The words of a [ClusterColor], for a screen reader and the choice. */
fun colorName(color: ClusterColor): Int =
  when (color) {
    ClusterColor.RED -> R.string.cluster_color_red
    ClusterColor.ORANGE -> R.string.cluster_color_orange
    ClusterColor.GREEN -> R.string.cluster_color_green
    ClusterColor.BLUE -> R.string.cluster_color_blue
    ClusterColor.VIOLET -> R.string.cluster_color_violet
    ClusterColor.MAGENTA -> R.string.cluster_color_magenta
  }

/** The thickness of the cluster's line on an edge: drawn in that edge's own room, so nothing moves. */
private val EDGE_LINE = 3.dp

/** Where [edgeLine] draws: the top of the navigation bar, the inner side of the rail, the foot of a window that covers them. */
enum class Edge {
  TOP,
  END,
  BOTTOM,
}

/** The cluster's [color] as a line on one [edge], over what is drawn there. */
fun Modifier.edgeLine(color: Color, edge: Edge): Modifier =
  drawWithContent {
    drawContent()
    val thick = EDGE_LINE.toPx()
    when (edge) {
      Edge.TOP -> drawRect(color, size = Size(size.width, thick))
      Edge.BOTTOM -> drawRect(color, topLeft = Offset(0f, size.height - thick), size = Size(size.width, thick))
      Edge.END -> drawRect(color, topLeft = Offset(if (layoutDirection == LayoutDirection.Ltr) size.width - thick else 0f, 0f), size = Size(thick, size.height))
    }
  }

/**
 * The room of the status bar of [window] in the cluster's [fill], with white icons on it; the
 * page's icons come back when it goes. Nothing where the window has no status bar. The
 * activity styles its bars again on a theme change and on a new configuration (a turn, a fold):
 * keyed on both, the white icons are set again after it.
 */
@Composable
fun StatusBarFill(fill: Color, window: Window?, view: View) {
  Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(fill))
  window ?: return
  val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
  val configuration = LocalConfiguration.current
  DisposableEffect(window, light, configuration) {
    WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
    onDispose { WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = light }
  }
}
