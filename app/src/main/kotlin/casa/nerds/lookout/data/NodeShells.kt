package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeNodeShell
import casa.nerds.lookout.kube.Sent

/**
 * The node shell pods of one cluster: a privileged pod on a node, for a shell on the machine
 * itself. Creating one is a write like any other, checked first with a server-side dry run and
 * refused, dry run included, on a read-only cluster. Deleting one is
 * [casa.nerds.lookout.kube.WriteAction.DeleteNodeShell].
 */
class NodeShells(private val gate: WriteGate, private val opened: (ExecTarget, Confirmed) -> Unit, private val shell: suspend () -> KubeNodeShell) {

  /**
   * Creates the pod [name] in [namespace] on [node] running [image], or with [dryRun] has the
   * API server check that it would. A creation is sent only with [proof], and opens the shell
   * window of the new pod in the same confirmed operation.
   */
  suspend fun create(namespace: String, name: String, node: String, image: String, dryRun: Boolean, proof: Proof?): Sent =
    if (dryRun) gate.write(dryRun = true, proof = null) { shell().create(namespace, name, node, image, dryRun = true) }
    else
      gate.confirmed(proof) { confirmed ->
        gate.send(confirmed)
        shell().create(namespace, name, node, image, dryRun = false).also { opened(ExecTarget(namespace, name, KubeNodeShell.CONTAINER), confirmed) }
      }

  /** Returns once the pod [name] of [namespace] runs, or fails with why it does not. */
  suspend fun awaitRunning(namespace: String, name: String) = shell().awaitRunning(namespace, name)
}
