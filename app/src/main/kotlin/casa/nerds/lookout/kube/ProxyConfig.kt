package casa.nerds.lookout.kube

import java.net.URI
import java.net.URLDecoder

/** The kinds of proxy a `proxy-url` names, as client-go takes them. */
enum class ProxyScheme(val defaultPort: Int) {
  HTTP(80),
  HTTPS(443),
  SOCKS5(1080),
}

/**
 * The `proxy-url` of a kubeconfig cluster. [password] is a credential: it stays out of
 * [toString], and [shown] is what a screen may print.
 */
data class ProxyConfig(val scheme: ProxyScheme, val host: String, val port: Int, val user: String? = null, val password: String? = null) {

  /** `host:port`, an IPv6 address in brackets. */
  val address: String
    get() = (if (':' in host) "[$host]" else host) + ":$port"

  /** The URL with the password masked. */
  val shown: String
    get() = scheme.name.lowercase() + "://" + (user?.let { it + (if (password.isNullOrEmpty()) "" else ":$MASK") + "@" } ?: "") + address

  override fun toString() = "ProxyConfig($shown)"

  companion object {
    const val MASK = "•••"

    /** Null for what is not an http, https or socks5 URL with a host, and a port that exists when it names one. The path of the URL is not used. */
    fun parse(url: String): ProxyConfig? {
      val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
      val scheme =
        when (uri.scheme?.lowercase()) {
          "http" -> ProxyScheme.HTTP
          "https" -> ProxyScheme.HTTPS
          // Go, and so kubectl, lets the proxy resolve names under both spellings.
          "socks5", "socks5h" -> ProxyScheme.SOCKS5
          else -> return null
        }
      val host = uri.host?.trim('[', ']')?.takeIf { it.isNotEmpty() } ?: return null
      if (uri.port > 65535) return null
      val login = uri.rawUserInfo?.split(":", limit = 2)
      val user = login?.get(0)?.let(::decode)
      val password = login?.getOrNull(1)?.let(::decode)
      // SOCKS5 carries each of them in a field of 255 bytes at most.
      if (scheme == ProxyScheme.SOCKS5 && listOfNotNull(user, password).any { it.toByteArray().size > 255 }) return null
      return ProxyConfig(scheme, host, if (uri.port > 0) uri.port else scheme.defaultPort, user, password)
    }

    // URLDecoder reads a plus as a space, which a URL only means in a query.
    private fun decode(part: String): String = URLDecoder.decode(part.replace("+", "%2B"), "UTF-8")
  }
}
