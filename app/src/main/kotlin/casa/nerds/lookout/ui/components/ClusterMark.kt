package casa.nerds.lookout.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Production
import casa.nerds.lookout.store.ClusterColor
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** The cluster in use as its marks name it: its name, the color the person gave it, whether it is production. */
@Immutable
data class ClusterMark(val key: String, val name: String, val color: ClusterColor?, val production: Boolean)

/** The cluster in use, null when there is none. Every change and unlock is for it. */
@Composable
fun inUseMark(): ClusterMark? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  return markOf(app.clusters.selected.collectAsStateWithLifecycle().value)
}

/** The fill of the color of the cluster in use, null when it has none: then nothing is marked. */
@Composable
fun inUseFill(): Color? = inUseMark()?.color?.let { LookoutTheme.colors.fill(it) }

/** A cluster's color beside its name, where clusters are picked from and on a write sheet. */
@Composable
fun ColorDot(color: ClusterColor, modifier: Modifier = Modifier, size: Dp = 12.dp) {
  Box(modifier.size(size).background(LookoutTheme.colors.fill(color), Corners.pill))
}

/** The mark of [cluster]: its name, its color, whether it is production; null for none. */
@Composable
fun markOf(cluster: StoredCluster?): ClusterMark? {
  cluster ?: return null
  val app = LocalContext.current.applicationContext as LookoutApplication
  val colors by app.clusters.colors.collectAsStateWithLifecycle()
  val production by app.clusters.production.collectAsStateWithLifecycle()
  return ClusterMark(cluster.key, clusterName(cluster), colors[cluster.key], cluster.key in production)
}

/**
 * Under the title of a sheet that changes a cluster: where the change goes, "On ● homelab", its
 * color first and the Production mark after it. The cluster is the one of [check], the one the
 * sheet acts on.
 */
@Composable
fun OnCluster(check: ProductionCheck, modifier: Modifier = Modifier) {
  val mark = check.mark ?: return
  Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.write_on), style = MaterialTheme.typography.titleMedium)
    mark.color?.let { ColorDot(it) }
    Selectable(Modifier.weight(1f, fill = false)) { Text(mark.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
    if (mark.production) StatusPill(stringResource(R.string.cluster_production), null)
  }
}

/** What a change to [cluster] waits for when it is production: its name, typed in [ProductionField]. */
class ProductionCheck(val cluster: StoredCluster?, val mark: ClusterMark?) {
  var typed by mutableStateOf("")

  /** Whether the sheet asks for the name: a production cluster. */
  val asked: Boolean
    get() = mark?.production == true

  val passes: Boolean
    get() = mark == null || Production.passes(mark.production, mark.name, typed)

  val name: String
    get() = mark?.name.orEmpty()
}

/**
 * The check of the sheet being composed, for [cluster], the one it acts on: by default the
 * cluster in use when the sheet opened, which a switch while it is open does not change. A new
 * check, its field empty, when the cluster's name or Production changes.
 */
@Composable
fun rememberProductionCheck(cluster: StoredCluster? = null): ProductionCheck {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val target = cluster ?: remember { app.clusters.selected.value }
  val mark = markOf(target)
  return remember(target, mark?.name, mark?.production) { ProductionCheck(target, mark) }
}

/** The field a change on a production cluster waits on, above the sheet's button; nothing on any other cluster. */
@Composable
fun ProductionField(check: ProductionCheck, enabled: Boolean = true) {
  if (!check.asked) return
  OutlinedTextField(
    value = check.typed,
    onValueChange = { check.typed = it },
    enabled = enabled,
    singleLine = true,
    label = { Text(stringResource(R.string.production_type_name, check.name)) },
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    modifier = Modifier.fillMaxWidth(),
  )
}

/**
 * On a cluster's page, under Safety: its color, one of [ClusterColor] or none. The status bar
 * and the navigation edge take it while the cluster is in use.
 */
@Composable
fun ClusterColorRow(clusterKey: String) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val colors by app.clusters.colors.collectAsStateWithLifecycle()
  val picked = colors[clusterKey]
  Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(R.string.cluster_color), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.cluster_color_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow {
      (listOf<ClusterColor?>(null) + ClusterColor.entries).forEach { option ->
        val label = stringResource(option?.let(::colorName) ?: R.string.cluster_color_none)
        Box(
          Modifier.size(48.dp).semantics {
            contentDescription = label
            selected = option == picked
          }.clickable(role = Role.RadioButton) { app.clusters.setColor(clusterKey, option) },
          contentAlignment = Alignment.Center,
        ) {
          // The picked one is ringed in the first text color; none is a hollow ring.
          val ring = if (option == picked) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, Corners.pill).padding(4.dp) else Modifier.padding(4.dp)
          val swatch = ring.size(32.dp)
          if (option == null) Box(swatch.border(1.dp, MaterialTheme.colorScheme.outline, Corners.pill)) else Box(swatch.background(LookoutTheme.colors.fill(option), Corners.pill))
        }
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

/**
 * On a cluster's page, under Safety: Production. Turning it on asks first, offering read-only and
 * red, each ticked where not set yet ([Production.offer]); turning it off does not ask.
 */
@Composable
fun ProductionRow(clusterKey: String) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val production by app.clusters.production.collectAsStateWithLifecycle()
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  val colors by app.clusters.colors.collectAsStateWithLifecycle()
  var asking by rememberSaveable { mutableStateOf(false) }
  val on = clusterKey in production
  SwitchRow(stringResource(R.string.cluster_production), on, { if (it) asking = true else app.clusters.setProduction(clusterKey, false) }, supporting = stringResource(R.string.cluster_production_text), titleStyle = MaterialTheme.typography.titleSmall)
  if (!asking) return
  val offer = remember { Production.offer(clusterKey in readOnly, colors[clusterKey]) }
  var lock by rememberSaveable { mutableStateOf(offer.readOnly) }
  var red by rememberSaveable { mutableStateOf(offer.red) }
  PaneDialog(
    onDismissRequest = { asking = false },
    title = { Text(stringResource(R.string.cluster_production_title)) },
    text = {
      Column {
        Text(stringResource(R.string.cluster_production_ask), style = MaterialTheme.typography.bodyMedium)
        if (offer.readOnly) Tick(stringResource(R.string.cluster_production_read_only), lock) { lock = it }
        if (offer.red) Tick(stringResource(R.string.cluster_production_red), red) { red = it }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          app.clusters.setProduction(clusterKey, true)
          if (offer.readOnly && lock) app.clusters.setReadOnly(clusterKey, true)
          if (offer.red && red) app.clusters.setColor(clusterKey, ClusterColor.RED)
          asking = false
        }
      ) {
        Text(stringResource(R.string.cluster_production_confirm))
      }
    },
    dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.write_cancel)) } },
  )
}

@Composable
private fun Tick(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Checkbox) { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Checkbox(checked = checked, onCheckedChange = null)
    Text(text, style = MaterialTheme.typography.bodyLarge)
  }
}
