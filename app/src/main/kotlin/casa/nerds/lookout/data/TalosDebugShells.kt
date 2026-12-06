package casa.nerds.lookout.data

import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.kube.Tty
import casa.nerds.lookout.talos.PullState
import casa.nerds.lookout.talos.TalosDebug
import casa.nerds.lookout.talos.TalosDebugRun
import dev.talos.api.machine.Image
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The debug containers of one cluster's Talos machines: a root shell on a machine through the
 * Talos API, where a privileged pod is not wanted or Kubernetes is down. The Talos API has no
 * dry run. Pulling the image and running the container both pass the [gate], so a read-only
 * cluster refuses them before anything is sent, and each run leaves a record in the [journal].
 */
class TalosDebugShells(
  private val cluster: String,
  private val gate: WriteGate,
  private val journal: ExecJournal,
  private val pulls: suspend (TalosDebugRun) -> Flow<Image.ImageServicePullResponse>,
  private val ttys: suspend (TalosDebugRun, image: String) -> Tty,
  private val clock: () -> Long = System::currentTimeMillis,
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
   * A terminal session in the debug container of [run] on the machine named [machine], made from
   * [image] as the pull named it. It connects, and the container is created, when its events are
   * collected.
   */
  suspend fun terminal(machine: String, run: TalosDebugRun, image: String): TerminalSession {
    gate.check()
    val tty = ttys(run, image)
    val record =
      ExecRecord(UUID.randomUUID().toString(), clock(), cluster, namespace = "", pod = "", container = "", run.args, ExecRecord.MODE_TERMINAL, node = machine, talosDebug = TalosDebugNote(image, run.profile.name))
    journal.put(record)
    return TerminalSession(record, gate, journal, tty, clock)
  }

  companion object {
    /** What stands for the container in the place a debug shell is unlocked for: a machine has one such place, and no pod has an empty namespace. */
    const val CONTAINER = "talos-debug"

    /** The place the debug shell of [machine] is unlocked for. */
    fun target(machine: String) = ExecTarget(namespace = "", pod = machine, container = CONTAINER)
  }
}
