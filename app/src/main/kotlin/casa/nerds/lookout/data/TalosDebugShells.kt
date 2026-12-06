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
 * cluster refuses them before anything is sent.
 */
class TalosDebugShells(
  private val gate: WriteGate,
  private val pulls: suspend (TalosDebugRun) -> Flow<Image.ImageServicePullResponse>,
  private val ttys: suspend (TalosDebugRun, image: String) -> Tty,
) {
  /**
   * Pulls the image of [run] onto its machine: how far the pull is, each time the machine says,
   * the last state holding the name the image is stored under. Fails in a few words, a refusal
   * naming the role it takes.
   */
  fun pull(run: TalosDebugRun): Flow<PullState> = flow {
    gate.check()
    var state = PullState()
    emit(state)
    flow { emitAll(pulls(run)) }
      .catch { throw TxtException(TalosDebug.failure(it)) }
      .collect {
        state = state.fold(it)
        emit(state)
      }
  }

  /**
   * A terminal session in the debug container of [run], made from [image] as the pull named
   * it. It connects, and the container is created, when its events are collected.
   */
  suspend fun terminal(run: TalosDebugRun, image: String): TerminalSession {
    gate.check()
    return TerminalSession(gate, ttys(run, image))
  }

  companion object {
    /** What stands for the container in the place a debug shell is unlocked for: a machine has one such place, and no pod has an empty namespace. */
    const val CONTAINER = "talos-debug"

    /** The place the debug shell of [machine] is unlocked for. */
    fun target(machine: String) = ExecTarget(namespace = "", pod = machine, container = CONTAINER)
  }
}
