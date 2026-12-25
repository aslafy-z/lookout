package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.aws.AwsHosts
import casa.nerds.lookout.kube.RancherRoute
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * The `--login` modes of Azure's kubelogin. A [person] mode signs in with the client of the
 * kubeconfig; [elsewhere] is an identity that lives on the machine that runs kubelogin. [note]
 * says what Lookout does instead, for a mode it does not run as such.
 */
enum class AzureLogin(val flag: String, val person: Boolean = false, val elsewhere: Boolean = false, val note: Int? = null) {
  DEVICE_CODE("devicecode", person = true),
  INTERACTIVE("interactive", person = true, note = R.string.cloud_azure_mode_interactive),
  ROPC("ropc", person = true, note = R.string.cloud_azure_mode_ropc),
  AZURE_CLI("azurecli", note = R.string.cloud_azure_mode_azurecli),
  AZD("azd", note = R.string.cloud_azure_mode_azd),
  SPN("spn"),
  MSI("msi", elsewhere = true, note = R.string.cloud_azure_mode_msi),
  WORKLOAD_IDENTITY("workloadidentity", elsewhere = true, note = R.string.cloud_azure_mode_workloadidentity),
  AZURE_PIPELINES("azurepipelines", elsewhere = true, note = R.string.cloud_azure_mode_azurepipelines),
  OTHER("", elsewhere = true);

  companion object {
    fun of(flag: String): AzureLogin = entries.firstOrNull { it != OTHER && it.flag == flag } ?: OTHER
  }
}

/** The clouds whose exec plugin Lookout stands in for. */
enum class CloudProvider {
  EKS,
  GKE,
  AKS,
  DIGITALOCEAN,
  RANCHER,
}

/** An exec plugin of a kubeconfig user that Lookout replaces with a sign-in of its own, and what its arguments say. */
sealed interface CloudPlugin {
  val provider: CloudProvider

  /**
   * `aws eks get-token` or `aws-iam-authenticator token`. [clusterId] goes in the token: the
   * cluster's name, or its id for a local cluster on Outposts. [region] is null when nothing in
   * the kubeconfig tells it. [profile] is the AWS profile the laptop used, a hint only.
   */
  data class Eks(val clusterId: String, val region: String?, val roleArn: String? = null, val profile: String? = null, val accountId: String? = null) : CloudPlugin {
    override val provider = CloudProvider.EKS
  }

  /** `gke-gcloud-auth-plugin`, or the `gcp` auth provider of older kubeconfigs; the rest comes from the user's name, `gke_<project>_<location>_<cluster>`. */
  data class Gke(val project: String? = null, val location: String? = null, val cluster: String? = null) : CloudPlugin {
    override val provider = CloudProvider.GKE
  }

  /**
   * Azure's `kubelogin get-token`. [serverId] is the application the token is for; [clientId]
   * and [tenantId] when the kubeconfig gives them; [login] the `--login` it uses; [certificate]
   * when a service principal signs in with a certificate file rather than a secret.
   */
  data class Aks(val serverId: String, val clientId: String?, val tenantId: String?, val cloud: AzureCloud, val login: String, val certificate: Boolean = false) : CloudPlugin {
    override val provider = CloudProvider.AKS

    val mode: AzureLogin
      get() = AzureLogin.of(login)

    /** Whether the laptop signs in as an application rather than a person. */
    val servicePrincipal: Boolean
      get() = mode == AzureLogin.SPN

    /**
     * The laptop signs in as an identity a phone cannot have (a machine's, a pod's, a pipeline's,
     * a certificate's), so the sheet also points at an identity of the phone's own.
     */
    val identityElsewhere: Boolean
      get() = mode.elsewhere || (servicePrincipal && certificate)

    /** What the sheet says of the way the laptop signs in, when Lookout takes another; null when it does the same. */
    val note: Txt?
      get() =
        when {
          servicePrincipal && certificate -> txt(R.string.cloud_azure_mode_certificate)
          mode == AzureLogin.OTHER -> txt(R.string.cloud_azure_mode_other, login)
          else -> mode.note?.let { txt(it) }
        }

    /** The client a person signs in with when the kubeconfig names one for a person; null for kubelogin's own. */
    val personClient: String?
      get() = clientId.takeIf { mode.person }

