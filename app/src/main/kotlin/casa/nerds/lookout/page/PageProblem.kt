package casa.nerds.lookout.page

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * The state of an object in trouble as the page draws it (docs/ui.md, "A page", rule 5): one
 * card, the state as its title and what is wrong under it.
 */
object PageProblem {
  /** The most characters of the cluster's words a card shows as they are; past it, or on a second line, it starts them and holds the whole under its details. */
  const val SHORT = 80

  /** Whether [problem] says too much of the cluster's words for a sentence. Lookout's own words are short by design and do not count. */
  fun long(problem: Txt): Boolean = said(problem).let { it.length > SHORT || '\n' in it.trim() }

  /**
   * The card of an object whose state is [headline] and whose trouble is [problem], [since] then:
   * red when [health] is broken, amber when it asks for a look. Null when the object is as
   * expected, and when it is under way, whose state stays a headline. [said] is what the cluster
   * wrote, the problem itself unless given: when it is [long], the details keep it whole and the body
   * starts at the cause ([Causes]). [found] is what Lookout found out of it, its way out included:
   * always whole, and the body alone when what the cluster wrote is long.
   */
  fun card(headline: Txt?, problem: Txt?, health: PageHealth?, since: Instant? = null, found: Txt? = null, said: Txt? = withoutAge(problem, since)): Notice? {
    val tone =
      when (health) {
        PageHealth.PENDING -> return null
        PageHealth.WARN -> Tone.CAUTION
        PageHealth.FAIL -> Tone.CRITICAL
        null -> if (problem == null) return null else Tone.CRITICAL
      }
    val whole = said?.let { withoutState(it, headline) }?.takeIf(::long)
    val body = withoutAge(problem, since)?.let { withoutState(it, headline) }
    return Notice(
      Cause.FAILED,
      headline ?: txt(R.string.page_problem_said),
      if (whole == null) joined("\n", body, found) else found ?: body?.let { Causes.of(it) },
      whole,
      tone = tone,
      recovery = Recovery.PERSON,
      scope = Scope.STATE,
      fixes = listOf(Fix.MEMORY_LIMIT, Fix.CRASH_LOG, Fix.RESOURCES),
      excerpt = whole != null && found == null,
      since = since,
    )
  }

  /** [problem] without the state it starts with when the title says it: "Creating: Unready resources" under "Creating". */
  private fun withoutState(problem: Txt, headline: Txt?): Txt {
    if (problem !is Txt.Raw || headline !is Txt.Raw || !problem.value.startsWith(headline.value + ": ")) return problem
    return raw(problem.value.removePrefix(headline.value + ": "))
  }

  /** [problem] without its line that only says for how long, which stands beside the title when the card knows [since] when. */
  private fun withoutAge(problem: Txt?, since: Instant?): Txt? =
    when {
      since == null -> problem
      ages(problem) -> null
      problem is Txt.Join && ages(problem.parts.firstOrNull()) -> problem.parts.drop(1).joined(problem.separator)
      else -> problem
    }

  private fun ages(line: Txt?): Boolean = line is Txt.Res && (line.id == R.string.object_not_ready_for || line.id == R.string.object_starting_for)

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
