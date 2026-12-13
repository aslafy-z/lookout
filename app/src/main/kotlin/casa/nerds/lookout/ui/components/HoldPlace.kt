package casa.nerds.lookout.ui.components

/**
 * Where a list stands once its items changed from [before] to [after] (their keys, in order), so
 * that what shows stays put: (index, scroll past it) to ask of the list, or null to let it keep
 * its first visible item by key, which is right when items came or went around that item.
 * [first] and [firstScroll] are where the list stood; [visible] the keys and offsets of the items
 * on screen from [first] on.
 *
 * An item on screen that moved up past others (an event seen again goes back to the top) would
 * take the list with it: the list holds on to the next item on screen that kept its order, at
 * the same height. At the very top no item on screen moved up: rows that come above the first one
 * stay out of sight until the list is scrolled up.
 */
fun holdPlace(before: List<Any>, after: List<Any>, first: Int, firstScroll: Int, visible: List<Pair<Any, Int>>): Pair<Int, Int>? {
  if (before == after) return null
  val firstKey = before.getOrNull(first) ?: return null
  val at = HashMap<Any, Int>(after.size * 2).apply { after.forEachIndexed { i, key -> put(key, i) } }
  val was = HashMap<Any, Int>(before.size * 2).apply { before.forEachIndexed { i, key -> put(key, i) } }
  // Moved up: now before an item that stood above it.
  fun movedUp(key: Any): Boolean {
    val now = at[key] ?: return false
    return before.subList(0, was[key] ?: return false).any { (at[it] ?: -1) > now }
  }
  if (!movedUp(firstKey)) return null
  val firstOffset = visible.firstOrNull { it.first == firstKey }?.second ?: -firstScroll
  val kept = visible.firstOrNull { (key, _) -> key != firstKey && key in at && !movedUp(key) } ?: return first.coerceAtMost(after.lastIndex) to firstScroll
  return at.getValue(kept.first) to firstScroll - (kept.second - firstOffset)
}
