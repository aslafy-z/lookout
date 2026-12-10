package casa.nerds.lookout.ui.components

import kotlin.math.abs

/**
 * How the tabs of a page share a row (docs/ui.md "Tabs"), from the extents of their labels and
 * of the words in them. Every length is in dp, from the side the row starts from.
 */
object TabFit {
  /** The room before the first label and after the last: the page's gutter. */
  const val EDGE = 16f

  /** Material's room on each side of a label. */
  const val ROOMY = 16f

  /** The least room on each side of a label: two labels then stand 16 dp apart, about four spaces of their words. */
  const val TIGHT = 8f

  /** The most room on each side of a label, past which a row stops spreading and leaves the rest at its end. */
  const val WIDEST = 24f

  /** How much of a label cut at an edge of a scrolling row shows, and hides, at least. */
  const val PEEK = 16f

  /** How much of the word under an edge shows and hides, at least: about a glyph each side. */
  const val GLYPH = 8f

  /** The shortest word an edge may cut, about three glyphs: a cut count ("0", "24") reads as whole. */
  const val WORD = 24f

  /** A label: its [width], the extent of each of its [words], and whether its tab takes a tap. */
  data class Label(val width: Float, val words: List<ClosedFloatingPointRange<Float>>, val enabled: Boolean = true)

  /** Whether the row [scrolls]; the room before and after each label; the width of each tab; where each label starts; how far the row scrolls. */
  data class Fit(val scrolls: Boolean, val rooms: List<Pair<Float, Float>>, val widths: List<Float>, val starts: List<Float>, val max: Float)

  /**
   * The tabs fit when every room is at least [TIGHT]: the edges keep the gutter and the rooms
   * between labels grow to [WIDEST], or, short of [ROOMY] between labels, every room shrinks
   * alike, the gutter too. Else the row scrolls, with the gutter at its edges, and a room between
   * labels from [TIGHT] to [WIDEST], nearest Material's, picked so that each edge with a tab past it
   * cuts a word ([offset]), by what matters most: at rest and scrolled to its end the row keeps
   * its gutter, and the cut words are of tabs that take a tap; then any place; then only at rest;
   * else Material's room.
   */
  fun fit(labels: List<Label>, row: Float): Fit {
    val n = labels.size
    if (n == 0) return Fit(false, emptyList(), emptyList(), emptyList(), 0f)
    val text = labels.sumOf { it.width.toDouble() }.toFloat()
    val between = if (n == 1) (if (text + 2 * EDGE <= row) ROOMY else 0f) else (row - text - 2 * EDGE) / (2 * (n - 1))
    if (between >= ROOMY) return layout(labels, EDGE, minOf(between, WIDEST), false, row)
    val alike = (row - text) / (2 * n)
    if (alike >= TIGHT) return layout(labels, alike, alike, false, row)
    val scrolling = ROOMS.map { layout(labels, EDGE, it, true, row) }
    fun gutters(fit: Fit, enabledOnly: Boolean) =
      cutting(labels, fit, row, 0, enabledOnly) == 0f && cutting(labels, fit, row, labels.lastIndex, enabledOnly) == fit.max && labels.indices.all { cutting(labels, fit, row, it, enabledOnly) != null }
    return scrolling.firstOrNull { gutters(it, enabledOnly = true) }
      ?: scrolling.firstOrNull { gutters(it, enabledOnly = false) }
      ?: scrolling.firstOrNull { fit -> labels.indices.all { cutting(labels, fit, row, it, enabledOnly = false) != null } }
      ?: scrolling.firstOrNull { cutting(labels, it, row, 0, enabledOnly = false) != null }
      ?: layout(labels, EDGE, ROOMY, true, row)
  }

  /**
   * Where a scrolling row stands with tab [selected] shown: its label whole in view, a word cut at
   * each edge with tabs past it (of a tab that takes a tap when one can be), nearest to centering
   * the label; centered when no place cuts. A row that fits does not move.
   */
  fun offset(labels: List<Label>, fit: Fit, row: Float, selected: Int): Float {
    if (!fit.scrolls || selected !in labels.indices) return 0f
    return cutting(labels, fit, row, selected, enabledOnly = true) ?: cutting(labels, fit, row, selected, enabledOnly = false) ?: centered(labels, fit, row, selected)
  }

  private fun layout(labels: List<Label>, edge: Float, between: Float, scrolls: Boolean, row: Float): Fit {
    val rooms = labels.indices.map { i -> (if (i == 0) edge else between) to (if (i == labels.lastIndex) edge else between) }
    val widths = labels.zip(rooms) { l, (before, after) -> before + l.width + after }
    var x = 0f
    val starts = widths.indices.map { i -> (x + rooms[i].first).also { x += widths[i] } }
    return Fit(scrolls, rooms, widths, starts, (widths.sum() - row).coerceAtLeast(0f))
  }

  /** The rooms a scrolling row may take between labels, nearest Material's first. */
  private val ROOMS = (TIGHT.toInt()..WIDEST.toInt()).map { it.toFloat() }.sortedBy { abs(it - ROOMY) }

  private fun centered(labels: List<Label>, fit: Fit, row: Float, i: Int) = (fit.starts[i] + labels[i].width / 2 - row / 2).coerceIn(0f, fit.max)

  /**
   * A place, by whole dp from the one that centers tab [i], for which its label is whole in view
   * and each edge with a label past it cuts a word; null when none.
   */
  private fun cutting(labels: List<Label>, fit: Fit, row: Float, i: Int, enabledOnly: Boolean): Float? {
    val low = maxOf(0f, fit.starts[i] + labels[i].width - row)
    val high = minOf(fit.max, fit.starts[i])
    if (low > high) return null
    val first = fit.starts.first()
    val last = fit.starts.last() + labels.last().width
    fun cuts(at: Float) = (at <= first || cuts(labels, fit, at, false, enabledOnly)) && (at + row >= last || cuts(labels, fit, at + row, true, enabledOnly))
    val target = centered(labels, fit, row, i)
    if (cuts(target)) return target
    for (step in 1..(high - low).toInt() + 1) {
      for (at in floatArrayOf(target - step, target + step)) if (at in low..high && cuts(at)) return at
    }
    return listOf(low, high).firstOrNull { cuts(it) }
  }

  /**
   * Whether [edge] cuts a label, with [PEEK] of it on each side, inside a word of at least [WORD],
   * [GLYPH] in from each of the word's ends.
   */
  private fun cuts(labels: List<Label>, fit: Fit, edge: Float, atEnd: Boolean, enabledOnly: Boolean): Boolean =
    labels.indices.any { i ->
      val from = fit.starts[i]
      val label = labels[i]
      val shown = if (atEnd) edge - from else from + label.width - edge
      (label.enabled || !enabledOnly) && shown >= PEEK && label.width - shown >= PEEK &&
        label.words.any { w -> w.endInclusive - w.start >= WORD && edge >= from + w.start + GLYPH && edge <= from + w.endInclusive - GLYPH }
    }
}
