package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt

/** What is wrong with an object, and whether it already fails ([failing]) or is about to. */
data class Trouble(val message: Txt, val failing: Boolean) {
  /** The state its page carries, the severity Now gives it. */
  val health: PageHealth
    get() = if (failing) PageHealth.FAIL else PageHealth.WARN
}
