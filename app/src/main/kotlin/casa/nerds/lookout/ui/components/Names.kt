package casa.nerds.lookout.ui.components

private val BREAK_AFTER = Regex("[-./_:]")

/**
 * [name] for a text that wraps: a line may end after a hyphen, a dot, a slash, an underscore or
 * a colon. Android does not break a line at a hyphen unless hyphenation is on, and hyphenation
 * would add hyphens that are not in the name, so a long name is cut in the middle of a word
 * otherwise. Only for display: what is copied or searched stays the name itself.
 */
fun breakable(name: String): String = BREAK_AFTER.replace(name) { it.value + ZERO_WIDTH_SPACE }

private const val ZERO_WIDTH_SPACE = "​"
