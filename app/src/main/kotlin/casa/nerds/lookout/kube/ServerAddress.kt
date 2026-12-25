package casa.nerds.lookout.kube

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The address of an API server, as a kubeconfig writes it. */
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

  private val LOOPBACK = setOf("localhost", "127.0.0.1")
}
