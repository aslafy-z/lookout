package casa.nerds.lookout.kube

/** A listener of a Gateway as a route reaches it: its port, whether it speaks HTTPS, and the names it serves (null for any). */
data class GatewayListener(val port: Int?, val https: Boolean, val hostname: String?)

/**
 * The address a browser opens for a host a cluster publishes: the host of an Ingress rule, the
 * hostname of an HTTPRoute, the address of a LoadBalancer Service. Null for what no browser
 * opens: a wildcard, a rule without a host.
 */
object HostUrl {

  /** [host] on its scheme, with [port] when it is not the scheme's own and [path] when it is not the root. A path written as a pattern is left out. */
  fun of(host: String, https: Boolean, port: Int? = null, path: String? = null): String? {
    val name =
      when {
        NAME.matches(host) -> host
        IPV6.matches(host) -> "[$host]"
        else -> return null
      }
    val on = port?.takeIf { it != if (https) 443 else 80 }?.let { ":$it" }.orEmpty()
    val at = path?.takeIf { it != "/" && PATH.matches(it) }.orEmpty()
    return "${if (https) "https" else "http"}://$name$on$at"
  }

  /** A rule of an Ingress: https when one of its [tls] sections, each its list of hosts, covers [host]. A section without hosts covers every host. */
  fun ingress(host: String?, path: String?, tls: List<List<String>>): String? =
    of(host ?: return null, https = tls.any { hosts -> hosts.isEmpty() || hosts.any { covers(it, host) } }, path = path)

  /**
   * A hostname of an HTTPRoute, reached through the first of [listeners] that serves it, an
   * HTTPS one first: its scheme and port. https when none is known to serve it.
   */
  fun route(hostname: String, listeners: List<GatewayListener>): String? {
    val serving = listeners.filter { it.hostname.isNullOrEmpty() || covers(it.hostname, hostname) }
    val listener = serving.firstOrNull { it.https } ?: serving.firstOrNull()
    return of(hostname, listener?.https ?: true, listener?.port)
  }

  /** An address of a LoadBalancer Service on its first [port]: http unless that port is 443. */
  fun loadBalancer(address: String, port: Int?): String? = of(address, https = port == 443, port = port)

  /** Whether [pattern], a host name or a wildcard (`*.example.com`), covers [host]. */
  private fun covers(pattern: String, host: String): Boolean =
    if (pattern.startsWith("*.")) host.endsWith(pattern.drop(1), ignoreCase = true) else pattern.equals(host, ignoreCase = true)

  private const val LABEL = "[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?"

  /** A DNS name or an IPv4 address. */
  private val NAME = Regex("$LABEL(\\.$LABEL)*")

  private val IPV6 = Regex("[0-9A-Fa-f.]*:[0-9A-Fa-f.]*:[0-9A-Fa-f:.]*")

  /** A path a browser takes as it is written: nothing of a regular expression in it. */
  private val PATH = Regex("/[A-Za-z0-9/._~%&=:@,;-]*")
}
