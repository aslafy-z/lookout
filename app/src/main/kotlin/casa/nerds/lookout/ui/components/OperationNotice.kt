package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.NotUnlockedException
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.ReadOnlyException
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.text.txt

/**
 * What a change that did not go through says in its sheet, put in its kind: [e] as it failed,
 * [failure] as the cluster's reads diagnose it, [dryRun] for the check before the send. Four
 * outcomes the person acts on differently:
 *
 * - rejected: the API server answered and turned the change down (a 4xx: admission, validation,
 *   a conflict). Nothing was changed; the server's words say why. Red, nothing to retry as is.
 * - denied: these credentials may not make this change (a 403): gray, a fact of the role, with
 *   See access; refused credentials (a 401) red, with Cluster settings.
 * - failed: no answer, or an error of the server. A dry run is checked again; a send that
 *   reached the server may or may not have been applied, so "Check again" reads the live state
 *   before anything is sent again. Red: the change did not happen as asked.
 * - a gate of Lookout or of the phone: the cluster is read-only, the screen lock was cancelled
 *   or is not set. A fact, nothing was sent: a gray note.
 *
 * [refusedHere] is Lookout's own refusal of a change it guards (etcd quorum, a count that moved):
 * rejected, in Lookout's words.
 */
fun operationNotice(e: Throwable, failure: ReadFailure, dryRun: Boolean): Notice {
  val api = generateSequence(e) { it.cause }.take(MAX_CAUSES).firstNotNullOfOrNull { it as? KubeApiException }
  val said = failure.said
  return when {
    e is UnlockException || e is ReadOnlyException || e is NotUnlockedException -> Notice(Cause.INFO, e.txt(), scope = Scope.OPERATION)
    failure.kind == FailureKind.FORBIDDEN -> Notice(Cause.DENIED, txt(R.string.notice_op_denied), txt(R.string.notice_op_denied_body), said, tone = Tone.NEUTRAL, recovery = Recovery.PERSON, scope = Scope.OPERATION, fixes = listOf(Fix.SEE_ACCESS))
    // Refused credentials or certificates are told as a read's: the same page mends them.
    failure.kind.toNotice().recovery == Recovery.PERSON -> failure.toNotice(Scope.OPERATION)
    api != null && api.code in REJECTED -> Notice(Cause.REJECTED, txt(if (dryRun) R.string.notice_op_rejected_check else R.string.notice_op_rejected), said, scope = Scope.OPERATION)
    api != null -> Notice(Cause.FAILED, txt(R.string.notice_op_failed), txt(R.string.notice_op_failed_body), said, tone = Tone.CRITICAL, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = listOf(Fix.RECHECK))
    failure.kind.connection -> unanswered(failure, dryRun)
    // Lookout's own words: a guard of the change refused it.
    else -> Notice(Cause.REJECTED, txt(R.string.notice_op_not_sent), said, scope = Scope.OPERATION)
  }
}

/** No answer: a check is asked again; a send that may have reached the server is read again before anything is resent. */
private fun unanswered(failure: ReadFailure, dryRun: Boolean): Notice {
  val title = failure.kind.toNotice().title
  return when {
    dryRun -> Notice(Cause.DISCONNECTED, txt(R.string.notice_op_not_checked), failure.sentence, failure.said, tone = Tone.CAUTION, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = listOf(Fix.RECHECK))
    // Sent, and no answer came back: the server may have applied it.
    failure.kind == FailureKind.NO_ANSWER -> Notice(Cause.FAILED, txt(R.string.notice_op_unknown), txt(R.string.notice_op_unknown_body), failure.said, tone = Tone.CRITICAL, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = listOf(Fix.RECHECK))
    // The request never left: offline, a name that does not resolve, nothing at the address.
    else -> Notice(Cause.DISCONNECTED, title, txt(R.string.notice_op_not_sent_body, failure.sentence), failure.said, tone = Tone.CRITICAL, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = listOf(Fix.RECHECK))
  }
}

/** The answers of an API server that turn a change down: bad request, not found, gone, a conflict, invalid. */
private val REJECTED = setOf(400, 404, 409, 410, 422)

private const val MAX_CAUSES = 12
