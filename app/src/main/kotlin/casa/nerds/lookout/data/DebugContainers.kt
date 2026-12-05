package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeDebug
import casa.nerds.lookout.kube.Sent

/**
 * The debug containers of one cluster: a way to a shell next to a container whose image has
 * none. Adding one is a write like any other, checked first with a server-side dry run and
 * refused, dry run included, on a read-only cluster. It cannot be undone.
 */
class DebugContainers(private val gate: WriteGate, private val debug: suspend () -> KubeDebug) {

  /** The debug container Lookout added next to [target]'s container that runs now, if there is one. */
  suspend fun running(target: ExecTarget): String? = debug().running(target.namespace, target.pod, target.container)

  /** Adds the debug container [name] running [image] next to [target]'s container, or with [dryRun] has the API server check that it would. */
  suspend fun add(target: ExecTarget, name: String, image: String, dryRun: Boolean): Sent = gate.pass { debug().add(target.namespace, target.pod, target.container, name, image, dryRun) }

  /** Returns once the debug container [name] of [target]'s pod runs, or fails with why it does not. */
  suspend fun awaitRunning(target: ExecTarget, name: String) = debug().awaitRunning(target.namespace, target.pod, name)
}
