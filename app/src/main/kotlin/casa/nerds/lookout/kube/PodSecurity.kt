package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** Pod Security, the check of the API server that refuses the pods which ask for more rights than the level of their namespace gives. */
internal object PodSecurity {
  private val REFUSED = Regex("""violates PodSecurity "([^":]+)(?::([^"]+))?": (.+)""")

  /** A detail that writes a reason again as the field to set: `runAsNonRoot != true (container "web" must set securityContext.runAsNonRoot=true)`. */
  private val AS_FIELD = Regex("must (not )?set ")

  private const val LABEL = "pod-security.kubernetes.io/"

  /**
   * [cause] with only the level and the reasons, when it is a refusal by Pod Security: the whole of it
   * takes a line per reason and container. The details that say more than their reason stay, as
   * `hostPath volumes (volume "data")`.
   */
  fun short(cause: String): String {
    val (level, version, reasons) = REFUSED.matchEntire(cause)?.destructured ?: return cause
    return "PodSecurity ${versioned(level, version)}: ${split(reasons).joinToString { r -> if (AS_FIELD.containsMatchIn(r)) r.substringBefore(" (") else r }}"
  }

  /** What [namespace] enforces, and the level it only warns of when that is another; null when its labels say neither: the default of the API server then holds. */
  fun levels(namespace: JsonObject): Txt? {
    val labels = (namespace.at("metadata", "labels") as? JsonObject).orEmpty()
    fun level(mode: String) = labels[LABEL + mode]?.text()?.let { versioned(it, labels[LABEL + mode + "-version"]?.text().orEmpty()) }
    val enforced = level("enforce")
    return listOfNotNull(enforced?.let(::raw), level("warn")?.takeIf { it != enforced }?.let { txt(R.string.pod_security_warns, it) }).takeIf { it.isNotEmpty() }?.joined(" · ")
  }

  private fun versioned(level: String, version: String): String = if (version.isEmpty() || version == "latest") level else "$level $version"

  /** The reasons in [said], which commas part, as they do inside the detail of one, in parentheses. */
  private fun split(said: String): List<String> {
    val reasons = mutableListOf(StringBuilder())
    var depth = 0
    for (c in said) {
      if (c == '(') depth++ else if (c == ')') depth--
      if (c == ',' && depth == 0) reasons += StringBuilder() else reasons.last().append(c)
    }
    return reasons.map { it.trim().toString() }.filter { it.isNotEmpty() }
  }
}
