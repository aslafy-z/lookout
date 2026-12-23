package casa.nerds.lookout.ui.now

/** The one line a compact row keeps of an item's [detail]: the first part of its first line, which tells its state. The rest is on the page beside the list. */
internal fun compactLine(detail: String): String = detail.substringBefore('\n').substringBefore(" · ")
