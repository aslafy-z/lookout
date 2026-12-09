package casa.nerds.lookout.page

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** From this width a page lays its Overview in two columns, each as wide as a small phone's. */
private val TWO_COLUMNS_FROM = 600.dp

/** From this width, three. */
private val THREE_COLUMNS_FROM = 1100.dp

/** How many columns an Overview [width] wide has room for. */
fun pageColumnCount(width: Dp): Int = if (width >= THREE_COLUMNS_FROM) 3 else if (width >= TWO_COLUMNS_FROM) 2 else 1

/**
 * The columns the sections of an Overview [width] wide go to: for each, the sections it shows,
 * in their order; none without sections.
 * Under 600 dp it is one column, as on a phone; from 600 two, from 1100 three. What the page has
 * above its sections ([hasTop]) takes the first column to itself, so the sections share the
 * others. Sections go to the columns by their [weights] (their rows), each column close to an
 * even share, never out of order.
 */
fun pageColumns(width: Dp, hasTop: Boolean, weights: List<Int>): List<IntRange> {
  if (weights.isEmpty()) return emptyList()
  val count = pageColumnCount(width)
  val forSections = (count - if (hasTop) 1 else 0).coerceAtMost(weights.size)
  if (count == 1) return listOf(weights.indices)
  val columns = mutableListOf<IntRange>()
  var start = 0
  var left = weights.sum()
  for (column in 0 until forSections) {
    val remaining = forSections - column
    if (remaining == 1) {
      columns += start..weights.lastIndex
      break
    }
    val share = left / remaining
    var end = start
    var taken = weights[start]
    // A section joins the column while that brings it closer to its share, and leaves one for each column after it.
    while (end + 1 <= weights.lastIndex - (remaining - 1) && taken + weights[end + 1] / 2 <= share) taken += weights[++end]
    columns += start..end
    left -= taken
    start = end + 1
  }
  return columns
}
