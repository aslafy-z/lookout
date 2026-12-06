package casa.nerds.lookout.oidc

import java.util.Base64

/** Which grant a kubeconfig asks for with `--grant-type`. */
enum class GrantChoice {
  /** The device grant when the issuer has it, the authorization code flow otherwise. */
  AUTO,
  AUTHCODE,
}

/** How a kubeconfig user signs in with OpenID Connect, read from the arguments of its kubelogin exec plugin. */
data class OidcConfig(
  val issuer: String,
  val clientId: String,
  val clientSecret: String? = null,
  /** Asked for on top of `openid`. A refresh token comes with `offline_access` at most issuers. */
  val extraScopes: List<String> = emptyList(),
  /** A CA of the issuer's certificate, trusted next to the system ones. */
  val caPem: String? = null,
  val insecureSkipTlsVerify: Boolean = false,
  val grant: GrantChoice = GrantChoice.AUTO,
  /** The loopback ports the redirect of the authorization code flow may use, in order. */
  val redirectPorts: List<Int> = DEFAULT_REDIRECT_PORTS,
) {
  val scopes: List<String>
    get() = (listOf("openid") + extraScopes).distinct()

  override fun toString() = "OidcConfig(issuer=$issuer, clientId=$clientId, <redacted>)"

  companion object {
    /** The ports kubelogin listens on, which a client registered for it accepts as `http://localhost:<port>`. */
    val DEFAULT_REDIRECT_PORTS = listOf(8000, 18000)
  }
}

/** What an exec user of a kubeconfig is, as far as signing in on a phone goes. */
sealed interface ExecUser {
  /** Another plugin than kubelogin. */
  data object Other : ExecUser

  data class Oidc(val config: OidcConfig) : ExecUser

  /** kubelogin, with arguments Lookout cannot sign in from; [reason] ends a sentence that names the user. */
  data class Unusable(val reason: String) : ExecUser
}

/**
 * Recognizes the kubelogin exec plugin (`kubectl oidc-login get-token`, `kubelogin get-token`,
 * `kubectl-oidc_login get-token`) and reads its `--oidc-*` arguments.
 */
object KubeloginExec {

  fun parse(command: String, args: List<String>): ExecUser {
    val program = command.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".exe")
    val rest =
      when {
        program == "kubectl" && args.take(2) == listOf("oidc-login", "get-token") -> args.drop(2)
        program in setOf("kubelogin", "kubectl-oidc_login") && args.firstOrNull() == "get-token" -> args.drop(1)
        else -> return ExecUser.Other
      }
    val flags = flags(rest)
    fun one(name: String) = flags[name]?.lastOrNull()?.takeIf { it.isNotEmpty() }
    fun on(name: String) = flags[name]?.lastOrNull().let { it != null && it != "false" }

    // Azure's kubelogin shares the name and has none of these.
    val issuer = one("oidc-issuer-url") ?: return ExecUser.Unusable("runs kubelogin without --oidc-issuer-url")
    val clientId = one("oidc-client-id") ?: return ExecUser.Unusable("runs kubelogin without --oidc-client-id")
    if (!issuer.startsWith("https://")) return ExecUser.Unusable("has an OIDC issuer that is not an https URL")
    if (one("certificate-authority") != null && one("certificate-authority-data") == null) {
      return ExecUser.Unusable("points at the issuer's CA file on disk; pass it as --certificate-authority-data")
    }
    // The MIME decoder skips what is not base64, so the text it gives is what tells a certificate from garbage.
    val ca = one("certificate-authority-data")?.let { runCatching { Base64.getMimeDecoder().decode(it).decodeToString() }.getOrDefault("") }
    if (ca != null && "-----BEGIN CERTIFICATE-----" !in ca) return ExecUser.Unusable("has a --certificate-authority-data that is not a base64 PEM certificate")
    val ports = flags["listen-address"].orEmpty().mapNotNull { it.substringAfterLast(':').toIntOrNull()?.takeIf { p -> p in 1..65535 } }
    return ExecUser.Oidc(
      OidcConfig(
        issuer = issuer.trimEnd('/'),
        clientId = clientId,
        clientSecret = one("oidc-client-secret"),
        extraScopes = flags["oidc-extra-scope"].orEmpty().flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        caPem = ca,
        insecureSkipTlsVerify = on("insecure-skip-tls-verify"),
        grant = if (one("grant-type") == "authcode") GrantChoice.AUTHCODE else GrantChoice.AUTO,
        redirectPorts = ports.ifEmpty { OidcConfig.DEFAULT_REDIRECT_PORTS },
      )
    )
  }

  /** `--name=value`, `--name value` and bare `--name` (a switch, kept as "true"), every value of a repeated flag in order. */
  private fun flags(args: List<String>): Map<String, List<String>> {
    val found = mutableMapOf<String, MutableList<String>>()
    var i = 0
    while (i < args.size) {
      val arg = args[i++]
      if (!arg.startsWith("--")) continue
      val name = arg.removePrefix("--").substringBefore('=')
      val value =
        when {
          '=' in arg -> arg.substringAfter('=')
          name in SWITCHES || i >= args.size || args[i].startsWith("--") -> "true"
          else -> args[i++]
        }
      found.getOrPut(name) { mutableListOf() } += value
    }
    return found
  }

  private val SWITCHES = setOf("insecure-skip-tls-verify", "oidc-use-pkce", "oidc-use-access-token", "skip-open-browser", "force-refresh")
}
