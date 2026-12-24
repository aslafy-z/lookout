package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EndedRun
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.PodFailure
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/** What Now says of a failing workload, line by line. */
internal object FailingWords {
  /** What is wrong, in the words of the group it would join ([Reason.ofFailure]). */
  fun state(item: AttentionItem.FailingWorkload): Txt = PodTrouble.words(item.reason, item.restarts)

  /** [state], then the minutes within which the kubelet tries again. Once that time is past nothing is said of it: only the next read tells what became of it. */
  fun headline(item: AttentionItem.FailingWorkload, failure: PodFailure, now: Instant): Txt {
    val left = failure.retryAt?.let { Duration.between(now, it) }?.takeIf { it > Duration.ZERO }
    val next = left?.let { txt(R.string.now_failing_retry, it.plusSeconds(59).toMinutes().coerceAtLeast(1)) }
    return listOfNotNull(state(item), next).joined(SEPARATOR)
  }

  /** The one line of a row that tells no more: what is wrong and how many restarts. */
  fun line(item: AttentionItem.FailingWorkload): Txt = listOfNotNull(state(item), restarts(item)).joined(SEPARATOR)

  /** Under the error of the open row: how the last run ended, or only how long it lasted when the error says how, and how many restarts; null when neither is known. */
  fun facts(item: AttentionItem.FailingWorkload, failure: PodFailure): Txt? {
    val run = if (killed(item, failure) == null) failure.run?.let(::run) else failure.run?.lasted?.let { txt(R.string.now_failing_ran, ObjectFacts.age(it)) }
    return listOfNotNull(run, restarts(item)).takeIf { it.isNotEmpty() }?.joined(SEPARATOR)
  }

  /**
   * The error to read first: that it was killed for memory, else the line of the log ([log]) of
   * what crashed, else what was said of it. Of a container that cannot start, what the kubelet
   * says: how it ended and a log it has are of a run before.
   */
  fun cause(item: AttentionItem.FailingWorkload, failure: PodFailure, log: String?): Cause? =
    killed(item, failure)?.let { Cause(it, Cause.From.LOOKOUT) }
      ?: log?.takeIf { crashed(item) }?.let { Cause(raw(it), Cause.From.LOG) }
      ?: failure.image?.let { Cause(it, Cause.From.LOOKOUT) }
      ?: failure.said?.let { Cause(raw(it), Cause.From.KUBELET) }

  private fun killed(item: AttentionItem.FailingWorkload, failure: PodFailure): Txt? = failure.memory?.takeIf { crashed(item) }

  private fun crashed(item: AttentionItem.FailingWorkload): Boolean = Reason.ofFailure(item.reason) == Reason.CRASH

  private fun run(run: EndedRun): Txt {
    val end = run.reason?.let(::raw) ?: txt(R.string.now_failing_exit, run.exitCode)
    return run.lasted?.let { txt(R.string.now_failing_after, end, ObjectFacts.age(it)) } ?: end
  }

  private fun restarts(item: AttentionItem.FailingWorkload): Txt? = if (item.restarts > 0) plural(R.plurals.now_compact_restarts, item.restarts, item.restarts) else null

  private const val SEPARATOR = " · "
}

/** The error a failing workload shows, and where it is [from]: a tap on a line of its log opens that log. */
internal data class Cause(val text: Txt, val from: From) {
  enum class From {
    /** A line of its log. */
    LOG,

    /** What was said of it, by the kubelet or by the container as it ended. */
    KUBELET,

    /** Lookout's words for how it ended, or for why its image cannot be pulled. */
    LOOKOUT,
  }
}
