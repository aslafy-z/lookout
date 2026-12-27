package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** The one form in which a role that may not do something is told, for a read as for a change: the verb, then the resource. */
internal object RoleRefusal {
  private val MAY_NOT = Regex("""cannot (\w+) resource "([^"]+)"(?:[^"]*"[^"]*")?(?: in the namespace "([^"]+)")?""")

  /** What the API server's 403 [said] the role may not do; null when it names no verb and resource (a policy, a quota, a namespace being deleted). */
  fun told(said: String?): Txt? {
    val (verb, resource, namespace) = said?.let(MAY_NOT::find)?.destructured ?: return null
    return if (namespace.isEmpty()) txt(R.string.role_may_not, verb, resource) else txt(R.string.role_may_not_in, verb, resource, namespace)
  }

  /** The list of [what] is refused wherever Lookout looks. */
  fun list(what: Listed): Txt = txt(R.string.role_may_not, "list", what.resource)
}
