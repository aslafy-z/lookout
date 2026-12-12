package casa.nerds.lookout.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * DESIGN SPIKE (CL1): the three ways of naming the cluster in use that the design PR compares,
 * picked at launch with the `design_cluster` extra (`header`, `tags`, `band`). [NONE] is main as
 * it is. Not meant to merge as is: the chosen option replaces this switch.
 */
enum class IdentityDesign {
  NONE,

  /** A: the cluster's name on the line under every header's title. No tags. */
  HEADER,

  /** B: A, plus a tag the person sets per cluster, shown beside the name and on write sheets. */
  TAGS,

  /** C: a band across the top of the window, under the status bar, with the name and the tag. */
  BAND,

  /** Round 2, D: the status bar's room takes the cluster's color. No height added. */
  STATUS,

  /** Round 2, E: the navigation bar, or the rail, takes the cluster's color. */
  NAVBAR,

  /** Round 2, F: the status bar's room and a line on the navigation bar's edge take it. */
  FRAME;

  /** Whether the option marks the cluster with the color the person picked (round 2). */
  val colored: Boolean
    get() = this == STATUS || this == NAVBAR || this == FRAME
}

/**
 * Round 2: the colors a person picks for a cluster. One fill for both themes, so a cluster keeps
 * its color whatever the theme: each holds white text at 6:1 or more. [line] is the fill of a
 * thin line on a dark page, where the fill itself is under 3:1. DESIGN SPIKE: written here, they
 * would be tokens of `ui/theme/Color.kt` under `ContrastTest`.
 */
enum class ClusterColor(val fill: Color, val line: Color, val label: Int) {
  RED(Color(0xFFB42318), Color(0xFFFF6B5E), R.string.cluster_color_red),
  ORANGE(Color(0xFFA33F00), Color(0xFFFF9A5C), R.string.cluster_color_orange),
  GREEN(Color(0xFF006C54), Color(0xFF5ED8B0), R.string.cluster_color_green),
  BLUE(Color(0xFF1F52C0), Color(0xFF8AB4FF), R.string.cluster_color_blue),
  VIOLET(Color(0xFF7A3DC4), Color(0xFFC0A0FF), R.string.cluster_color_violet),
  MAGENTA(Color(0xFFB0186A), Color(0xFFF878B0), R.string.cluster_color_magenta),
}

/** The text and icons on a [ClusterColor.fill]: white, 6:1 or more on each. */
val OnClusterColor = Color.White

/** What a person says a cluster is for. The order is the strength of its mark. */
enum class ClusterTag(val label: Int) {
  LAB(R.string.cluster_tag_lab),
  STAGING(R.string.cluster_tag_staging),
  PROD(R.string.cluster_tag_prod),
}

/** DESIGN SPIKE: the option shown and the tags set, held in memory for the pictures. */
object ClusterIdentity {
  val design = MutableStateFlow(IdentityDesign.NONE)
  val tags = MutableStateFlow<Map<String, ClusterTag>>(emptyMap())
  val colors = MutableStateFlow<Map<String, ClusterColor>>(emptyMap())

  fun setColor(clusterKey: String, color: ClusterColor?) {
    colors.value = if (color == null) colors.value - clusterKey else colors.value + (clusterKey to color)
  }

  fun colorOf(name: String?): ClusterColor? = ClusterColor.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

  fun setTag(clusterKey: String, tag: ClusterTag?) {
    tags.value = if (tag == null) tags.value - clusterKey else tags.value + (clusterKey to tag)
  }

  fun of(design: String?): IdentityDesign =
    when (design) {
      "header", "a" -> IdentityDesign.HEADER
      "tags", "b" -> IdentityDesign.TAGS
      "band", "c" -> IdentityDesign.BAND
      "status", "d" -> IdentityDesign.STATUS
      "navbar", "e" -> IdentityDesign.NAVBAR
      "frame", "f" -> IdentityDesign.FRAME
      else -> IdentityDesign.NONE
    }

  fun tagOf(name: String?): ClusterTag? = ClusterTag.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
}

/** The cluster in use as the options name it: its name, its tag, whether it is the demo or read-only. */
data class InUse(val key: String, val name: String, val tag: ClusterTag?, val demo: Boolean, val readOnly: Boolean, val color: ClusterColor? = null)

@Composable
fun identityDesign(): IdentityDesign = ClusterIdentity.design.collectAsStateWithLifecycle().value

/** The cluster in use, null when there is none. */
@Composable
fun inUse(): InUse? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val tags by ClusterIdentity.tags.collectAsStateWithLifecycle()
  val colors by ClusterIdentity.colors.collectAsStateWithLifecycle()
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  val tag = tags[cluster.key]
  // A tag set on the demo stands for a real cluster in the pictures: the Demo tag gives way to it.
  return InUse(cluster.key, clusterName(cluster), tag, demo = cluster.demo && tag == null, readOnly = cluster.demo || cluster.key in readOnly, color = colors[cluster.key])

