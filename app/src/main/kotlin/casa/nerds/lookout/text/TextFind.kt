package casa.nerds.lookout.text

/**
 * Where a query occurs in a text: [starts], the offset of each occurrence in order, and
 * [length], the number of characters each one takes.
 */
class Found(val starts: IntArray, val length: Int) {
  val size: Int get() = starts.size

  /** The index of the first occurrence starting at [offset] or after it; the first of all when none does, -1 when there is none. */
  fun from(offset: Int): Int {
    if (starts.isEmpty()) return -1
    val at = starts.binarySearch(offset)
    val i = if (at >= 0) at else -at - 1
    return if (i < starts.size) i else 0
  }

  /** The indexes of the occurrences that have a character between [start] and [end], end excluded. */
  fun within(start: Int, end: Int): IntRange {
    val after = starts.binarySearch(start - length + 1).let { if (it >= 0) it else -it - 1 }
    val before = starts.binarySearch(end).let { if (it >= 0) it else -it - 1 }
    return after until before
  }

  /** These occurrences but the ones that start in one of [ranges]. */
  fun without(ranges: List<IntRange>): Found = if (ranges.isEmpty()) this else Found(starts.filter { start -> ranges.none { start in it } }.toIntArray(), length)

  /** The occurrence after the one at [index], the first after the last. */
  fun next(index: Int): Int = if (size == 0) -1 else (index + 1).mod(size)

  /** The occurrence before the one at [index], the last before the first. */
  fun previous(index: Int): Int = if (size == 0) -1 else (index - 1).mod(size)

  companion object {
    val NONE = Found(IntArray(0), 0)
  }
}

object TextFind {

  /** Every occurrence of [query] in [text], whatever the case of either. One occurrence starts where the one before it ends, or later. */
  fun find(text: String, query: String): Found {
    if (query.isEmpty()) return Found.NONE
    var starts = IntArray(16)
    var count = 0
    var at = text.indexOf(query, 0, ignoreCase = true)
    while (at >= 0) {
      if (count == starts.size) starts = starts.copyOf(count * 2)
      starts[count++] = at
      at = text.indexOf(query, at + query.length, ignoreCase = true)
    }
    return Found(starts.copyOf(count), query.length)
  }
}
