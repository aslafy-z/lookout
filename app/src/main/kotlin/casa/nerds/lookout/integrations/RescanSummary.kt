package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt

/** What a rescan of the integrations changed, in one line for the action bar of the cluster page. */
object RescanSummary {
  /**
   * The line after a rescan that found [after], where [before] were known (null when discovery
   * had never answered): how many integrations the page lists (Talos has its own section), then
   * the names of the ones that came or went, or that nothing changed. A rescan that ended in
   * [failure] says that instead, in its plain words.
   */
  fun of(before: List<Integration>?, after: List<Integration>, failure: ReadFailure?): Txt {
    if (failure != null) return failure.told(R.string.integrations_rescan_failed)
    val count = after.count { it.kind != IntegrationKind.TALOS }
    val found = plural(R.plurals.integrations_rescan_found, count, count)
    // A first answer has nothing to compare with.
    if (before == null) return found
    val added = names(after.filter { a -> before.none { it.id == a.id } })
    val gone = names(before.filter { b -> after.none { it.id == b.id } })
    if (added.isEmpty() && gone.isEmpty()) return txt(R.string.integrations_rescan_nothing)
    return listOfNotNull(
      found,
      added.takeIf { it.isNotEmpty() }?.let { txt(R.string.integrations_rescan_new, it.joinToString()) },
      gone.takeIf { it.isNotEmpty() }?.let { txt(R.string.integrations_rescan_gone, it.joinToString()) },
    ).joined(" · ")
  }

  /** The names of [integrations], each once: two of a kind (a Prometheus in two namespaces) read as one. */
  private fun names(integrations: List<Integration>): List<String> = integrations.map { it.kind.title }.distinct()
}
