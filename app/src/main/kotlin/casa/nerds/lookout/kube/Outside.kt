package casa.nerds.lookout.kube

/**
 * An address outside the cluster, as it is typed or pasted: a name or an IP address, [host], and
 * the TCP [port]. [machine] says whether it is the address of a machine of the cluster, null
 * when that is not known.
 */
data class Outside(val host: String, val port: Int, val machine: Boolean? = null) {
  val isIp: Boolean
    get() = isIp(host)

  /** Whether Cilium takes this name for [pattern], where `*` stands for any part of one label; null for a `**.`, which older versions read as a `*`. */
  fun isNamed(pattern: String): Boolean? {
    val asked = pattern.trim().lowercase().removeSuffix(".")
    if (asked == "*") return true
    val labels = host.split('.')
    val of = asked.split('.')
    if (of.first() == "**" && labels.size > of.size) return if (labels.takeLast(of.size - 1).zip(of.drop(1)).all { (label, glob) -> covers(glob, label) }) null else false
    return labels.size == of.size && labels.zip(of).all { (label, glob) -> covers(glob, label) }
  }

  companion object {
    private const val HTTP = 80
    private const val HTTPS = 443
    private val PORTS = 1..65535
    private val LABEL = Regex("[a-z0-9_](?:[a-z0-9_-]{0,61}[a-z0-9_])?")

    /** The address [typed] says, alone, with its port or as a link; null for what is none, and for the name of a Service. */
    fun of(typed: String): Outside? {
      val text = IpRange.plain(typed.trim().lowercase())
      val scheme = text.substringBefore("://", "")
      val place = text.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
      val bare = place.count { it == ':' } > 1 && !place.startsWith("[")
      val host = (if (place.startsWith("[")) place.substring(1).substringBefore(']') else if (bare) place else place.substringBefore(':')).removeSuffix(".")
      val after = if (place.startsWith("[")) place.substringAfter(']', "") else if (bare) "" else place.removePrefix(place.substringBefore(':'))
      val port = if (after.isEmpty()) (if (scheme == "http") HTTP else HTTPS) else after.removePrefix(":").toIntOrNull()?.takeIf { it in PORTS } ?: return null
      return Outside(host, port).takeIf { isIp(host) || isName(host) }
    }

    fun isIp(text: String): Boolean = IpRange.holds(text, text) == true && '/' !in text

    private fun isName(host: String): Boolean {
      val labels = host.split('.')
      return labels.size > 1 && labels.all(LABEL::matches) && labels.last().any { it.isLetter() } && "svc" !in labels.drop(1) && !host.endsWith(".cluster.local")
    }

    /** Whether [glob] covers the whole of [label], which is read once from left to right. */
    private fun covers(glob: String, label: String): Boolean {
      val parts = glob.split('*')
      if (parts.size == 1) return label == glob
      if (!label.startsWith(parts.first()) || label.length < parts.first().length + parts.last().length || !label.endsWith(parts.last())) return false
      var from = parts.first().length
      val end = label.length - parts.last().length
      for (part in parts.subList(1, parts.size - 1)) {
        val at = label.indexOf(part, from)
        if (at < 0 || at + part.length > end) return false
        from = at + part.length
      }
      return true
    }
  }
}
