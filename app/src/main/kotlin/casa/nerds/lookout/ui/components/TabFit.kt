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
   * labels from [TIGHT] to [WIDEST], nearest Material's, for which every tab, selected, has a place
   * ([offset]) by the first [Cut] that gives one: words of tabs that take a tap, any words, any
   * labels; else for which the row at rest cuts a word, of a tab that takes a tap first; else Material's room.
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
    return Cut.entries.firstNotNullOfOrNull { cut -> scrolling.firstOrNull { fit -> labels.indices.all { cutting(labels, fit, row, it, cut) != null } } }
      ?: Cut.entries.dropLast(1).firstNotNullOfOrNull { cut -> scrolling.firstOrNull { cutting(labels, it, row, 0, cut) != null } }
      ?: layout(labels, EDGE, ROOMY, true, row)
  }

  /**
   * Where a scrolling row stands with tab [selected] shown: its label whole in view, and each edge
   * at its end of the row or cutting, by the first [Cut] some place gives, nearest to centering the
   * label; centered when none does. A row that fits does not move.
   */
  fun offset(labels: List<Label>, fit: Fit, row: Float, selected: Int): Float {
    if (!fit.scrolls || selected !in labels.indices) return 0f
    return Cut.entries.firstNotNullOfOrNull { cutting(labels, fit, row, selected, it) } ?: centered(labels, fit, row, selected)
  }

  /** What an edge of a scrolling row cuts, from the clearest sign that it scrolls. */
  enum class Cut {
    /** A word of a tab that takes a tap ([cuts]). */
    WORD_OF_ENABLED,

    /** A word of any tab. */
    WORD,

    /** Any word of any label, [GLYPH] in from its ends, where no place cuts a word of [WORD]. */
    LABEL,
  }

  private fun layout(labels: List<Label>, edge: Float, between: Float, scrolls: Boolean, row: Float): Fit {
    val rooms = labels.indices.map { i -> (if (i == 0) edge else between) to (if (i == labels.lastIndex) edge else between) }
    val widths = labels.zip(rooms) { l, (before, after) -> before + l.width + after }
    var x = 0f
    val starts = widths.indices.map { i -> (x + rooms[i].first).also { x += widths[i] } }
    return Fit(scrolls, rooms, widths, starts, (widths.sum() - row).coerceAtLeast(0f))
  }

  /** The step of the places a row may stand at. */
  private const val STEP = 0.5f

  /** How near a place may be to an end of the row and count as standing there: rounding only. */
  private const val EVEN = 0.01f

  /** The rooms a scrolling row may take between labels, nearest Material's first. */
  private val ROOMS = (TIGHT.toInt()..WIDEST.toInt()).map { it.toFloat() }.sortedBy { abs(it - ROOMY) }

  private fun centered(labels: List<Label>, fit: Fit, row: Float, i: Int) = (fit.starts[i] + labels[i].width / 2 - row / 2).coerceIn(0f, fit.max)

  /**
   * A place, by half dp from the one that centers tab [i], for which its label is whole in view
   * and each edge cuts a word or stands at its end of the row; null when none.
   */
  private fun cutting(labels: List<Label>, fit: Fit, row: Float, i: Int, cut: Cut): Float? {
    val low = maxOf(0f, fit.starts[i] + labels[i].width - row)
    val high = minOf(fit.max, fit.starts[i])
    if (low > high) return null
    // An edge with no tab past it stands at the row's own end, so the gutter shows there.
    fun cuts(at: Float) = (at <= EVEN || cuts(labels, fit, at, false, cut)) && (at >= fit.max - EVEN || cuts(labels, fit, at + row, true, cut))
    fun snapped(at: Float) =
      when {
        at <= EVEN -> 0f
        at >= fit.max - EVEN -> fit.max
        else -> at
      }
    val target = centered(labels, fit, row, i)
    if (cuts(target)) return snapped(target)
    val steps = ((high - low) / STEP).toInt() + 1
    // The ends of the row are places too: snapped, so a row at rest stands at 0.
    val places = listOf(low, high) + (1..steps).flatMap { listOf(target - it * STEP, target + it * STEP) }
    return places.filter { it in low..high }.sortedBy { abs(it - target) }.firstOrNull { cuts(it) }?.let(::snapped)
  }

  /**
   * Whether [edge] cuts as [cut] says: inside a word, [GLYPH] in from each of its ends, of at least
   * [WORD], of a label with [PEEK] of it on each side; for [Cut.LABEL], inside any word.
   */
  private fun cuts(labels: List<Label>, fit: Fit, edge: Float, atEnd: Boolean, cut: Cut): Boolean =
    labels.indices.any { i ->
      val from = fit.starts[i]
      val label = labels[i]
      val shown = if (atEnd) edge - from else from + label.width - edge
      val inWord = { w: ClosedFloatingPointRange<Float> -> edge >= from + w.start + GLYPH && edge <= from + w.endInclusive - GLYPH }
      when (cut) {
        Cut.LABEL -> label.words.any(inWord)
        else -> (label.enabled || cut == Cut.WORD) && shown >= PEEK && label.width - shown >= PEEK && label.words.any { it.endInclusive - it.start >= WORD && inWord(it) }
      }
    }
}