/** Round 2: the color of the cluster in use, where the option shows one and the person picked one. */
@Composable
fun clusterTint(): ClusterColor? = if (identityDesign().colored) inUse()?.color else null
}

/**
 * The mark of a tag: prod in the inverse colors (the strongest thing that is no status color),
 * staging outlined, lab gray.
 */
@Composable
fun ClusterTagPill(tag: ClusterTag, modifier: Modifier = Modifier) {
  val scheme = MaterialTheme.colorScheme
  val (bg, fg, border) =
    when (tag) {
      ClusterTag.PROD -> Triple(scheme.inverseSurface, scheme.inverseOnSurface, null)
      ClusterTag.STAGING -> Triple(scheme.surface, scheme.onSurface, BorderStroke(1.dp, scheme.outline))
      ClusterTag.LAB -> Triple(scheme.surfaceContainerHigh, scheme.onSurfaceVariant, null)
    }
  Surface(shape = Corners.pill, color = bg, border = border, modifier = modifier) {
    Text(stringResource(tag.label), style = MaterialTheme.typography.labelMedium, fontWeight = if (tag == ClusterTag.PROD) FontWeight.SemiBold else null, color = fg, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
  }
}

/** The tag of the cluster in use, or the Demo tag, or nothing. */
@Composable
fun InUseTag(cluster: InUse, modifier: Modifier = Modifier) {
  when {
    cluster.tag != null -> ClusterTagPill(cluster.tag, modifier)
    cluster.demo -> DemoTag(modifier)
  }
}

/**
 * Options A and B: the line under a header's title, the cluster's name first, then what the page
 * said there ([subtitle]). Option B puts the tag before the name. With any other option, or on a
 * page that is not of the cluster in use ([scoped] false), the subtitle alone.
 */
@Composable
fun HeaderLine(subtitle: String?, subtitleIsData: Boolean, scoped: Boolean = true) {
  val design = identityDesign()
  val cluster = if (scoped && (design == IdentityDesign.HEADER || design == IdentityDesign.TAGS)) inUse() else null
  if (cluster == null) {
    if (subtitle != null) Selectable(enabled = subtitleIsData) { Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
    return
  }
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    if (design == IdentityDesign.TAGS) InUseTag(cluster, Modifier.padding(end = 4.dp))
    Text(cluster.name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
    if (subtitle != null) {
      Text("·", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Selectable(Modifier.weight(1f, fill = false), enabled = subtitleIsData) { Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
    }
  }
}

/**
 * Option C: the band across the top of the window, on every page and over both panes: the tag,
 * the name, a lock while the cluster is read-only, and the clusters to switch to on a tap. Prod
 * fills it in the inverse colors, so a prod window looks unlike any other from across a room.
 */
@Composable
fun ClusterBand(cluster: InUse, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val scheme = MaterialTheme.colorScheme
  val prod = cluster.tag == ClusterTag.PROD
  val bg = if (prod) scheme.inverseSurface else scheme.surfaceContainer
  val fg = if (prod) scheme.inverseOnSurface else scheme.onSurface
  val soft = if (prod) scheme.inverseOnSurface else scheme.onSurfaceVariant
  val says = stringResource(R.string.rail_cluster, cluster.name)
  Column(modifier.fillMaxWidth()) {
    Surface(color = bg, contentColor = fg, modifier = Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = says, onClick = onClick).heightIn(min = 40.dp).padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        when {
          prod -> Text(stringResource(R.string.cluster_tag_prod), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg)
          cluster.tag != null -> ClusterTagPill(cluster.tag)
          cluster.demo -> DemoTag()
        }
        Text(cluster.name, fontFamily = Mono, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
        if (cluster.readOnly) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = soft, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.cluster_band_read_only), style = MaterialTheme.typography.labelMedium, color = soft, maxLines = 1)
          }
        }
        Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = soft, modifier = Modifier.size(20.dp).rotate(90f))
      }
    }
    if (!prod) HorizontalDivider(color = scheme.outlineVariant)
  }
}

/**
 * Options B and C on a write sheet: under the title, where the change goes ("On homelab-prod")
 * in the size of the title, the tag after it. Option A names the cluster without a tag. With no option,
 * the title alone.
 */
@Composable
fun SheetTitle(title: String, clusterName: String) {
  val design = identityDesign()
  if (design == IdentityDesign.NONE) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    return
  }
  val cluster = inUse()
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.write_on), style = MaterialTheme.typography.titleLarge)
      if (design.colored) cluster?.color?.let { ColorDot(it, 16.dp) }
      Text(clusterName, fontFamily = Mono, style = MaterialTheme.typography.titleLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
      if (design != IdentityDesign.HEADER && cluster != null && (cluster.tag != null || cluster.demo)) InUseTag(cluster)
    }
  }
}

