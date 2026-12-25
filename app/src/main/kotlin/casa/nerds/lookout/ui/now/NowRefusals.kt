package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationModules
import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.refused
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Replicas
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt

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

  /** When the list that failed ([problem]) was last read; null when it never was. */
  fun problemSince(nodes: Loaded<*>, pods: Loaded<*>): Long? =
    (if (nodes.error != null && !nodes.refused) nodes else pods).fetchedAt.takeIf { it > 0 }

  /** Whether the credentials may not read all of what Now reads: the nodes, or every namespace of a list Now reads. */
  fun limited(access: AccessView): Boolean = !access.everyNamespace || !access.nodes || access.refused.any { it in READ }

  /**
   * The namespaces read in place of the cluster, when each of them gave every list Now reads:
   * nothing found there is quiet, for who has no more than them on purpose. Empty when a list is
   * missing, or when only some lists are held to them.
   */
  fun within(access: AccessView): List<String> = (access.namespaces - setOfNotNull(access.aside)).takeIf { !access.everyNamespace && READ.none { it.namespaced && access.missing(it) } }.orEmpty()

  /** The lists Now reads of [kind], each through the access of the connection; none for an integration read otherwise (through a service, one object). */
  fun lists(kind: IntegrationKind): Set<Listed> =
    IntegrationModules.of(kind)?.lists.orEmpty()

  /**
   * Whether a list of an integration in [inUse] was refused across the cluster: the read kept
   * what it could (Schedules without Backups, say), so what it found is not all there is. Where
   * nothing but some namespaces is read, a list that each of them gave is whole, and one without
   * namespaces is not theirs.
   */
  fun partly(access: AccessView, inUse: Set<IntegrationKind>): Boolean = inUse.any { kind -> lists(kind).any { if (access.everyNamespace) it in access.refused else it.namespaced && access.missing(it) } }

  /**
   * The headline when nothing needs a person: quiet only when every list was read whole, in the
   * cluster or [NowSummary.within] some namespaces, checking while that is not known.
   */
  @StringRes
  fun quiet(summary: NowSummary): Int =
    when {
      summary.quietKnown || (summary.within.isNotEmpty() && (summary.refused - NowTile.NODES).isEmpty()) -> R.string.now_quiet
      summary.limited == null && summary.refused.isEmpty() -> R.string.now_checking
      else -> R.string.now_quiet_limited
    }

  /** [quiet] in words, with the namespaces it holds for when the whole cluster is not read. */
  fun quietLine(summary: NowSummary): Txt {
    val headline = quiet(summary)
    val within = summary.within
    return when {
      headline != R.string.now_quiet || within.isEmpty() -> txt(headline)
      within.size <= NAMED -> txt(R.string.now_quiet_within, within.joinToString(", "))
      else -> plural(R.plurals.now_quiet_within_count, within.size, within.size)
    }
  }

  /** How many namespaces a headline names; more are counted. */
  private const val NAMED = 2
}
