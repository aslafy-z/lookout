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

  /** The least room on each side of a label: two labels then stand 16 dp apart, four spaces of their words. */
  const val TIGHT = 8f

  /** The most room on each side of a label, past which a row stops spreading and leaves the rest at its end. */
  const val WIDEST = 24f

  /** How much of a label cut at an edge of a scrolling row stays in view, at least. */
  const val PEEK = 16f

  /** How much of the word under an edge shows and hides, at least: about a glyph each side. */
  const val GLYPH = 8f

  /** A label: its [width] and the extent of each of its [words]. */
  data class Label(val width: Float, val words: List<ClosedFloatingPointRange<Float>>)

  /** Whether the row [scrolls]; the room before and after each label; the width of each tab. */
  data class Fit(val scrolls: Boolean, val rooms: List<Pair<Float, Float>>, val widths: List<Float>)

  /**
   * The tabs fit when every room is at least [TIGHT]: the edges keep the gutter and the rooms
   * between labels grow to [WIDEST], or, short of [ROOMY] between labels, every room shrinks
   * alike. Else the row scrolls, with the gutter at its edges and the room between labels nearest
   * Material's, from [TIGHT] to [WIDEST], for which every tab, selected, has a place in the row
   * that cuts a word at each edge with tabs past it ([offset]); else for which the first one has;
   * else Material's.
   */
  fun fit(labels: List<Label>, row: Float): Fit {
    val n = labels.size
    if (n == 0) return Fit(false, emptyList(), emptyList())
    val text = labels.sumOf { it.width.toDouble() }.toFloat()
    val between = if (n == 1) (if (text + 2 * EDGE <= row) ROOMY else 0f) else (row - text - 2 * EDGE) / (2 * (n - 1))
    if (between >= ROOMY) return layout(labels, EDGE, minOf(between, WIDEST), false)
    val alike = (row - text) / (2 * n)
    if (alike >= TIGHT) return layout(labels, alike, alike, false)
    val scrolling = ROOMS.map { layout(labels, EDGE, it, true) }
    return scrolling.firstOrNull { fit -> labels.indices.all { cutting(labels, fit, row, it) != null } }
      ?: scrolling.firstOrNull { cutting(labels, it, row, 0) != null }
      ?: layout(labels, EDGE, ROOMY, true)
  }

  /**
   * Where a scrolling row stands with tab [selected] shown: its label whole in view, and a word
   * cut at each edge with tabs past it, nearest to centering the label; centered when no place
   * cuts. A row that fits does not move.
   */
  fun offset(labels: List<Label>, fit: Fit, row: Float, selected: Int): Float {
    if (!fit.scrolls || selected !in labels.indices) return 0f
    return cutting(labels, fit, row, selected) ?: centered(labels, fit, row, selected)
  }

  private fun layout(labels: List<Label>, edge: Float, between: Float, scrolls: Boolean): Fit {
    val rooms = labels.indices.map { i -> (if (i == 0) edge else between) to (if (i == labels.lastIndex) edge else between) }
    return Fit(scrolls, rooms, labels.zip(rooms) { l, (before, after) -> before + l.width + after })
  }

  /** The rooms a scrolling row may take between labels, nearest Material's first. */
  private val ROOMS = (TIGHT.toInt()..WIDEST.toInt()).map { it.toFloat() }.sortedBy { abs(it - ROOMY) }

  /** Where label [i] starts in the row. */
  private fun start(fit: Fit, i: Int) = fit.widths.take(i).sum() + fit.rooms[i].first

  private fun max(fit: Fit, row: Float) = (fit.widths.sum() - row).coerceAtLeast(0f)

  private fun centered(labels: List<Label>, fit: Fit, row: Float, i: Int) = (start(fit, i) + labels[i].width / 2 - row / 2).coerceIn(0f, max(fit, row))

  /** A place, by whole dp, for tab [i] that cuts a word at each edge with a label past it, nearest to centering it; null when none. */
  private fun cutting(labels: List<Label>, fit: Fit, row: Float, i: Int): Float? {
    val label = start(fit, i)
    val low = maxOf(0f, label + labels[i].width - row)
    val high = minOf(max(fit, row), label)
    if (low > high) return null
    val first = start(fit, 0)
    val last = start(fit, labels.lastIndex) + labels.last().width
    val places = (listOf(low, high) + (low.toInt() + 1..high.toInt()).map { it.toFloat() }).sortedBy { abs(it - centered(labels, fit, row, i)) }
    return places.firstOrNull { at -> (at <= first || cuts(labels, fit, at, atEnd = false)) && (at + row >= last || cuts(labels, fit, at + row, atEnd = true)) }
  }

  /** Whether [edge] falls inside a word, [GLYPH] in from each of its ends, of a label with [PEEK] of it in view. */
  private fun cuts(labels: List<Label>, fit: Fit, edge: Float, atEnd: Boolean): Boolean =
    labels.indices.any { i ->
      val from = start(fit, i)
      val shown = if (atEnd) edge - from else from + labels[i].width - edge
      shown >= PEEK && labels[i].words.any { w -> edge >= from + w.start + GLYPH && edge <= from + w.endInclusive - GLYPH }
    }
}
