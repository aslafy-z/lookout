package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.IntegrationReads
import casa.nerds.lookout.integrations.PageObject
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** What needs a Secret besides pods, for its page and the sheet of its deletion: the Ingresses, the gateways and the routes that serve with its certificate, and what copies it out of the cluster, a line each. */
object ServedWith {
  /** The key of the list on the page. */
  const val KEY = "served-with"
  private const val INGRESSES = "/apis/networking.k8s.io/v1"
  private const val TLS = "kubernetes.io/tls"

  /** The types a Secret somebody wrote may have: the others are kept by Helm or by Kubernetes. */
  private val WRITTEN = setOf(null, "Opaque", TLS, "kubernetes.io/basic-auth", "kubernetes.io/ssh-auth", "kubernetes.io/dockerconfigjson", "kubernetes.io/dockercfg")

  /** Whether [secret] holds a certificate a host may be served with. */
  fun certificate(secret: JsonObject): Boolean = secret.text("type") == TLS || secret.at("data", "tls.crt") != null

  /** The list of the Secret [of], the Ingresses of its namespace first, then what each integration has, with the kinds that could not be read; null when all were and none needs it. */
  suspend fun read(client: KubeClient, of: PageObject, versionOf: VersionOf): EntryList? = coroutineScope {
    val namespace = of.namespace
    if (of.kind != "Secret" || of.group.isNotEmpty() || namespace == null) return@coroutineScope null
    val secret = of.json()
    if (secret.text("type") !in WRITTEN) return@coroutineScope null
    val ingresses = async { if (certificate(secret)) fromIngresses(client, Ref("Secret", namespace, of.name)) else NamedBy.Found() }
    val others = async { IntegrationModules.needing(of, client, versionOf) }
    val found = ingresses.await() + others.await()
    if (found.nobody) null else EntryList(KEY, txt(R.string.list_used_by), found.entries, unread = found.unread)
  }

  private suspend fun fromIngresses(client: KubeClient, secret: Ref): NamedBy.Found {
    val read = runCatching { IntegrationReads.items(client.raw(KubeClient.collection(INGRESSES, "ingresses", secret.namespace))) }.getOrNull()
    return if (read == null) NamedBy.Found(unread = listOf("Ingress")) else NamedBy.Found(read.mapNotNull { line("Ingress", null, it, IngressPages.served(it), secret) })
  }

  /** The line of [obj], of [kind] in [group], when one of the certificates it is [served] with is in [secret]: the hosts it serves with it. */
  fun line(kind: String, group: String?, obj: JsonObject, served: List<HostTls.Served>, secret: Ref): Entry? {
    val hosts = served.filter { secret in it.secrets }.map { it.title }.ifEmpty { return null }
    val name = obj.text("metadata", "name").orEmpty()
    val own = obj.text("metadata", "namespace")
    return Entry(name, listOfNotNull(raw(kind), own?.takeIf { it != secret.namespace }?.let(::raw), RoutedBy.said(hosts)).joined(" · "), target = Ref(kind, own, name, group))
  }
}
