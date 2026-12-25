package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.cloud.CloudExec
import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.oidc.ExecUser
import casa.nerds.lookout.oidc.KubeloginExec
import casa.nerds.lookout.oidc.OidcConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** The subset of a kubeconfig file that Lookout reads. */
@Serializable
data class Kubeconfig(
  val clusters: List<NamedCluster> = emptyList(),
  val users: List<NamedUser> = emptyList(),
  val contexts: List<NamedContext> = emptyList(),
  @SerialName("current-context") val currentContext: String? = null,
  /** The file as it was read, for the line of a field a problem names. */
  @Transient val node: YamlTree? = null,
) {
  /** What is wrong with `current-context` when it names no context of the file; nothing keeps the file out for it. */
  val currentContextProblem: Txt?
    get() {
      val current = currentContext?.takeIf { it.isNotBlank() } ?: return null
      if (contexts.any { it.name == current }) return null
      return ConfigYaml.at(ConfigYaml.line(node as? YamlTree.Mapping, "current-context"), txt(R.string.kubeconfig_current_context, current))
    }

  /** The server each context names, null where the file has none for it: known whether or not the context can be opened. */
  val servers: Map<String, String?>
    get() = contexts.associate { c -> c.name to clusters.firstOrNull { it.name == c.context.cluster }?.cluster?.server?.let { ServerAddress.of(it) ?: it.trim() }?.ifEmpty { null } }

  /** The namespaces that the other contexts of the server and the user of [contextName] name: one person's, a context each. */
  fun namespacesBeside(contextName: String): List<String> {
    val context = contexts.firstOrNull { it.name == contextName }?.context ?: return emptyList()
    val server = servers[contextName] ?: return emptyList()
    return contexts.filter { it.context.user == context.user && servers[it.name] == server }.mapNotNull { it.context.namespace?.trim() }.filter { it.isNotEmpty() && it != context.namespace }.distinct()
  }

  /** Resolves a context into what is needed to open a connection. */
  fun resolve(contextName: String): ResolvedContext {
    val context = contexts.firstOrNull { it.name == contextName }?.context ?: throw KubeconfigException(txt(R.string.kubeconfig_no_context_named, contextName))
    fun contextLine(key: String) = ConfigYaml.line(ConfigYaml.entry(node, "contexts", contextName), "context", key)
    val export = txt(R.string.kubeconfig_fix_export)
    if (context.cluster.isBlank()) fail(contextLine("cluster"), txt(R.string.kubeconfig_context_no_cluster, contextName), export)
    if (context.user.isBlank()) fail(contextLine("user"), txt(R.string.kubeconfig_context_no_user, contextName), export)
    val cluster = clusters.firstOrNull { it.name == context.cluster }?.cluster ?: fail(contextLine("cluster"), txt(R.string.kubeconfig_missing_cluster, contextName, context.cluster), export)
    val user = users.firstOrNull { it.name == context.user }?.user ?: fail(contextLine("user"), txt(R.string.kubeconfig_missing_user, contextName, context.user), export)
    val clusterEntry = ConfigYaml.entry(node, "clusters", context.cluster)
    fun clusterLine(key: String) = ConfigYaml.line(clusterEntry, "cluster", key)
    if (cluster.server.isBlank()) fail(clusterLine("server"), txt(R.string.kubeconfig_cluster_no_server, context.cluster), txt(R.string.kubeconfig_fix_server))
    val server = ServerAddress.of(cluster.server) ?: fail(clusterLine("server"), txt(R.string.kubeconfig_cluster_server, context.cluster, cluster.server.trim()), txt(R.string.kubeconfig_fix_server))
    if (ServerAddress.plain(server)) fail(clusterLine("server"), txt(R.string.kubeconfig_cluster_http, context.cluster), txt(R.string.kubeconfig_fix_https))

    val auth = auth(context.user, user, server)

    val caPem =
      when {
        cluster.certificateAuthorityData != null ->
          ConfigYaml.pem(cluster.certificateAuthorityData, "certificate-authority-data", context.cluster, ConfigYaml.Pem.CERTIFICATE, clusterLine("certificate-authority-data"), ::KubeconfigException)
        cluster.certificateAuthority != null ->
          fail(clusterLine("certificate-authority"), txt(R.string.kubeconfig_cluster_ca_file, context.cluster, cluster.certificateAuthority), txt(R.string.kubeconfig_fix_flatten))
        else -> null
      }

    val proxy =
      cluster.proxyUrl?.takeIf { it.isNotBlank() }?.let {
        ProxyConfig.parse(it) ?: fail(clusterLine("proxy-url"), txt(R.string.kubeconfig_cluster_proxy, context.cluster), null)
      }

    return ResolvedContext(
      name = contextName,
      server = server,
      caPem = caPem,
      insecureSkipTlsVerify = cluster.insecureSkipTlsVerify,
      tlsServerName = cluster.tlsServerName?.trim()?.takeIf { it.isNotEmpty() },
      proxy = proxy,
      namespace = context.namespace?.trim()?.ifEmpty { null },
      auth = auth,
      rancher = rancherRoute(context, server, auth),
      impersonation = user.impersonation,
    )
  }

  /**
   * How [context] reaches a cluster of Rancher: through its proxy by the address, straight to
   * the cluster when its user is Rancher's (its plugin, or a context of the same user that goes
   * through the proxy) and the address is not the proxy's.
   */
  private fun rancherRoute(context: Context, server: String, auth: Auth): RancherRoute? {
    RancherRoute.proxied(server)?.let { return it }
    ((auth as? Auth.Cloud)?.plugin as? CloudPlugin.Rancher)?.let { return RancherRoute.Direct(it.host.substringAfter("://").trimEnd('/'), it.clusterId) }
    val sibling =
      contexts.asSequence().map { it.context }.filter { it.user == context.user && it.cluster != context.cluster }.firstNotNullOfOrNull { other ->
        clusters.firstOrNull { it.name == other.cluster }?.cluster?.server?.let(RancherRoute::proxied)
      }
    return sibling?.let { RancherRoute.Direct(it.rancher, it.clusterId) }
  }

  /** How each context has its cluster reached, by its name; null for one that cannot be opened. */
  val ways: Map<String, KubeWay?>
    get() = contexts.associate { c -> c.name to runCatching { KubeWay.of(resolve(c.name)) }.getOrNull() }

  /** How the user [name] signs in, or the failure that says why Lookout cannot sign in as it. */
  private fun auth(name: String, user: User, server: String): Auth {
    val entry = ConfigYaml.entry(node, "users", name)
    fun line(vararg keys: String) = ConfigYaml.line(entry, "user", *keys)
    fun pem(value: String, field: String, kind: ConfigYaml.Pem) = ConfigYaml.pem(value, field, name, kind, line(field), ::KubeconfigException)
    val credentials = txt(R.string.kubeconfig_fix_credentials)
    val flatten = txt(R.string.kubeconfig_fix_flatten)
    // As for kubectl, a token or a certificate in the file is used, and the plugin beside it is not run.
    val embedded = !user.token.isNullOrBlank() || (!user.clientCertificateData.isNullOrBlank() && !user.clientKeyData.isNullOrBlank())
    val exec = user.exec?.takeUnless { embedded }
    val provider = user.authProvider
    return when {
      exec != null && CloudExec.azureWithoutServerId(exec.command, exec.args.orEmpty(), exec.env.orEmpty().associate { it.name to it.value }) ->
        fail(line("exec", "args"), txt(R.string.kubeconfig_user_azure_no_server, name), txt(R.string.kubeconfig_fix_azure_convert))
      exec != null ->
        CloudExec.parse(exec.command, exec.args.orEmpty(), exec.env.orEmpty().associate { it.name to it.value }, name, server)?.let(Auth::Cloud)
          ?: when (val kubelogin = KubeloginExec.parse(exec.command, exec.args.orEmpty())) {
            is ExecUser.Oidc -> Auth.Oidc(kubelogin.config)
            is ExecUser.Unusable -> fail(line("exec", "args"), txt(R.string.kubeconfig_user_unusable, name, kubelogin.reason), null)
            ExecUser.Other ->
              throw ExecPluginException(ConfigYaml.at(line("exec", "command"), txt(R.string.kubeconfig_user_exec, name, exec.command)), txt(R.string.kubeconfig_fix_identity), exec.command)
          }
      provider != null ->
        CloudExec.authProvider(provider.name, name)?.let(Auth::Cloud)
          ?: when (provider.name) {
            "oidc" -> fail(line("auth-provider"), txt(R.string.kubeconfig_user_oidc_provider, name), txt(R.string.kubeconfig_fix_oidc_provider))
            "azure" -> fail(line("auth-provider"), txt(R.string.kubeconfig_user_azure_provider, name), txt(R.string.kubeconfig_fix_azure_provider))
            else -> fail(line("auth-provider"), txt(R.string.kubeconfig_user_auth_provider, name, provider.name), credentials)
          }
      user.clientCertificateData != null && user.clientKeyData != null ->
        Auth.ClientCertificate(pem(user.clientCertificateData, "client-certificate-data", ConfigYaml.Pem.CERTIFICATE), pem(user.clientKeyData, "client-key-data", ConfigYaml.Pem.KEY))
      user.token != null -> {
        if (ConfigYaml.omitted(user.token)) fail(line("token"), txt(R.string.kubeconfig_data_omitted, "token", name, user.token.trim()), txt(R.string.kubeconfig_fix_keep))
        Auth.Token(user.token)
      }
      user.clientCertificate != null -> fail(line("client-certificate"), txt(R.string.kubeconfig_user_file, name, "client-certificate", user.clientCertificate), flatten)
      user.clientKey != null -> fail(line("client-key"), txt(R.string.kubeconfig_user_file, name, "client-key", user.clientKey), flatten)
      user.clientCertificateData != null -> fail(line("client-certificate-data"), txt(R.string.kubeconfig_user_half, name, "client-certificate-data", "client-key-data"), txt(R.string.kubeconfig_fix_export))
      user.clientKeyData != null -> fail(line("client-key-data"), txt(R.string.kubeconfig_user_half, name, "client-key-data", "client-certificate-data"), txt(R.string.kubeconfig_fix_export))
      user.tokenFile != null -> fail(line("tokenFile"), txt(R.string.kubeconfig_user_token_file, name, user.tokenFile), txt(R.string.kubeconfig_fix_token_file))
      user.username != null || user.password != null -> fail(line(if (user.username != null) "username" else "password"), txt(R.string.kubeconfig_user_basic, name), credentials)
      else -> fail(ConfigYaml.line(entry, "user"), txt(R.string.kubeconfig_user_no_credentials, name), credentials)
    }
  }

  companion object {
    fun parse(text: String): Kubeconfig {
      val (config, node) = ConfigYaml.read(text, serializer(), ::KubeconfigException)
      return config.copy(node = node)
    }

    /**
     * The kubeconfig [text] with [contexts] only, and the clusters and users they name: the
     * credentials of the others are not in it. The text itself when it has no other context. What
     * is cut is written as JSON, which is YAML too.
     */
    fun keeping(text: String, contexts: Set<String>): String {
      val config = parse(text)
      val kept = config.contexts.filter { it.name in contexts }
      if (kept.size == config.contexts.size) return text
      val names = mapOf("contexts" to contexts, "clusters" to kept.map { it.context.cluster }.toSet(), "users" to kept.map { it.context.user }.toSet())
      val root = config.node as? YamlTree.Mapping ?: return text
      return JsonObject(
          root.entries.associate { (key, value) ->
            val section = names[key.content]
            key.content to if (section != null && value is YamlTree.Sequence) JsonArray(value.items.filter { (it as? YamlTree.Mapping)?.text("name") in section }.map(::json)) else json(value)
          }
        )
        .toString()
    }

    /**
     * The kubeconfig [stored] with [contexts] as [incoming] has them, its other contexts as they
     * are. Both files may give one name to two clusters or two users: the stored one is then
     * renamed, so no context changes what it signs in with.
     */
    fun taking(stored: String, incoming: String, contexts: Set<String>): String {
      val over = keeping(incoming, contexts)
      val left = parse(stored).contexts.map { it.name }.toSet() - contexts
      if (left.isEmpty()) return over
      val new = json(parse(over).node ?: return over).jsonObject
      val old = json(parse(keeping(stored, left)).node ?: return over).jsonObject
      fun named(from: JsonObject, section: String) = (from[section] as? JsonArray).orEmpty().map { it.jsonObject }
      fun name(entry: JsonObject) = (entry["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
      val renamed = mutableMapOf<Pair<String, String>, String>()
      val merged =
        listOf("clusters" to "cluster", "users" to "user").associate { (section, key) ->
          val taken = named(new, section)
          val names = (taken + named(old, section)).map(::name).toMutableSet()
          val kept =
            named(old, section).filter { it !in taken }.map { entry ->
              if (taken.none { name(it) == name(entry) }) return@map entry
              val free = generateSequence(2) { it + 1 }.map { "${name(entry)}-$it" }.first { it !in names }
              names += free
              renamed[key to name(entry)] = free
              JsonObject(entry + ("name" to JsonPrimitive(free)))
            }
          section to JsonArray(taken + kept)
        }
      val leaves =
        named(old, "contexts").map { entry ->
          val context = entry["context"] as? JsonObject ?: return@map entry
          JsonObject(entry + ("context" to JsonObject(context.mapValues { (key, value) -> renamed[key to (value as? JsonPrimitive)?.contentOrNull.orEmpty()]?.let { JsonPrimitive(it) } ?: value })))
        }
      return JsonObject(new + merged + ("contexts" to JsonArray(named(new, "contexts") + leaves))).toString()
    }

    /** [node] as JSON. Every scalar is a string there: YAML does not tell, and the reader takes `"true"` for a boolean. */
    private fun json(node: YamlTree): JsonElement =
      when (node) {
        is YamlTree.Scalar -> JsonPrimitive(node.content)
        is YamlTree.Null -> JsonNull
        is YamlTree.Sequence -> JsonArray(node.items.map(::json))
        is YamlTree.Mapping -> JsonObject(node.entries.associate { (key, value) -> key.content to json(value) })
        is YamlTree.Tagged -> json(node.inner)
      }

    private fun fail(line: Int?, what: Txt, fix: Txt?): Nothing = throw KubeconfigException(ConfigYaml.at(line, what), fix = fix)
  }
}

@Serializable data class NamedCluster(val name: String, val cluster: Cluster = Cluster())

@Serializable
data class Cluster(
  val server: String = "",
  @SerialName("certificate-authority-data") val certificateAuthorityData: String? = null,
  @SerialName("certificate-authority") val certificateAuthority: String? = null,
  @SerialName("insecure-skip-tls-verify") val insecureSkipTlsVerify: Boolean = false,
  @SerialName("tls-server-name") val tlsServerName: String? = null,
  @SerialName("proxy-url") val proxyUrl: String? = null,
) {
  override fun toString() = "Cluster(server=$server, <rest redacted>)"
}

@Serializable data class NamedUser(val name: String, val user: User = User())

@Serializable
data class User(
  @SerialName("client-certificate-data") val clientCertificateData: String? = null,
  @SerialName("client-key-data") val clientKeyData: String? = null,
  @SerialName("client-certificate") val clientCertificate: String? = null,
  @SerialName("client-key") val clientKey: String? = null,
  val token: String? = null,
  val tokenFile: String? = null,
  val username: String? = null,
  val password: String? = null,
  val exec: Exec? = null,
  @SerialName("auth-provider") val authProvider: AuthProvider? = null,
  /** `kubectl --as`: the user every call acts as. */
  @SerialName("as") val actAs: String? = null,
  @SerialName("as-uid") val actAsUid: String? = null,
  @SerialName("as-groups") val actAsGroups: List<String>? = null,
  @SerialName("as-user-extra") val actAsExtra: Map<String, List<String>>? = null,
) {
  /** Who the user acts as, from `as`, `as-groups`, `as-uid` and `as-user-extra`. */
  val impersonation: Impersonation
    get() = Impersonation(actAs, actAsGroups.orEmpty(), actAsUid, actAsExtra.orEmpty()).cleaned()

  override fun toString() = "User(<redacted>)"
}

@Serializable data class Exec(val command: String = "", val args: List<String>? = null, val env: List<ExecEnv>? = null)

/** A variable the exec plugin runs with; its value is read only to recognize a cloud plugin. */
@Serializable data class ExecEnv(val name: String, val value: String = "")

@Serializable data class AuthProvider(val name: String = "")

@Serializable data class NamedContext(val name: String, val context: Context = Context())

@Serializable
data class Context(val cluster: String = "", val user: String = "", val namespace: String? = null)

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
  /** How the context reaches a cluster of Rancher, when it does. */
  val rancher: RancherRoute? = null,
  /** Who every call of the Kubernetes API acts as: the user's `as` fields, or the Act as setting of the cluster in their place. */
  val impersonation: Impersonation = Impersonation.NONE,
  /** The host the kubeconfig names, when the person gave [server] in its place: the certificate may name either. */
  val writtenHost: String? = null,
) {
  /** The same context, reached at [address]. */
  fun movedTo(address: String): ResolvedContext = copy(server = address, writtenHost = ServerAddress.host(server))
}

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

open class KubeconfigException(what: Txt, cause: Throwable? = null, fix: Txt? = null, detail: String? = null) : ConfigException(what, cause, fix, detail)

/** A user that signs in with an exec plugin a phone cannot run, nor Lookout do in its place. */
class ExecPluginException(what: Txt, fix: Txt, command: String) : KubeconfigException(what, fix = fix) {
  /** The program the kubeconfig runs, without its directory. */
  val program: String = command.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".exe")
}
