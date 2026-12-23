package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/**
 * What an edit form was filled from, while the page goes on reading the object under it. [base]
 * is the mark ([casa.nerds.lookout.kube.ObjectEdits.mark]) of what the object held where the form
 * writes when the form took its value; [touched] whether the person typed or picked something
 * since: a form says nothing against what it was opened with. "live" is the mark of the object now.
 */
@Stable
class FormHold(base: String, touched: Boolean = false) {
  var base by mutableStateOf(base)
    private set

  var touched by mutableStateOf(touched)

  /** The form took its value, or the place it writes to, from the object as [live] marks it. */
  fun take(live: String) {
    base = live
  }

  private fun moved(live: String) = live != base

  /** Somebody else changed the value before anything was typed: the form follows the cluster. */
  fun follows(live: String): Boolean = moved(live) && !touched

  /** Somebody else changed the value under what the person typed: they start over from it or keep their own. */
  fun asks(live: String): Boolean = moved(live) && touched

  /** Whether an edit may go to its review: over a value that moved, it would undo that change without a word. */
  fun reviewable(live: String): Boolean = !moved(live)

  companion object {
    val Saver: Saver<FormHold, Any> = listSaver({ listOf(it.base, it.touched) }, { FormHold(it[0] as String, it[1] as Boolean) })
  }
}
