package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.SharedStore
import casa.nerds.lookout.integrations.StoreClusters
import casa.nerds.lookout.text.txt

/**
 * What is said of the figures read from [source] when they may be of several clusters: [held] are the
 * ones its store told of, [choice] what a person picked among them, and [untold] says that the store
 * was asked which ones it holds and did not tell. Null when the figures are of one cluster, or of all
 * of them on purpose.
 */
internal fun storeNotice(source: Integration?, held: StoreClusters?, choice: String?, untold: Boolean): Notice? {
  if (source == null || source.within != null || choice == SharedStore.EVERY) return null
  val name = source.kind.title
  val clusters = held?.takeIf { it.store == source.id }?.clusters
  return when {
    clusters == null && untold ->
      Notice(Cause.INFO, txt(R.string.metrics_untold, name), txt(R.string.metrics_untold_why), tone = Tone.CAUTION, recovery = Recovery.RETRY, scope = Scope.SECTION, fixes = listOf(Fix.RETRY))
    clusters != null && clusters.size > 1 ->
      Notice(Cause.INFO, txt(R.string.metrics_shared, clusters.size, name), txt(R.string.metrics_shared_pick), tone = Tone.CAUTION, recovery = Recovery.PERSON, scope = Scope.SECTION, fixes = listOf(Fix.CLUSTER_SETTINGS))
    else -> null
  }
}
