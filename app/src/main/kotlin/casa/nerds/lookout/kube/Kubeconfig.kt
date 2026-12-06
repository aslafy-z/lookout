package casa.nerds.lookout.kube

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
        ?: throw KubeconfigException("No context named \"$contextName\"")
    val cluster =
      clusters.firstOrNull { it.name == context.cluster }?.cluster
        ?: throw KubeconfigException("Context \"$contextName\" names a missing cluster \"${context.cluster}\"")
    val user =
      users.firstOrNull { it.name == context.user }?.user
        ?: throw KubeconfigException("Context \"$contextName\" names a missing user \"${context.user}\"")

    val auth =
      when {
        user.exec != null ->
          when (val exec = KubeloginExec.parse(user.exec.command, user.exec.args)) {
            is ExecUser.Oidc -> Auth.Oidc(exec.config)
            is ExecUser.Unusable -> throw KubeconfigException("User \"${context.user}\" ${exec.reason}")
            ExecUser.Other ->
              throw KubeconfigException(
                "User \"${context.user}\" signs in with the exec plugin \"${user.exec.command}\", which cannot run on a phone"
              )
          }
        user.authProvider != null ->
          throw KubeconfigException("User \"${context.user}\" uses an auth provider, which is not supported")
        user.clientCertificateData != null && user.clientKeyData != null ->
          Auth.ClientCertificate(decodePem(user.clientCertificateData), decodePem(user.clientKeyData))
        user.token != null -> Auth.Token(user.token)
        user.clientCertificate != null || user.clientKey != null ->
          throw KubeconfigException("User \"${context.user}\" points at files on disk; embed them with kubectl config view --flatten --raw")
        else -> throw KubeconfigException("User \"${context.user}\" has no credentials Lookout can use")
      }

    if (cluster.certificateAuthority != null && cluster.certificateAuthorityData == null) {
      throw KubeconfigException("Cluster \"${context.cluster}\" points at a CA file on disk; embed it with kubectl config view --flatten --raw")
    }

    return ResolvedContext(
      name = contextName,
      server = cluster.server.trimEnd('/'),
      caPem = cluster.certificateAuthorityData?.let(::decodePem),
      insecureSkipTlsVerify = cluster.insecureSkipTlsVerify,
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
        throw KubeconfigException("Not a readable kubeconfig: ${e.message}", e)
      }

    private fun decodePem(base64: String): String =
      try {
        Base64.getMimeDecoder().decode(base64).decodeToString()
      } catch (e: IllegalArgumentException) {
        throw KubeconfigException("Embedded certificate or key is not valid base64", e)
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
)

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

@Serializable data class Exec(val command: String = "", val args: List<String> = emptyList())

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
}

class KubeconfigException(message: String, cause: Throwable? = null) : Exception(message, cause)
