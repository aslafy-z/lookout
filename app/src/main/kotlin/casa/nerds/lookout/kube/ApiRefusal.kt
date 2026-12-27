package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * What the API server refused an app, from the line its log has for it:
 * `pods is forbidden: User "system:serviceaccount:shop:web" cannot list resource "pods" in API
 * group "" in the namespace "shop"`, or `at the cluster scope`, or `cannot get path "/metrics"`.
 */
object ApiRefusal {
  private val REFUSED =
    Regex("""User "system:serviceaccount:[^":]+:([^"]+)" cannot (\S+) (?:resource "([^"]+)" in API group "([^"]*)"|path "([^"]+)")(?: in the namespace "([^"]+)")?""")

  /** The [line] in a few words: which account may not do what, and where; null when it tells of no such refusal. */
  fun words(line: String): Txt? {
    // A log in JSON, or an error in a field of one in key=value, writes the quotes escaped.
    val (account, verb, resource, group, path, namespace) = REFUSED.find(line.replace("\\\"", "\""))?.destructured ?: return null
    val what = if (group.isEmpty()) resource else "$resource.$group"
    return when {
      path.isNotEmpty() -> txt(R.string.pod_refused, account, verb, path)
      namespace.isEmpty() -> txt(R.string.pod_refused_wide, account, verb, what)
      else -> txt(R.string.pod_refused_in, account, verb, what, namespace)
    }
  }
}
