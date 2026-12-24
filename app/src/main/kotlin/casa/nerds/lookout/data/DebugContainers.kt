package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeDebug
import casa.nerds.lookout.kube.Sent

/**
 * The debug containers of one cluster: a way to a shell next to a container whose image has
 * none. Adding one is a write like any other, checked first with a server-side dry run and
 * refused, dry run included, on a read-only cluster. It cannot be undone. A target whose
 * container is empty stands for the pod alone, when none of its containers runs.
 */
class DebugContainers(private val gate: WriteGate, private val opened: (ExecTarget, Confirmed) -> Unit, private val debug: suspend () -> KubeDebug) {

  /** The debug container Lookout added next to [target]'s container that runs now, if there is one. */
  suspend fun running(target: ExecTarget): String? = debug().running(target.namespace, target.pod, target.next)

  /**
   * Adds the debug container [name] running [image] next to [target]'s container, or with
   * [dryRun] has the API server check that it would. An addition is sent only with [proof],
   * and opens the shell window of the new container in the same confirmed operation.
   */
  suspend fun add(target: ExecTarget, name: String, image: String, dryRun: Boolean, proof: Proof?): Sent =
    if (dryRun) gate.write(dryRun = true, proof = null) { debug().add(target.namespace, target.pod, target.next, name, image, dryRun = true) }
    else
      gate.confirmed(proof) { confirmed ->
        gate.send(confirmed)
        debug().add(target.namespace, target.pod, target.next, name, image, dryRun = false).also { opened(target.copy(container = name), confirmed) }
      }

  /** Returns once the debug container [name] of [target]'s pod runs, or fails with why it does not. */
  suspend fun awaitRunning(target: ExecTarget, name: String) = debug().awaitRunning(target.namespace, target.pod, name)

  /** The container a debug container goes next to, null for the pod alone. */
  private val ExecTarget.next: String?
    get() = container.ifEmpty { null }
}