    /** The application of a service principal, when the kubeconfig names it. */
    val principalClient: String?
      get() = clientId.takeIf { servicePrincipal || mode == AzureLogin.WORKLOAD_IDENTITY }
  }

  /** `doctl kubernetes cluster kubeconfig exec-credential <cluster id>`. */
  data class DigitalOcean(val clusterId: String) : CloudPlugin {
    override val provider = CloudProvider.DIGITALOCEAN
  }

  /**
   * `rancher token` or `rancher auth get-token`, for the Rancher at [host]. [direct] when the
   * context goes straight to the cluster's authorized cluster endpoint, not through Rancher.
   */
  data class Rancher(val host: String, val user: String? = null, val clusterId: String? = null, val direct: Boolean = false) : CloudPlugin {
    override val provider = CloudProvider.RANCHER

    /** The base of Rancher's API. */
    val base: String
      get() = if (host.startsWith("https://") || host.startsWith("http://")) host.trimEnd('/') else "https://${host.trimEnd('/')}"
  }
}

/**
 * Recognizes the exec plugins of the clouds in a kubeconfig user, from the shapes their own
 * tools write: `aws eks update-kubeconfig`, eksctl, `gcloud container clusters
 * get-credentials`, `az aks get-credentials` with `kubelogin convert-kubeconfig`, `doctl
 * kubernetes cluster kubeconfig save` and Rancher's generated kubeconfigs.
 */
object CloudExec {

