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

  fun told(notice: Notice?, made: Made? = null, heldBy: Ref? = null) {
    this.notice = notice
    this.made = made
    this.heldBy = heldBy
  }

  /**
   * A change of the workload [name] was accepted, and its pods may start again: it is sent, in
   * gray, until [rolls] has read the workload after it. A rollout then has its block to tell the
   * rest; without one the change is over, as [done] says. A newer answer stays.
   */
  suspend fun sent(name: String, done: String, rolls: suspend () -> Boolean) {
    val said = ActionNotices.info(txt(R.string.write_sent, name))
    told(said)
    val rolling = rolls()
    if (notice === said) told(if (rolling) null else ActionNotices.done(raw(done)))
  }

  /** Another page took the screen: an answer that asks for nothing is not told again on the way back. */
  fun left() {
    val tone = notice?.tone ?: return
    if (made == null && heldBy == null && (tone == Tone.POSITIVE || tone == Tone.NEUTRAL)) told(null)
  }
}
