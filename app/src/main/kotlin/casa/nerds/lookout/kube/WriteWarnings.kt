package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** What the API server warns of as it takes a change: it refuses nothing, and `kubectl` prints it. */
object WriteWarnings {
  /** The code, the agent and the quoted words of a warning; the date that may follow has no code before it. */
  private val WARNING = Regex("""\b\d{3} \S+ "((?:[^"\\]|\\.)*)"""")

  private val ESCAPED = Regex("""\\(.)""")

  /** How Pod Security starts what it says of the pods a workload asks for. */
  private const val POD_SECURITY = "would violate PodSecurity"

  /** The words of the `Warning` [headers] of an answer. */
  fun of(headers: List<String>): List<String> = headers.flatMap { h -> WARNING.findAll(h).map { ESCAPED.replace(it.groupValues[1], "$1") } }

  /**
   * What the check of [action] says of [warnings]; null without one. What Pod Security says of
   * the pods is told when the change may give them other rights, as it comes with every change
   * of their workload.
   */
  fun told(action: WriteAction, warnings: List<String>): Txt? {
    val rights = action is WriteAction.Create || action is WriteAction.EditYaml
    val said = warnings.distinct().filter { rights || !it.startsWith(POD_SECURITY) }
    return said.map { txt(R.string.write_warned, it) }.takeIf { it.isNotEmpty() }?.joined("\n")
  }

  /** The warnings of the answers to the requests sent in its context. */
  internal class Heard : AbstractCoroutineContextElement(Heard) {
    val said = ConcurrentLinkedQueue<String>()

    companion object Key : CoroutineContext.Key<Heard>
  }
}
