package casa.nerds.lookout.ui.now

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.PinState
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * The [pins] of Now, each with its state, on two lines at most: those that do not fit are counted
 * by a last chip, which carries the worst of their states and opens Browse ([onMore]), where all
 * of them are.
 */
@Composable
internal fun PinChips(pins: List<Pair<ObjectKey, PinState>>, onOpen: (ObjectKey) -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier) {
  SubcomposeLayout(modifier) { constraints ->
    val gap = GAP.roundToPx()
    val room = Constraints(maxWidth = constraints.maxWidth)
    val chips = subcompose("pins") { pins.forEach { (pin, state) -> PinChip(pin, state) { onOpen(pin) } } }.map { it.measure(room) }
    // Measured on the count of all of them, the widest it can be.
    val counted = subcompose("room") { MoreChip(pins.size, PinState.FAIL) {} }.single().measure(room).width
    val shown = fitting(chips.map { it.width }, constraints.maxWidth, gap, counted, LINES)
    val more = if (shown == pins.size) emptyList() else subcompose("more") { MoreChip(pins.size - shown, pins.drop(shown).minOf { it.second }, onMore) }.map { it.measure(room) }
    val placed = chips.take(shown) + more
    val lines = lines(placed.map { it.width }, constraints.maxWidth, gap)
    // A chip is as high as a finger needs, which leaves a gap between two lines of them.
    val height = placed.maxOfOrNull { it.height } ?: 0
    layout(constraints.maxWidth, if (lines.isEmpty()) 0 else lines.size * height) {
      var at = 0
      lines.forEachIndexed { line, count ->
        var x = 0
        repeat(count) {
          val chip = placed[at++]
          chip.placeRelative(x, line * height)
          x += chip.width + gap
        }
      }
    }
  }
}

/** How many chips of these [widths] each line of [width] takes, [gap] apart. */
internal fun lines(widths: List<Int>, width: Int, gap: Int): List<Int> {
  val lines = mutableListOf<Int>()
  var x = 0
  for (w in widths) {
    if (lines.isEmpty() || x + gap + w > width) {
      lines += 1
      x = w
    } else {
      lines[lines.lastIndex]++
      x += gap + w
    }
  }
  return lines
}

/** How many of the chips of these [widths] show on [most] lines of [width], the last one keeping [more] for the chip that counts the others. */
internal fun fitting(widths: List<Int>, width: Int, gap: Int, more: Int, most: Int): Int {
  if (lines(widths, width, gap).size <= most) return widths.size
  return (widths.size - 1 downTo 1).firstOrNull { lines(widths.take(it) + more, width, gap).size <= most } ?: 0
}

/** One pin: its state, its kind in short, as a namespace and an app are often named the same, its name, and in a word that it is gone. */
@Composable
private fun PinChip(pin: ObjectKey, state: PinState, onClick: () -> Unit) {
  val said = listOfNotNull(stringResource(R.string.search_pinned), pin.kind, pin.name, pin.namespace, state.said()).joinToString(", ")
  Chip(onClick, said) {
    PinGlyph(state)
    Text(Search.short(pin.kind), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(pin.name, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = NAME))
    if (state == PinState.GONE) Text(stringResource(R.string.object_gone), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun MoreChip(count: Int, worst: PinState, onClick: () -> Unit) {
  Chip(onClick, listOfNotNull(pluralStringResource(R.plurals.now_pins_more, count, count), worst.said().takeIf { worst < PinState.CALM }).joinToString(", ")) {
    if (worst < PinState.CALM) PinGlyph(worst)
    Text("+$count", style = MaterialTheme.typography.labelMedium)
  }
}

@Composable
private fun Chip(onClick: () -> Unit, said: String, content: @Composable () -> Unit) {
  Surface(onClick = onClick, shape = Corners.inset, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), color = MaterialTheme.colorScheme.surface, modifier = Modifier.semantics { contentDescription = said }) {
    Row(Modifier.clearAndSetSemantics {}.heightIn(min = 40.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
  }
}

/** Red and amber as an item of the list under it; a quiet dot where Now lists nothing, and no mark where it cannot tell or a word says it. */
@Composable
private fun PinGlyph(state: PinState) {
  when (state) {
    PinState.FAIL -> HealthGlyph(Health.FAIL)
    PinState.LOOK -> HealthGlyph(Health.WARN)
    PinState.CALM -> {
      val color = MaterialTheme.colorScheme.onSurfaceVariant
      Canvas(Modifier.size(12.dp * LocalDensity.current.fontScale)) { drawCircle(color, radius = size.minDimension * 0.3f) }
    }
    PinState.GONE, PinState.UNKNOWN -> Unit
  }
}

@Composable
private fun PinState.said(): String? =
  when (this) {
    PinState.FAIL -> stringResource(R.string.health_fail)
    PinState.LOOK -> stringResource(R.string.health_warn)
    PinState.GONE -> stringResource(R.string.object_gone)
    PinState.CALM -> stringResource(R.string.now_pin_calm)
    PinState.UNKNOWN -> null
  }

private const val LINES = 2
private val GAP = 8.dp

/** The widest name of a pin: two still stand on a line of a phone. */
private val NAME = 160.dp
