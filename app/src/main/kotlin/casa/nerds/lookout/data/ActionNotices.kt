package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** What the last action of a page answered, as the notice of its action bar; [text] names the action. */
object ActionNotices {
  /** It worked: a green note. */
  fun done(text: Txt): Notice = Notice(Cause.SUCCESS, text, scope = Scope.SECTION)

  /** What it started still runs, or a fact of the phone kept it aside (no browser): a gray note. */
  fun info(text: Txt): Notice = Notice(Cause.INFO, text, scope = Scope.SECTION)

  /** It failed: red, in its own words. */
  fun failed(text: Txt): Notice = Notice(Cause.FAILED, txt(R.string.notice_action_failed), text, tone = Tone.CRITICAL, recovery = Recovery.NONE, scope = Scope.SECTION)

  /** It was done, and what came of it is trouble: red, in its own words, without the title of a failure. */
  fun trouble(text: Txt): Notice = Notice(Cause.FAILED, text, tone = Tone.CRITICAL, recovery = Recovery.NONE, scope = Scope.SECTION)

  /** The person stopped it before it ended: no failure, but amber, as what it started is left half done. Nothing to retry from the page. */
  fun stopped(title: Txt, text: Txt): Notice = Notice(Cause.INFO, title, text, tone = Tone.CAUTION, recovery = Recovery.NONE, scope = Scope.SECTION)

  /** It was accepted, and what it changed was not seen to settle: amber, nothing to retry from the page. */
  fun unsettled(text: Txt): Notice = Notice(Cause.INFO, text, tone = Tone.CAUTION, recovery = Recovery.NONE, scope = Scope.SECTION)

  /** It did only part of what was asked: amber. */
  fun partial(text: Txt): Notice = Notice(Cause.FAILED, txt(R.string.notice_action_partial), text, tone = Tone.CAUTION, recovery = Recovery.NONE, scope = Scope.SECTION)
}
