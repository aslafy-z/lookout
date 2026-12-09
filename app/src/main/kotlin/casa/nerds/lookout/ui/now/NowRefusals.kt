package casa.nerds.lookout.ui.now

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.store.NowSummary

/**
 * Reads the credentials may not make, told apart from reads that failed: a refused list is
 * never a count of zero, an empty list or a quiet cluster.
 */
object NowRefusals {
  /** Whether [value] was never read because the credentials may not read it. */
  fun refused(value: Any?, error: ReadFailure?): Boolean = value == null && error?.kind == FailureKind.FORBIDDEN

  fun refused(loaded: Loaded<*>): Boolean = refused(loaded.value, loaded.error)

  /**
   * The nodes what needs a person is worked out from: none when they may not be listed, so the
   * pods are still looked at; null while unknown. Their tile says the refusal ([refused]).
   */
  fun nodes(nodes: Loaded<List<KubeNode>>): List<KubeNode>? = nodes.value ?: emptyList<KubeNode>().takeIf { refused(nodes) }

  /** Why the nodes or pods could not be read: nodes the credentials may not list are not a failure of the read. */
  fun problem(nodes: Loaded<*>, pods: Loaded<*>): ReadFailure? = nodes.error?.takeUnless { refused(nodes) } ?: pods.error

  /** The headline when nothing needs a person: quiet only when every list was read whole. */
  @StringRes fun quiet(summary: NowSummary): Int = if (summary.quietKnown) R.string.now_quiet else R.string.now_quiet_limited
}
