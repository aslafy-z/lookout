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
import casa.nerds.lookout.demo.DemoApi
import casa.nerds.lookout.kube.ApiPathException
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.PartlyDoneException
import casa.nerds.lookout.kube.RoleRefusal
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt

/**
 * What a change that did not go through says in its sheet, put in its kind: [e] as it failed,
 * [failure] as the cluster's reads diagnose it, [dryRun] for the check before the send. The
 * outcomes the person acts on differently:
 *
 * - rejected: the API server answered and turned the change down (a 4xx: admission, validation,
 *   a conflict), or a guard of Lookout did (a count that moved, etcd quorum). Nothing was
 *   changed; the words say why. Red, nothing to retry as is.
 * - denied: these credentials may not make this change (a 403 that names a verb and a resource),
 *   or the service behind the API server's proxy refuses: gray, a fact of the role, with See
 *   access; refused credentials (a 401, an anonymous 403) red, with Cluster settings. Another 403
 *   (a policy, a quota, a namespace being deleted) is a rejection.
 * - failed: no answer, or an error of the server, or a link that broke after the request left.
 *   A check is asked again; a send may or may not have been applied, so the live state is read
 *   again before anything is sent again ([recheck]: the sheet's button does it; without one, the
 *   words say to look before sending again).
 * - partly done: a change of several objects stopped midway. The words say which took it, and the
 *   button checks the rest.
 * - a gate of Lookout or of the phone: the cluster is read-only, the screen lock was cancelled
 *   or is not set. A fact, nothing was sent: a gray note.
 */
fun operationNotice(e: Throwable, failure: ReadFailure, dryRun: Boolean, recheck: Boolean = true, name: String? = null, resource: String? = null): Notice {
  val api = generateSequence(e) { it.cause }.take(MAX_CAUSES).firstNotNullOfOrNull { it as? KubeApiException }
  val said = failure.said
  return when {
    e is PartlyDoneException -> Notice(Cause.FAILED, txt(R.string.notice_op_partly), e.txt, tone = Tone.CRITICAL, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = recheckIf(recheck))
    e is UnlockException || e is ReadOnlyException || e is NotUnlockedException -> Notice(Cause.INFO, e.txt(), scope = Scope.OPERATION)
    // The demo cluster refuses every change with its own words: a gate too.
    api != null && api.code == FORBIDDEN && api.message == Words.say(DemoApi.READ_ONLY) -> Notice(Cause.INFO, DemoApi.READ_ONLY, scope = Scope.OPERATION)
    // A service behind the API server's proxy refusing says nothing of the credentials of the kubeconfig.
    api != null && api.byService && api.code in 401..403 ->
      Notice(Cause.DENIED, txt(R.string.notice_forbidden), said, tone = Tone.NEUTRAL, recovery = Recovery.PERSON, scope = Scope.OPERATION)
    // The sheet signs in again by its own button ([nextIsSignIn]); refused, or never sent, the change did nothing.
    failure.kind == FailureKind.SIGN_IN -> failure.toNotice(Scope.OPERATION).copy(body = if (dryRun) null else txt(R.string.notice_op_nothing_changed))
    // Refused credentials or certificates (an anonymous 403 too) are told as a read's: the same page mends them.
    failure.kind != FailureKind.FORBIDDEN && failure.kind.toNotice().recovery == Recovery.PERSON -> failure.toNotice(Scope.OPERATION)
    // A role, when the API server says what it may not do; another 403 (a policy, a quota, a namespace ending) is a turn-down.
    failure.kind == FailureKind.FORBIDDEN && (api == null || RoleRefusal.told(api.message) != null) ->
      Notice(Cause.DENIED, txt(R.string.notice_forbidden), RoleRefusal.told(api?.message) ?: txt(R.string.notice_op_denied_body), said, tone = Tone.NEUTRAL, recovery = Recovery.PERSON, scope = Scope.OPERATION, fixes = listOf(Fix.SEE_ACCESS))
    api != null && api.code == FORBIDDEN -> Notice(Cause.REJECTED, txt(if (dryRun && recheck) R.string.notice_op_rejected_check else R.string.notice_op_rejected), turnedDown(api.message), said, scope = Scope.OPERATION)
    // Only a check that is a dry run of the API server says so; a sheet without one prepares its request alone.
    // Gone since the page read it: a fact, not a turn-down.
    api != null && api.code == NOT_FOUND ->
      if (name != null && ownMissing(api.message.orEmpty(), name, resource)) Notice(Cause.INFO, txt(R.string.notice_op_gone), txt(R.string.notice_op_gone_body), said, scope = Scope.OPERATION)
      else Notice(Cause.INFO, txt(R.string.notice_op_gone), txt(R.string.notice_op_gone_said, api.message.orEmpty()), said, scope = Scope.OPERATION)
    // A service behind the API server's proxy (Alertmanager) turning it down speaks for itself.
    api != null && rejected(api.code) && api.byService -> Notice(Cause.REJECTED, txt(R.string.notice_op_rejected), said, scope = Scope.OPERATION)
    api != null && rejected(api.code) -> Notice(Cause.REJECTED, txt(if (dryRun && recheck) R.string.notice_op_rejected_check else R.string.notice_op_rejected), turnedDown(api.message), said, scope = Scope.OPERATION)
    api != null && dryRun -> Notice(Cause.FAILED, txt(R.string.notice_op_check_failed), said, tone = Tone.CAUTION, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = recheckIf(recheck))
    api != null -> Notice(Cause.FAILED, txt(R.string.notice_op_failed), said, tone = Tone.CRITICAL, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = recheckIf(recheck))
    failure.kind.connection -> unanswered(failure, dryRun, recheck)
    // Lookout's own words: a guard of the change refused it before it left.
    e is ApiPathException || (e is TxtException && failure.kind == FailureKind.OTHER) -> Notice(Cause.REJECTED, txt(R.string.notice_op_not_sent), said, scope = Scope.OPERATION)
    // A link that broke with the request on its way (a reset, a stream cut, an answer that could not be read).
    else -> unknown(failure, dryRun, recheck)
  }
}

