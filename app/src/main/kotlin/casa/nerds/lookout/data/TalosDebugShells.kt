package casa.nerds.lookout.data

import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.kube.Tty
import casa.nerds.lookout.talos.PullState
import casa.nerds.lookout.talos.TalosDebug
import casa.nerds.lookout.talos.TalosDebugRun
import dev.talos.api.machine.Image
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The debug containers of one cluster's Talos machines: a root shell on a machine through the
 * Talos API, where a privileged pod is not wanted or Kubernetes is down. The Talos API has no
 * dry run. Pulling the image and running the container both pass the [gate], so a read-only
 * cluster refuses them before anything is sent. The pull takes a proof of the device unlock and
 * opens the machine's shell window; the container runs only while that window is open.
 */
class TalosDebugShells(
  private val gate: WriteGate,
  private val target: TalosTarget,
  private val covers: (ExecTarget) -> Boolean,
  private val opened: (ExecTarget, Confirmed) -> Unit,
  private val pulls: suspend (TalosDebugRun) -> Flow<Image.ImageServicePullResponse>,
  private val ttys: suspend (TalosDebugRun, image: String) -> Tty,
  /** Told when the container of a run is gone: what the machine runs changed. */
  private val ended: (TalosDebugRun) -> Unit = {},
) {
  /**
   * Pulls the image of [run] onto [machine] with [proof]: how far the pull is, each time the
   * machine says, the last state holding the name the image is stored under. Once pulled, the
   * machine's shell window opens in the same confirmed operation. Fails in a few words, a
   * refusal naming the role it takes; a run whose address is not [machine]'s pulls nothing.
   */
  fun pull(run: TalosDebugRun, machine: String, proof: Proof?): Flow<PullState> = flow {
    gate.confirmed(proof) { confirmed ->
      gate.send(confirmed)
      target.check(run.node, machine)
      var state = PullState()
      emit(state)
      flow { emitAll(pulls(run)) }
        .catch { throw TxtException(TalosDebug.failure(it)) }
        .collect {
          state = state.fold(it)
          emit(state)
        }
      opened(target(machine), confirmed)
    }
  }

  /**
   * A terminal session in the debug container of [run] on [machine], made from [image] as the
   * pull named it. It connects, and the container is created, when its events are collected.
   * Refused outside the machine's open shell window. The container is removed once the session
   * ends, which [ended] is told.
   */
  suspend fun terminal(run: TalosDebugRun, machine: String, image: String): TerminalSession {
    pass(gate, covers, target(machine))
    return TerminalSession(gate, { covers(target(machine)) }, ttys(run, image)) { ended(run) }
  }

  companion object {
    /** What stands for the container in the place a debug shell is unlocked for: a machine has one such place, and no pod has an empty namespace. */
    const val CONTAINER = "talos-debug"

    /** The place the debug shell of [machine] is unlocked for. */
    fun target(machine: String) = ExecTarget(namespace = "", pod = machine, container = CONTAINER)
  }
}
