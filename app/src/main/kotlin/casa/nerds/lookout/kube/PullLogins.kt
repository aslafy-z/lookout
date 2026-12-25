package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.txt
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The logins a pod gives the registry of its [image]: those of its pull [secrets], as [held] tells,
 * a Secret that could not be read left out. The machine may have a login of its own, which no object tells.
 */
data class PullLogins(val image: String, val secrets: List<String>, val held: Map<String, Held> = emptyMap()) {

  /** What a pull Secret holds. Of what is read only the names of the registries are kept. */
  sealed interface Held {
    /** The [registries] it has a login for, as its keys write them. */
    data class Registries(val registries: List<String>) : Held

    data object Missing : Held

    /** It is of a [type] the kubelet takes no login from, whatever it holds. */
    data class Unused(val type: String) : Held
  }

  /** The Secrets with a login for the image: the registry was given it, and refused. */
  val given: List<String>
    get() = secrets.filter { s -> registries(s).any { matches(it, image) } }

  /** Why the registry was given no login; null when it was given one, or when a Secret that was not read may have it. */
  fun lack(): Txt? {
    if (given.isNotEmpty()) return null
    if (secrets.isEmpty()) return txt(if (CLOUDS.matches(registry(image))) R.string.pull_login_machine else R.string.pull_login_none)
    if (secrets.any { it !in held }) return null
    secrets.firstOrNull { held[it] == Held.Missing }?.let { return txt(R.string.pull_login_gone, it) }
    secrets.forEach { s -> (held[s] as? Held.Unused)?.let { return txt(R.string.pull_login_type, s, it.type) } }
    if (secrets.size > 1) return txt(R.string.pull_login_several, secrets.joinToString(), registry(image))
    val others = registries(secrets.single()).map(::shown).distinct()
    return if (others.isEmpty()) txt(R.string.pull_login_empty, secrets.single()) else txt(R.string.pull_login_other, secrets.single(), registry(image), few(others, 3))
  }

  private fun registries(secret: String): List<String> = (held[secret] as? Held.Registries)?.registries.orEmpty()

  companion object {
    private const val HUB = "docker.io"

    /** The name Docker's own configuration gives Docker Hub. */
    private const val HUB_INDEX = "index.docker.io"

    /** The registries the kubelet logs in to by itself on the machines of their cloud: ECR, Google's two, Azure's. */
    private val CLOUDS = Regex("""\d{12}\.dkr[.-]ecr(-fips)?\..+|gcr\.io|.+\.gcr\.io|.+\.pkg\.dev|.+\.azurecr\.(io|cn|de|us)""")

    private const val TYPE_JSON = "kubernetes.io/dockerconfigjson"

    /** The type of the format before. */
    private const val TYPE_CFG = "kubernetes.io/dockercfg"

    /** What to look for of [pod], whose image a registry does not give for want of a right; null for one that fails otherwise. */
    fun asked(pod: KubePod): PullLogins? {
      val failure = PodFailure.of(pod)
      if (failure.image == null || failure.said?.let(ImagePull::wantsLogin) != true) return null
      val container = PodLogs.target(pod, preferPrevious = true).container
      val image = (pod.spec.initContainers + pod.spec.containers).firstOrNull { it.name == container }?.image?.ifEmpty { null } ?: return null
      return PullLogins(image, pod.spec.imagePullSecrets.map { it.name }.filter { it.isNotEmpty() }.distinct())
    }

    /** What each of the pull [secrets] of [namespace] holds; one whose read failed or was refused is left out. */
    suspend fun read(client: KubeClient, namespace: String, secrets: List<String>): Map<String, Held> = coroutineScope {
      secrets.map { name -> async { one(client, namespace, name)?.let { name to it } } }.awaitAll().filterNotNull().toMap()
    }

    private suspend fun one(client: KubeClient, namespace: String, name: String): Held? =
      runCatching { client.raw(KubeClient.collection("/api/v1", "secrets", namespace) + "/" + name) }
        .fold({ s -> s.text("type").orEmpty().let { if (it == TYPE_JSON || it == TYPE_CFG) Held.Registries(registries(s)) else Held.Unused(it) } }, { e -> Held.Missing.takeIf { (e as? KubeApiException)?.code == 404 } })

    /**
     * The registries the pull [secret] has a login for, under the one key the kubelet reads for its
     * type; an entry left empty, as Docker writes when it keeps its logins elsewhere, has none.
     */
    fun registries(secret: JsonObject): List<String> {
      val logins =
        when (secret.text("type")) {
          TYPE_JSON -> config(secret, ".dockerconfigjson")?.at("auths")
          TYPE_CFG -> config(secret, ".dockercfg")
          else -> null
        }
      return (logins as? JsonObject).orEmpty().filterValues { login -> LOGIN.any { !login.text(it).isNullOrBlank() } }.keys.toList()
    }

    private fun config(secret: JsonObject, key: String): JsonObject? =
      secret.text("data", key)?.let { runCatching { Json.parseToJsonElement(Base64.getDecoder().decode(it).decodeToString()) as? JsonObject }.getOrNull() }

    private val LOGIN = listOf("auth", "username", "password")

    /** The registry of [image], Docker Hub for one that names none. */
    fun registry(image: String): String = image.substringBefore('/', "").takeIf { '.' in it || ':' in it || it == "localhost" } ?: HUB

    /**
     * Whether the kubelet gives the registry of [image] the login written under [key]: the same
     * port, a host whose parts fit (`*.azurecr.io`), and a path the one of the image starts with.
     */
    fun matches(key: String, image: String): Boolean {
      val registry = registry(image)
      // "nginx" is "docker.io/library/nginx".
      val repository = if (registry == HUB) image.removePrefix("$HUB/").let { if ('/' in it) it else "library/$it" } else image.substringAfter('/')
      val (host, path) = split(key)
      return (fits(host, registry) || (registry == HUB && host == HUB_INDEX)) && "/$repository".startsWith(path)
    }

    private fun fits(host: String, registry: String): Boolean {
      val parts = host.substringBefore(':').split('.')
      val of = registry.substringBefore(':').split('.')
      return host.substringAfter(':', "") == registry.substringAfter(':', "") && parts.size == of.size && parts.zip(of).all { (glob, part) -> glob.split('*').joinToString(".*") { Regex.escape(it) }.toRegex().matches(part) }
    }

    /** The host and the path of a [key], "https://index.docker.io/v1/": the version of the API is no part of the path. */
    private fun split(key: String): Pair<String, String> {
      val plain = key.removePrefix("https://").removePrefix("http://")
      val path = plain.indexOf('/').let { if (it < 0) "" else plain.substring(it) }
      return plain.substringBefore('/') to if (path.startsWith("/v1/") || path.startsWith("/v2/")) path.drop(3) else path
    }

    private fun shown(key: String): String = split(key).let { (host, path) -> (if (host == HUB_INDEX) HUB else host) + path.trimEnd('/') }
  }
}
