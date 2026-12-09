package casa.nerds.lookout.ui.now

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.refused
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Replicas
import casa.nerds.lookout.store.NowSummary

/**
 * Reads the credentials may not make, told apart from reads that failed: a refused list is
 * never a count of zero, an empty list or a quiet cluster.
 */
object NowRefusals {
  /** The lists Now works its items out of, besides those of the integrations. */
  private val READ = setOf(Listed.PODS, Listed.EVENTS, Listed.NODES, Listed.JOBS, Listed.CLAIMS, Listed("batch", "cronjobs")) + Replicas.PLURALS.values.map { Listed("apps", it) }

  /** Whether [value] was never read because the credentials may not read it. */
  fun refused(value: Any?, error: ReadFailure?): Boolean = Loaded(value = value, error = error).refused

  fun refused(loaded: Loaded<*>): Boolean = loaded.refused

  /**
   * A list what needs a person is worked out from: none when the credentials may not read it,
   * so the other lists are still looked at; null while unknown. Its tile says the refusal.
   */
  fun <T> listed(loaded: Loaded<List<T>>): List<T>? = loaded.value ?: emptyList<T>().takeIf { loaded.refused }

  /** Why the nodes or pods could not be read: a list the credentials may not read is not a failure of the read. */
  fun problem(nodes: Loaded<*>, pods: Loaded<*>): ReadFailure? = nodes.error?.takeUnless { nodes.refused } ?: pods.error?.takeUnless { pods.refused }

  /** Whether the credentials may not read all of what Now reads: the nodes, or every namespace of a list Now reads. */
  fun limited(access: AccessView): Boolean = access.limited || access.refused.any { it in READ }

  /** The headline when nothing needs a person: quiet only when every list was read whole. */
  @StringRes fun quiet(summary: NowSummary): Int = if (summary.quietKnown) R.string.now_quiet else R.string.now_quiet_limited
}
