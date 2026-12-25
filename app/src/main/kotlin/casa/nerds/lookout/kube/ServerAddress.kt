package casa.nerds.lookout.kube

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The address of an API server, as a kubeconfig or a person writes it. */
object ServerAddress {
  /**
   * [text] as Lookout asks it, without the slash at its end, or null when it is no address. One
   * with no scheme is taken as `https://`: the credentials never go over plain HTTP.
   */
  fun of(text: String): String? {
    val written = text.trim()
    val whole = if ("://" in written) written else "https://$written"
    return whole.trimEnd('/').takeIf { whole.toHttpUrlOrNull() != null }
  }

  /** Whether [address] is plain HTTP to another machine, which Android does not let through (`network_security_config.xml`). */
  fun plain(address: String): Boolean = address.toHttpUrlOrNull()?.let { !it.isHttps && it.host !in LOOPBACK } == true

  /** [text] as a person gives it for a cluster: as [of], and null for [plain] HTTP too. */
  fun typed(text: String): String? = of(text)?.takeUnless(::plain)

  /** The host of [address], without the brackets of an IPv6 one. */
  fun host(address: String): String? = address.toHttpUrlOrNull()?.host

  /** Whether [address] is the very device that asks: its loopback, or a name Docker Desktop gives to the computer it runs on. */
  fun here(address: String): Boolean {
    val host = host(address) ?: return false
    return host in HERE || host.endsWith(".localhost") || (host.startsWith("127.") && host.all { it.isDigit() || it == '.' })
  }

  private val LOOPBACK = setOf("localhost", "127.0.0.1")

  private val HERE = setOf("localhost", "::1", "0.0.0.0", "::", "kubernetes.docker.internal", "host.docker.internal")
}
