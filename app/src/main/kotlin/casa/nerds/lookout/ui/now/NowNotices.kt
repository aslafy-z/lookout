package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Source
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.text.txt
import java.time.Instant

/** What Now tells under its headline, as notices. */
object NowNotices {
  /**
   * Why the nodes or the pods were not read ([problem]): over what Now still shows, read at
   * [since], a strip that dates it; with nothing read, the whole notice. When nobody is
   * [signedOut] in, the sign-in card says why and signs in: the strip only dates the content,
   * and there is no whole notice.
   */
  fun failure(problem: ReadFailure?, since: Long?, signedOut: Boolean = false): Notice? {
    val n = problem?.toNotice(Scope.PAGE) ?: return null
    val stale = since?.let { n.stale(Instant.ofEpochMilli(it)) } ?: return n.takeUnless { signedOut }
    return if (signedOut) stale.copy(body = null, detail = null, fixes = emptyList()) else stale
  }

  /** The credentials may not read all Now reads: a fact of them, which the cluster's access lists. */
  fun limited(): Notice = Notice(Cause.DENIED, txt(R.string.now_limited), tone = Tone.NEUTRAL, recovery = Recovery.NONE, scope = Scope.SECTION, fixes = listOf(Fix.SEE_ACCESS))

  /** What a Now with nothing to list ([summary]) did not look at, [unmeasured] telling that the volumes were not; null when it looked at all of it. */
  fun quiet(summary: NowSummary, unmeasured: Boolean): Notice? =
    when {
      NowRefusals.quiet(summary) == R.string.now_quiet_limited -> limited()
      unmeasured && summary.quietKnown -> Notice(Cause.DENIED, txt(R.string.now_volumes_unmeasured), tone = Tone.NEUTRAL, recovery = Recovery.NONE, scope = Scope.SECTION)
      else -> null
    }

  /** Kubernetes is silent and the Talos API answers: where to go from here. */
  fun talosAnswers(): Notice =
    Notice(Cause.INFO, txt(R.string.now_talos_answers), txt(R.string.now_talos_answers_body), scope = Scope.SECTION, source = Source("machines", txt(R.string.tab_orbit)), fixes = listOf(Fix.OPEN))
}