  /** [userName] and [server] fill in what the arguments leave out; null for any other plugin, kubelogin for OpenID Connect included. */
  fun parse(command: String, args: List<String>, env: Map<String, String>, userName: String, server: String): CloudPlugin? {
    val program = command.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".exe")
    val flags = Flags(args)
    return when (program) {
      "aws" -> if (flags.positional.take(2) == listOf("eks", "get-token")) eks(flags.one("cluster-id") ?: flags.one("cluster-name"), flags, env, userName, server) else null
      "aws-iam-authenticator" -> if (flags.positional.firstOrNull() == "token") eks(flags.one("cluster-id", "i"), flags, env, userName, server, roleFlag = flags.one("role", "r")) else null
      "gke-gcloud-auth-plugin" -> gke(userName)
      "kubelogin" -> aks(flags, env)
      "doctl" ->
        if (flags.positional.take(4) == listOf("kubernetes", "cluster", "kubeconfig", "exec-credential")) flags.positional.getOrNull(4)?.let { CloudPlugin.DigitalOcean(it) } else null
      "rancher" ->
        if (flags.positional.firstOrNull() == "token" || flags.positional.take(2) == listOf("auth", "get-token")) {
          flags.one("server")?.let {
            val proxied = RancherRoute.proxied(server)
            CloudPlugin.Rancher(it, flags.one("user") ?: flags.one("user-id"), flags.one("cluster") ?: proxied?.clusterId, direct = proxied == null)
          }
        } else null
      else -> null
    }
  }

  /** The `gcp` auth provider, which kubeconfigs of GKE carried before the plugin. */
  fun authProvider(name: String, userName: String): CloudPlugin? = if (name == "gcp") gke(userName) else null

  private fun eks(clusterId: String?, flags: Flags, env: Map<String, String>, userName: String, server: String, roleFlag: String? = null): CloudPlugin? {
    val id = clusterId ?: return null
    val arn = EKS_ARN.find(userName)
    val region = flags.one("region") ?: env["AWS_REGION"] ?: env["AWS_DEFAULT_REGION"] ?: EKS_ENDPOINT.find(server)?.groupValues?.get(1) ?: arn?.groupValues?.get(1)
    return CloudPlugin.Eks(
      clusterId = id,
      region = region?.takeIf(AwsHosts::isRegion),
      roleArn = roleFlag ?: flags.one("role-arn"),
      profile = flags.one("profile") ?: env["AWS_PROFILE"],
      accountId = arn?.groupValues?.get(2),
    )
  }

  private fun gke(userName: String): CloudPlugin.Gke {
    val parts = userName.removePrefix("gke_").split('_', limit = 3).takeIf { userName.startsWith("gke_") && it.size == 3 }
    return CloudPlugin.Gke(parts?.get(0), parts?.get(1), parts?.get(2))
  }

  /** Azure's kubelogin; int128's kubelogin of the same name has `--oidc-issuer-url` and no `--server-id`. */
  private fun aks(flags: Flags, env: Map<String, String>): CloudPlugin? {
    if (flags.positional.firstOrNull() != "get-token") return null
    val serverId = flags.one("server-id") ?: env["AAD_SERVER_ID"] ?: return null
    val login = (flags.one("login", "l") ?: env["AAD_LOGIN_METHOD"] ?: "devicecode").lowercase()
    val mode = AzureLogin.of(login)
    val fromEnv = mode == AzureLogin.SPN || mode == AzureLogin.WORKLOAD_IDENTITY
    val clientId = flags.one("client-id") ?: if (fromEnv) env["AAD_SERVICE_PRINCIPAL_CLIENT_ID"] ?: env["AZURE_CLIENT_ID"] else null
    return CloudPlugin.Aks(
      serverId = serverId,
      clientId = clientId?.takeIf { it.isNotEmpty() },
      tenantId = flags.one("tenant-id", "t") ?: env["AZURE_TENANT_ID"]?.takeIf { it.isNotEmpty() },
      cloud = AzureCloud.of(flags.one("environment", "e") ?: env["AZURE_ENVIRONMENT"]),
      login = login,
      certificate = (flags.one("client-certificate") ?: env["AAD_SERVICE_PRINCIPAL_CLIENT_CERTIFICATE"] ?: env["AZURE_CLIENT_CERTIFICATE_PATH"]).isNullOrEmpty().not(),
    )
  }

  /**
   * Azure's `kubelogin get-token` without `--server-id`, which Lookout cannot sign in for: told
   * apart from int128's kubelogin by Azure's flags and variables, and no `--oidc-issuer-url`.
   */
  fun azureWithoutServerId(command: String, args: List<String>, env: Map<String, String>): Boolean {
    val program = command.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".exe")
    val flags = Flags(args)
    if (program != "kubelogin" || flags.positional.firstOrNull() != "get-token" || flags.one("oidc-issuer-url") != null) return false
    if (flags.one("server-id") != null || env["AAD_SERVER_ID"] != null) return false
    return AZURE_FLAGS.any { flags.one(it) != null } || env.keys.any { it.startsWith("AAD_") || it.startsWith("AZURE_") }
  }

  /** Flags of Azure's kubelogin that int128's has not. */
  private val AZURE_FLAGS = listOf("login", "l", "environment", "e", "tenant-id", "t", "client-id")

  private val EKS_ARN = Regex("""^arn:aws[a-z-]*:eks:([a-z0-9-]+):(\d{12}):cluster/""")

  /** An EKS endpoint, `https://<id>.<suffix>.<region>.eks.amazonaws.com`, or `.api.aws` for a cluster on IPv6. */
  private val EKS_ENDPOINT = Regex("""\.([a-z]{2,4}(?:-[a-z]+)+-\d+)\.(?:eks\.amazonaws\.(?:com(?:\.cn)?|eu)|(?:eks\.global\.)?api\.aws|api\.amazonwebservices\.com\.cn)(?::\d+)?/?$""")

  /** Arguments as the Go flag packages read them: `--name=value`, `--name value`, `-n value`; the rest are positional. */
  private class Flags(args: List<String>) {
    private val values = mutableMapOf<String, MutableList<String>>()
    val positional = mutableListOf<String>()

    init {
      var i = 0
      while (i < args.size) {
        val arg = args[i++]
        if (!arg.startsWith("-") || arg == "-") {
          positional += arg
          continue
        }
        val name = arg.trimStart('-').substringBefore('=')
        val value =
          when {
            '=' in arg -> arg.substringAfter('=')
            i < args.size && !args[i].startsWith("-") && name !in SWITCHES -> args[i++]
            else -> "true"
          }
        values.getOrPut(name) { mutableListOf() } += value
      }
    }

    /** The last value of the first of [names] that is set. */
    fun one(vararg names: String): String? = names.firstNotNullOfOrNull { values[it]?.lastOrNull()?.takeIf { v -> v.isNotEmpty() } }
  }

  /** Flags that take no value, so the next argument is positional. */
  private val SWITCHES =
    setOf("legacy", "pop-enabled", "use-azurerm-env-vars", "insecure-skip-tls-verify", "skip-verify", "debug", "no-verify-ssl", "no-paginate", "no-cli-pager", "no-cli-auto-prompt", "no-sign-request")
}
