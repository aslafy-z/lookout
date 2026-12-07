package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.cloud.CloudExec
import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.oidc.ExecUser
import casa.nerds.lookout.oidc.KubeloginExec
import casa.nerds.lookout.oidc.OidcConfig
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The subset of a kubeconfig file that Lookout reads. */
@Serializable
data class Kubeconfig(
  val clusters: List<NamedCluster> = emptyList(),
  val users: List<NamedUser> = emptyList(),
  val contexts: List<NamedContext> = emptyList(),
  @SerialName("current-context") val currentContext: String? = null,
) {
  /** Resolves a context into what is needed to open a connection. */
  fun resolve(contextName: String): ResolvedContext {
    val context =
      contexts.firstOrNull { it.name == contextName }?.context
        ?: throw KubeconfigException(txt(R.string.kubeconfig_no_context_named, contextName))
    val cluster =
      clusters.firstOrNull { it.name == context.cluster }?.cluster
        ?: throw KubeconfigException(txt(R.string.kubeconfig_missing_cluster, contextName, context.cluster))
    val user =
      users.firstOrNull { it.name == context.user }?.user
        ?: throw KubeconfigException(txt(R.string.kubeconfig_missing_user, contextName, context.user))

    val auth =
      when {
        user.exec != null ->
          CloudExec.parse(user.exec.command, user.exec.args.orEmpty(), user.exec.env.orEmpty().associate { it.name to it.value }, context.user, cluster.server)?.let(Auth::Cloud)
            ?: when (val exec = KubeloginExec.parse(user.exec.command, user.exec.args.orEmpty())) {
              is ExecUser.Oidc -> Auth.Oidc(exec.config)
              is ExecUser.Unusable -> throw KubeconfigException(txt(R.string.kubeconfig_user_unusable, context.user, exec.reason))
              ExecUser.Other -> throw ExecPluginException(txt(R.string.kubeconfig_user_exec, context.user, user.exec.command), user.exec.command)
            }
        user.authProvider != null ->
          CloudExec.authProvider(user.authProvider.name, context.user)?.let(Auth::Cloud)
            ?: throw KubeconfigException(txt(R.string.kubeconfig_user_auth_provider, context.user))
        user.clientCertificateData != null && user.clientKeyData != null ->
          Auth.ClientCertificate(decodePem(user.clientCertificateData), decodePem(user.clientKeyData))
        user.token != null -> Auth.Token(user.token)
        user.clientCertificate != null || user.clientKey != null ->
          throw KubeconfigException(txt(R.string.kubeconfig_user_files, context.user))
        else -> throw KubeconfigException(txt(R.string.kubeconfig_user_no_credentials, context.user))
      }

    if (cluster.certificateAuthority != null && cluster.certificateAuthorityData == null) {
      throw KubeconfigException(txt(R.string.kubeconfig_cluster_ca_file, context.cluster))
    }

    val proxy =
      cluster.proxyUrl?.takeIf { it.isNotBlank() }?.let {
        ProxyConfig.parse(it) ?: throw KubeconfigException(txt(R.string.kubeconfig_cluster_proxy, context.cluster))
      }

    return ResolvedContext(
      name = contextName,
      server = cluster.server.trimEnd('/'),
      caPem = cluster.certificateAuthorityData?.let(::decodePem),
      insecureSkipTlsVerify = cluster.insecureSkipTlsVerify,
      tlsServerName = cluster.tlsServerName?.trim()?.takeIf { it.isNotEmpty() },
      proxy = proxy,
      namespace = context.namespace,
      auth = auth,
    )
  }

  companion object {
    private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false))

    fun parse(text: String): Kubeconfig =
      try {
        yaml.decodeFromString(serializer(), text)
      } catch (e: Exception) {
        throw KubeconfigException(txt(R.string.kubeconfig_unreadable, e.message.orEmpty()), e)
      }

    private fun decodePem(base64: String): String =
      try {
        Base64.getMimeDecoder().decode(base64).decodeToString()
      } catch (e: IllegalArgumentException) {
        throw KubeconfigException(txt(R.string.kubeconfig_bad_base64), e)
      }
  }
}

@Serializable data class NamedCluster(val name: String, val cluster: Cluster)

@Serializable
data class Cluster(
  val server: String,
  @SerialName("certificate-authority-data") val certificateAuthorityData: String? = null,
  @SerialName("certificate-authority") val certificateAuthority: String? = null,
  @SerialName("insecure-skip-tls-verify") val insecureSkipTlsVerify: Boolean = false,
  @SerialName("tls-server-name") val tlsServerName: String? = null,
  @SerialName("proxy-url") val proxyUrl: String? = null,
) {
  override fun toString() = "Cluster(server=$server, <rest redacted>)"
}

@Serializable data class NamedUser(val name: String, val user: User)

@Serializable
data class User(
  @SerialName("client-certificate-data") val clientCertificateData: String? = null,
  @SerialName("client-key-data") val clientKeyData: String? = null,
  @SerialName("client-certificate") val clientCertificate: String? = null,
  @SerialName("client-key") val clientKey: String? = null,
  val token: String? = null,
  val exec: Exec? = null,
  @SerialName("auth-provider") val authProvider: AuthProvider? = null,
)

@Serializable data class Exec(val command: String = "", val args: List<String>? = null, val env: List<ExecEnv>? = null)

/** A variable the exec plugin runs with; its value is read only to recognize a cloud plugin. */
@Serializable data class ExecEnv(val name: String, val value: String = "")

@Serializable data class AuthProvider(val name: String = "")

@Serializable data class NamedContext(val name: String, val context: Context)

@Serializable
data class Context(val cluster: String, val user: String, val namespace: String? = null)

data class ResolvedContext(
  val name: String,
  val server: String,
  val caPem: String?,
  val insecureSkipTlsVerify: Boolean,
  val namespace: String?,
  val auth: Auth,
  /** The name the API server's certificate is checked against and that TLS asks for (SNI), when it is not the host of [server]. */
  val tlsServerName: String? = null,
  /** The proxy every connection to [server] goes through. */
  val proxy: ProxyConfig? = null,
)

sealed interface Auth {
  data class ClientCertificate(val certificatePem: String, val keyPem: String) : Auth {
    override fun toString() = "ClientCertificate(<redacted>)"
  }

  data class Token(val token: String) : Auth {
    override fun toString() = "Token(<redacted>)"
  }

  /** Signs in at an OpenID Connect issuer, as the kubelogin exec plugin of the kubeconfig would; the ID token is the bearer token. */
  data class Oidc(val config: OidcConfig) : Auth

  /** Signs in at a cloud, as the exec plugin of the kubeconfig would; the token it makes is the bearer token. */
  data class Cloud(val plugin: CloudPlugin) : Auth
}

open class KubeconfigException(txt: Txt, cause: Throwable? = null) : TxtException(txt, cause)

/** A user that signs in with an exec plugin a phone cannot run, nor Lookout do in its place. */
class ExecPluginException(txt: Txt, command: String) : KubeconfigException(txt) {
  /** The program the kubeconfig runs, without its directory. */
  val program: String = command.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".exe")
}
