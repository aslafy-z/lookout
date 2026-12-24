package casa.nerds.lookout.ui.shell

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeDebug
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** What the connect sheet starts on, and how it reads and shows a shell command. */
object ShellChoice {
  /** The shells offered by name; the first is the one a sheet starts on. */
  val SHELLS = listOf("sh", "bash")

  /** What runs for [shell]: the shell itself in a terminal, where it reads what is typed, and `shell -c` in line mode, where each line is its last argument. */
  fun command(shell: String, terminal: Boolean): List<String> = if (terminal) listOf(shell) else listOf(shell, "-c")

  /** What is told of the mode picked, where a terminal is [available] on this device or not. */
  fun hint(terminal: Boolean, available: Boolean): Txt = txt(if (terminal) R.string.shell_mode_terminal_hint else if (available) R.string.shell_hint else R.string.shell_mode_terminal_missing)

  /** The pod a workload's shell opens in unless another is picked: the first Running and Ready, else the first with a running container. */
  fun pod(pods: List<KubePod>): KubePod? =
    pods.firstOrNull { p -> p.status.phase == "Running" && p.status.containerStatuses.isNotEmpty() && p.status.containerStatuses.all { it.ready } }
      ?: pods.firstOrNull { it.runningContainers.isNotEmpty() }
      ?: pods.firstOrNull()

  /** Every regular container of [pod], as its spec names them, then its sidecars that run. */
  fun containers(pod: KubePod): List<String> {
    val sidecars = pod.spec.sidecars.toSet()
    return pod.spec.containers.map { it.name }.ifEmpty { pod.status.containerStatuses.map { it.name } } + pod.runningContainers.filter { it in sidecars }
  }

  /** The debug containers Lookout added to [pod] that run now: a shell opens in one directly. */
  fun debugContainers(pod: KubePod): List<String> {
    val running = pod.status.ephemeralContainerStatuses.filter { it.state.running != null }.map { it.name }.toSet()
    return pod.spec.ephemeralContainers.map { it.name }.filter { it.startsWith(KubeDebug.NAME_PREFIX) && it in running }
  }

  /** [wanted] when [pod] has it (a running debug container counts), else its first running container, else its first. */
  fun container(pod: KubePod, wanted: String?): String? {
    val names = containers(pod) + debugContainers(pod)
    return wanted?.takeIf { it in names } ?: pod.runningContainers.firstOrNull() ?: names.firstOrNull()
  }

  /** A typed shell command as arguments, split on spaces. */
  fun argv(typed: String): List<String> = typed.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

  /** The exact arguments that run: [argv], and in line mode [line], standing for what is typed. */
  fun show(argv: List<String>, line: String?): String = (argv + listOfNotNull(line)).joinToString(", ", "[", "]") { "\"$it\"" }
}
