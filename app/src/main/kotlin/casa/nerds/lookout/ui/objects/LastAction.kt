package casa.nerds.lookout.ui.objects

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.Made
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/**
 * What the last action of a page answered, for its action bar. The view model of the page holds
 * it, so what an answer names can be opened and left with the answer still there.
 */
@Stable
class LastAction {
  var notice: Notice? by mutableStateOf(null)
    private set

  /** The object it created, which the bar opens. */
  var made: Made? by mutableStateOf(null)
    private set

  /** The PodDisruptionBudget that holds what a drain left, which the notice opens. */
  var heldBy: Ref? by mutableStateOf(null)
    private set

  /** Counts the answers, for [until] to know its own. */
  private var answers = 0

  /** Whether the end of what [notice] tells is still awaited. */
  private var awaited = false

  /** Whether another page has the screen. */
  private var away = false

  fun told(notice: Notice?, made: Made? = null, heldBy: Ref? = null) {
    answers++
    awaited = false
    this.notice = notice
    this.made = made
    this.heldBy = heldBy
  }

  /**
   * A change of the workload [name] was accepted, and its pods may start again: it is sent, in
   * gray, until [rolls] has read the workload after it. A rollout then has its block to tell the
   * rest; without one the change is over, as [done] says.
   */
  suspend fun sent(name: String, done: String, rolls: suspend () -> Boolean) =
    until(ActionNotices.info(txt(R.string.write_sent, name))) { if (rolls()) null else ActionNotices.done(raw(done)) }

  /** Tells [said] of what was accepted and still runs, which created [made], then how far it is, as [end] says on its way, and how it ended, as [end] gives it. A newer answer stays. */
  suspend fun until(said: Notice, made: Made? = null, end: suspend (on: (Txt) -> Unit) -> Notice?) {
    told(said, made)
    awaited = true
    val mine = answers
    val ended = end { if (answers == mine) notice = ActionNotices.info(it) }
    if (answers != mine) return
    told(ended, made)
    if (away) forget()
  }

  /** The page has the screen. */
  fun shown() {
    away = false
  }

  /** Another page took the screen: an answer that asks for nothing is not told again on the way back, one whose end is awaited is. */
  fun left() {
    away = true
    if (!awaited) forget()
  }

  private fun forget() {
    val tone = notice?.tone ?: return
    if (made == null && heldBy == null && (tone == Tone.POSITIVE || tone == Tone.NEUTRAL)) told(null)
  }
}
