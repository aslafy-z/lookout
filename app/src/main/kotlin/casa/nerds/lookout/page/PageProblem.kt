package casa.nerds.lookout.page

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.saidFailure
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * The problem under a page's headline, as the page draws it (docs/ui.md, "A page", rule 6): a
 * short sentence stands alone in the failing color; a failure told at length in the cluster's
 * words is a notice in its place, the start of those words under a title in Lookout's words and
 * the whole of them as the technical details.
 */
object PageProblem {
  /** The most characters of the cluster's words a problem line holds; past it, or on a second line, it is a notice. */
  const val SHORT = 80

  /** Whether [problem] says too much of the cluster's words for one line. Lookout's own words are short by design and do not count. */
  fun long(problem: Txt): Boolean = said(problem).let { it.length > SHORT || '\n' in it.trim() }

  /**
   * [problem] as a notice when it is [long] and the headline is broken or asks for a look; null when
   * it stays a line. What a page under way waits for stays a gray line under its ring: no failure.
   */
  fun notice(problem: Txt?, health: PageHealth?): Notice? {
    if (problem == null || !long(problem)) return null
    val tone =
      when (health) {
        PageHealth.PENDING -> return null
        PageHealth.WARN -> Tone.CAUTION
        PageHealth.FAIL, null -> Tone.CRITICAL
      }
    return saidFailure(txt(R.string.page_problem_said), problem, tone = tone)
  }

  /** The words of [txt] that come from the cluster: its raw parts and text arguments, joined. */
  private fun said(txt: Txt): String =
    when (txt) {
      is Txt.Raw -> txt.value
      is Txt.Join -> txt.parts.joinToString(txt.separator) { said(it) }
      is Txt.Res -> said(txt.args)
      is Txt.Plural -> said(txt.args)
    }

  private fun said(args: List<Any>): String = args.mapNotNull { (it as? Txt)?.let(::said) ?: it as? String }.joinToString(" ")
}