/**
 * Why an admission turned the change down, in its own sentence (what a ValidatingAdmissionPolicy
 * or a webhook says after "denied request:"), or what the API server found wrong, without the
 * value it repeats, then that nothing changed; the server's words whole stay in the details.
 */
private fun turnedDown(said: String?): Txt {
  said?.let(NOT_TEXT::find)?.let { return txt(R.string.notice_op_not_text, it.groupValues[1]) }
  val reason = said?.let(::withoutLongValues)?.let { s -> DENIED.firstNotNullOfOrNull { marker -> s.substringAfter(marker, "").trim().takeIf { it.isNotEmpty() } } }
  return if (reason == null) txt(R.string.notice_op_rejected_generic) else Txt.Join(listOf(raw(if (reason.endsWith('.')) reason else "$reason."), txt(R.string.notice_op_nothing_changed)), " ")
}

/**
 * [said] without the values over [LONG_VALUE] characters it repeats after "Invalid value:": a
 * patch that does not fit has the object whole there, as one string, with the cause after it.
 */
internal fun withoutLongValues(said: String): String {
  val out = StringBuilder()
  var from = 0
  while (true) {
    val at = said.indexOf(INVALID_VALUE, from)
    if (at < 0) return out.append(said, from, said.length).toString()
    val open = at + INVALID_VALUE.length - 1
    var close = open + 1
    while (close < said.length && said[close] != '"') close += if (said[close] == '\\') 2 else 1
    val end = minOf(close + 1, said.length)
    out.append(said, from, if (end - open > LONG_VALUE) at + INVALID_VALUE.length - 3 else end)
    from = end
  }
}

/**
 * Whether a 404's words name the change's own object, [name] of [resource] (a plural, "deployments"):
 * "deployments.apps "shop" not found". Without [resource] it cannot tell the object from another
 * the change reads under the same name (a claim a restore fills), so it says no.
 */