/** Whether a change on the cluster in use asks for its name typed first: options B and C, on a cluster tagged prod. */
@Composable
fun asksTypedName(): Boolean {
  val design = identityDesign()
  return (design == IdentityDesign.TAGS || design == IdentityDesign.BAND || design.colored) && inUse()?.tag == ClusterTag.PROD
}

/** The field a prod change waits on: the cluster's [name] typed, as a Namespace's before its delete. */
@Composable
fun TypedName(name: String, typed: String, onTyped: (String) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(R.string.write_type_cluster, name), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(typed, onTyped, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono), placeholder = { Text(name, fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant) }, modifier = Modifier.fillMaxWidth())
  }
}

/**
 * Options B and C, on the cluster's page under Safety: the tag, which opens the choice. Picking
 * prod on a cluster that can still be changed offers the read-only switch with it, on.
 */
@Composable
fun ClusterTagRow(clusterKey: String) {
  val design = identityDesign()
  if (design != IdentityDesign.TAGS && design != IdentityDesign.BAND && !design.colored) return
  val app = LocalContext.current.applicationContext as LookoutApplication
  val tags by ClusterIdentity.tags.collectAsStateWithLifecycle()
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  var choosing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
  val tag = tags[clusterKey]
  Row(Modifier.fillMaxWidth().clickable { choosing = true }.heightIn(min = 56.dp).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.cluster_tag), style = MaterialTheme.typography.titleSmall)
      Text(stringResource(R.string.cluster_tag_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (tag != null) ClusterTagPill(tag) else Text(stringResource(R.string.cluster_tag_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
  if (choosing) {
    var picked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(tag) }
    val wasReadOnly = clusterKey in readOnly
    var lockToo by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    PaneDialog(
      onDismissRequest = { choosing = false },
      title = { Text(stringResource(R.string.cluster_tag)) },
      text = {
        Column {
          (listOf<ClusterTag?>(null) + ClusterTag.entries).forEach { option ->
            Row(Modifier.fillMaxWidth().clickable { picked = option }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              androidx.compose.material3.RadioButton(selected = picked == option, onClick = { picked = option })
              if (option == null) Text(stringResource(R.string.cluster_tag_none), style = MaterialTheme.typography.bodyLarge) else ClusterTagPill(option)
            }
          }
          if (picked == ClusterTag.PROD && !wasReadOnly) {
            Row(Modifier.fillMaxWidth().clickable { lockToo = !lockToo }.heightIn(min = 48.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              androidx.compose.material3.Checkbox(checked = lockToo, onCheckedChange = { lockToo = it })
              Text(stringResource(R.string.cluster_tag_read_only_too), style = MaterialTheme.typography.bodyLarge)
            }
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            ClusterIdentity.setTag(clusterKey, picked)
            if (picked == ClusterTag.PROD && !wasReadOnly && lockToo) app.clusters.setReadOnly(clusterKey, true)
            choosing = false
          }
        ) {
          Text(stringResource(R.string.cluster_tag_save))
        }
      },
      dismissButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.write_cancel)) } },
    )
  }
}

/** Round 2: a cluster's color as a dot, beside its name where it is named. */
@Composable
fun ColorDot(color: ClusterColor, size: Dp = 12.dp, modifier: Modifier = Modifier) {
  androidx.compose.foundation.layout.Box(modifier.size(size).background(color.fill, CircleShape))
}

/**
 * Round 2, on the cluster's page: the color, picked from [ClusterColor] or none. Under the tag,
 * which still sets what a change on prod asks for.
 */
@Composable
fun ClusterColorRow(clusterKey: String) {
  if (!identityDesign().colored) return
  val colors by ClusterIdentity.colors.collectAsStateWithLifecycle()
  val picked = colors[clusterKey]
  Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(R.string.cluster_color), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.cluster_color_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      (listOf<ClusterColor?>(null) + ClusterColor.entries).forEach { option ->
        val label = option?.let { stringResource(it.label) } ?: stringResource(R.string.cluster_tag_none)
        androidx.compose.foundation.layout.Box(
          Modifier.size(48.dp).clickable(onClickLabel = label) { ClusterIdentity.setColor(clusterKey, option) },
          contentAlignment = Alignment.Center,
        ) {
          val ring = if (option == picked) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape).padding(4.dp) else Modifier.padding(4.dp)
          androidx.compose.foundation.layout.Box(
            ring.size(32.dp).background(option?.fill ?: MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).then(if (option == null) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape) else Modifier)
          )
        }
      }
    }
  }
}
