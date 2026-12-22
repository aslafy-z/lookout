package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EndedRun
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.PodFailure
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
  /**
   * What is wrong, in the words of the group it would join ([Reason.ofFailure]): a crash loop
   * reads CrashLoopBackOff, Error or OOMKilled from one poll to the next, and is one state here.
   */
  fun state(item: AttentionItem.FailingWorkload): Txt =
    when (Reason.ofFailure(item.reason)) {
      Reason.IMAGE -> txt(R.string.now_failing_image)
      Reason.CONFIG -> txt(R.string.now_failing_config)
      else -> txt(if (item.restarts > 0 || item.reason == "CrashLoopBackOff") R.string.now_failing_crash else R.string.now_failing_crashed)
    }

  /** [state], then the minutes within which the kubelet tries again. Once that time is past nothing is said of it: only the next read tells what became of it. */
  fun headline(item: AttentionItem.FailingWorkload, failure: PodFailure, now: Instant): Txt {
    val left = failure.retryAt?.let { Duration.between(now, it) }?.takeIf { it > Duration.ZERO }
    val next = left?.let { txt(R.string.now_failing_retry, it.plusSeconds(59).toMinutes().coerceAtLeast(1)) }
    return listOfNotNull(state(item), next).joined(SEPARATOR)
  }

  /** The one line of a row that tells no more: what is wrong, how many restarts, and what it is. */
  fun line(item: AttentionItem.FailingWorkload): Txt = listOfNotNull(state(item), restarts(item), what(item)).joined(SEPARATOR)

  /** Under the error of the open row: how the last run ended, how many restarts, and what it is. */
  fun facts(item: AttentionItem.FailingWorkload, failure: PodFailure): Txt = listOfNotNull(failure.run?.let(::run), restarts(item), what(item)).joined(SEPARATOR)

  /**
   * The error to read first: the last line of the log ([log]) of what crashed, else what was said
   * of it. Of a container that cannot start, what the kubelet says: a log it has is of a run before.
   */
  fun cause(item: AttentionItem.FailingWorkload, failure: PodFailure, log: String?): Cause? =
    if (Reason.ofFailure(item.reason) == Reason.CRASH && log != null) Cause(log, fromLog = true) else failure.said?.let { Cause(it, fromLog = false) }

  private fun run(run: EndedRun): Txt {
    val end = run.reason?.let(::raw) ?: txt(R.string.now_failing_exit, run.exitCode)
    return run.lasted?.let { txt(R.string.now_failing_after, end, ObjectFacts.age(it)) } ?: end
  }

  private fun restarts(item: AttentionItem.FailingWorkload): Txt? = if (item.restarts > 0) plural(R.plurals.now_compact_restarts, item.restarts, item.restarts) else null

  private fun what(item: AttentionItem.FailingWorkload): Txt = txt(R.string.now_failing_what, item.workload.kind, item.workload.namespace)

  private const val SEPARATOR = " · "
}

/** The error a failing workload shows, and whether it is a line of its log, which a tap then opens. */
internal data class Cause(val text: String, val fromLog: Boolean)
