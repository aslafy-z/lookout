package casa.nerds.lookout.data

/** The addresses only a private network reaches: from elsewhere, a VPN is the way to them. */
object PrivateAddress {
  /** The address a failed connection names after its "to": the one after its "from" is the phone's. */
  private val DIALED = Regex("""connect to [^\s/]*/\[?(\d+(?:\.\d+){3}|[0-9A-Fa-f:]+)""")

  /** The host of a URL, without its brackets, its user or its port. */
  private val HOST = Regex("""^\w+://(?:[^/@]*@)?\[?([^/\]]+?)\]?(?::\d+)?(?:/.*)?$""")

  /** Whether a call that failed with [said] was for a private address: the one it names, else the one of [server]. */
  fun dialed(said: String, server: String?): Boolean =
    (DIALED.find(said) ?: server?.let(HOST::find))?.let { isPrivate(it.groupValues[1]) } == true

  /** RFC 1918, the shared range that Tailscale and carriers use (100.64.0.0/10), and the local range of IPv6 (fc00::/7). */
  fun isPrivate(address: String): Boolean {
    if (':' in address) return address.lowercase().let { it.startsWith("fc") || it.startsWith("fd") }
    val parts = address.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4) return false
    val (a, b) = parts
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
  }
}
