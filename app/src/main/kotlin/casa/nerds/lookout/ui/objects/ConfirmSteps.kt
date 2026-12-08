package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.Unlocked
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction

/**
 * The order [ConfirmWrite] keeps: each version of the change is checked with a dry run, which
 * needs no unlock; on the person's go the device [unlock] comes first, and only its proof goes
 * with the change, sent once. A refused or abandoned unlock sends nothing.
 */
internal class ConfirmSteps(private val write: suspend (WriteAction, dryRun: Boolean, Proof?) -> Sent, private val unlock: suspend (WriteAction) -> Unlocked) {
  suspend fun check(action: WriteAction): Sent = write(action, true, null)

  suspend fun send(action: WriteAction): Sent = write(action, false, unlock(action))
}

/** Whether the sheet may send [action]: its dry run [passed], no request is out ([busy]), and a scale or a range changes something. */
internal fun canSend(action: WriteAction, passed: Boolean, busy: Boolean): Boolean =
  !busy && passed && !(action is WriteAction.Scale && action.to == action.from) && !(action is WriteAction.AutoscalerRange && action.min == action.fromMin && action.max == action.fromMax)
