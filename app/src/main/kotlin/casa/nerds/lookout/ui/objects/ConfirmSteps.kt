package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.Unlocked
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.ScaleMovedException
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.Txt

/**
 * The order [ConfirmWrite] keeps: each version of the change is checked with a dry run, which
 * needs no unlock; on the person's go the device [unlock] comes first, and only its proof goes
 * with the change, sent once. A refused or abandoned unlock sends nothing.
 */
internal class ConfirmSteps(private val write: suspend (WriteAction, dryRun: Boolean, Proof?) -> Sent, private val unlock: suspend (WriteAction) -> Unlocked) {
  suspend fun check(action: WriteAction): Sent = write(action, true, null)

  suspend fun send(action: WriteAction): Sent = write(action, false, unlock(action))
}

/** Whether the sheet may send [action]: its dry run [passed], no request is out ([busy]), and it changes something. */
internal fun canSend(action: WriteAction, passed: Boolean, busy: Boolean): Boolean = !busy && passed && !unmoved(action) && asksOf(action) == null

/** What the person has still to pick in the sheet of [action]; null for nothing. */
internal fun asksOf(action: WriteAction): Txt? = (action as? ModuleWrite)?.asks

/** Whether [action] is a scale or a range still at the counts the sheet opened with: nothing to send yet. */
internal fun unmoved(action: WriteAction): Boolean =
  when (action) {
    is WriteAction.Scale -> action.to == action.from
    is WriteAction.AutoscalerRange -> action.min == action.fromMin && action.max == action.fromMax
    else -> false
  }

/**
 * [action] again from what the cluster has when [e] says it is not what the page read: a scale
 * starts again at the live count, so the person picks the new one from what runs, and the change
 * of an integration gives the one to ask for [instead][ModuleWrite.instead].
 */
internal fun rebased(action: WriteAction, e: Throwable): WriteAction? =
  when {
    action is WriteAction.Scale && e is ScaleMovedException -> action.copy(from = e.live, to = e.live)
    action is ModuleWrite -> action.instead(e)
    else -> null
  }
