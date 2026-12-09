package casa.nerds.lookout.ui.now

/**
 * The one line a compact row keeps of an item's [detail]: the first part of its first line that
 * tells its state. The kind that leads the line ("Helm release", "Claim") and the [namespace]
 * are left to the page beside the list; a part with a figure ("1 failed run") is state.
 */
internal fun compactLine(detail: String, namespace: String): String {
  val parts = detail.substringBefore('\n').split(SEPARATOR)
  val told = parts.filterIndexed { i, part -> part != namespace && !(i == 0 && parts.size > 1 && part.none(Char::isDigit)) }
  return told.firstOrNull() ?: parts.first()
}

private const val SEPARATOR = " · "