private fun ownMissing(said: String, name: String, resource: String?): Boolean {
  if (resource == null) return false
  val missing = Regex("""(\S+) "${Regex.escape(name)}" not found""").find(said) ?: return false
  return missing.groupValues[1].substringBefore('.') == resource
}

private val DENIED = listOf("denied the request:", "denied request:", "is forbidden:", "is invalid:")

/** How the API server introduces a value it turns down, up to the quote that opens it. */
private const val INVALID_VALUE = "Invalid value: \""

private const val LONG_VALUE = 120

/** A number, a boolean or a list where the API takes text ("cannot unmarshal number into Go struct field ConfigMap.data of type string"), and the field. */
private val NOT_TEXT = Regex("""cannot unmarshal \w+ into Go struct field \w+\.(\S+) of type string""")

private const val NOT_FOUND = 404

/** Whether an API server's [code] turns the change down as it is: every 4xx but credentials, a role, a timeout and a rate limit. */
private fun rejected(code: Int): Boolean = code in 400..499 && code !in NOT_REJECTED

/** No answer: a check is asked again; a send that may have reached the server is read again before anything is resent. */
private fun unanswered(failure: ReadFailure, dryRun: Boolean, recheck: Boolean): Notice =
  when {
    dryRun -> notChecked(failure, recheck)
    // The request never left: no such name, nothing at the address.
    failure.kind == FailureKind.NO_NAME || failure.kind == FailureKind.REFUSED ->
      Notice(Cause.DISCONNECTED, failure.kind.toNotice().title, txt(R.string.notice_op_not_sent_body, failure.sentence), failure.said, tone = Tone.CRITICAL, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = recheckIf(recheck))
    // Sent, and no answer came back, or the network went away on the way: the server may have applied it.
    else -> unknown(failure, dryRun = false, recheck = recheck)
  }

private fun notChecked(failure: ReadFailure, recheck: Boolean): Notice =
  Notice(Cause.DISCONNECTED, txt(R.string.notice_op_not_checked), failure.sentence, failure.said, tone = Tone.CAUTION, recovery = Recovery.RETRY, scope = Scope.OPERATION, fixes = recheckIf(recheck))

/** Whether a send that ended with [e] may have gone through: it left and no answer came back, which [operationNotice] tells as not confirmed. */
fun mayHaveGone(e: Throwable): Boolean = operationNotice(e, ReadFailure.of(e), dryRun = false).title == txt(R.string.notice_op_unknown)

private fun recheckIf(recheck: Boolean): List<Fix> = if (recheck) listOf(Fix.RECHECK) else emptyList()

private fun unknown(failure: ReadFailure, dryRun: Boolean, recheck: Boolean): Notice =
  if (dryRun) notChecked(failure, recheck)
  else
    Notice(
      Cause.FAILED,
      txt(R.string.notice_op_unknown),
      txt(if (recheck) R.string.notice_op_unknown_body else R.string.notice_op_unknown_look),
      failure.said,
      tone = Tone.CRITICAL,
      recovery = Recovery.RETRY,
      scope = Scope.OPERATION,
      fixes = recheckIf(recheck),
    )

/**
 * Whether a sheet's button reads the live state again rather than sends: the last send's
 * [error], else the check's [checkNotice], says that is the way on.
 */
fun nextIsRecheck(error: Notice?, checkNotice: Notice?): Boolean = (error ?: checkNotice)?.let { Fix.RECHECK in it.fixes } == true

/** Whether a sheet's button signs in to the cluster, over the sheet, before anything else: its [failure] says that nobody is signed in. */
fun nextIsSignIn(failure: Notice?): Boolean = failure?.let { Fix.SIGN_IN in it.fixes } == true

/** Unauthorized, forbidden, a request timeout, too many requests: not a turn-down of the change itself. */
private val NOT_REJECTED = setOf(401, 403, 408, 429)

private const val FORBIDDEN = 403

private const val MAX_CAUSES = 12
