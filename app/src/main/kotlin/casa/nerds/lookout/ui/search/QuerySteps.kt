package casa.nerds.lookout.ui.search

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The query of Search, and the ones the arrow of a row replaced, which Back gives again, the last
 * first. An emptied field starts over: nothing is left to go back to.
 */
internal class QuerySteps {
  private val text = MutableStateFlow("")
  private val before = MutableStateFlow(emptyList<String>())

  val query: StateFlow<String> = text

  /** The queries Back gives again, oldest first. */
  val replaced: StateFlow<List<String>> = before

  /** Typed, or picked from a chip. */
  fun ask(query: String) {
    text.value = query
    if (query.isBlank()) before.value = emptyList()
  }

  /** Asks [query] in place of the one shown, which Back gives again. */
  fun narrow(query: String) {
    before.value += text.value
    text.value = query
  }

  /** Gives the last query replaced again; false when there is none. */
  fun back(): Boolean {
    val last = before.value.lastOrNull() ?: return false
    before.value = before.value.dropLast(1)
    text.value = last
    return true
  }
}
