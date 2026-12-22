package casa.nerds.lookout.text

import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException

/**
 * The regular expressions that come from outside: a filter as typed, a matcher of Alertmanager, the
 * pattern of a field in a CRD. They are read as RE2 does, whose time grows with the text and no
 * more: Android's own engine can take minutes on one short line and cannot be stopped. Go reads
 * them so too, hence Alertmanager and the API server.
 */
object Expressions {
  /** [text] as an expression; null when it is none, one that looks around or back at what it matched included. */
  fun of(text: String, ignoreCase: Boolean = false): Pattern? =
    try {
      Pattern.compile(text, if (ignoreCase) Pattern.CASE_INSENSITIVE else 0)
    } catch (_: PatternSyntaxException) {
      null
    }
}
