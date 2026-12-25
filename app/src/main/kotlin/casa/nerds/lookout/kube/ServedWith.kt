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

/** What needs a Secret besides pods, for its page and the sheet of its deletion: the Ingresses, the gateways and the routes that serve with its certificate, a line each. */
object ServedWith {
  /** The key of the list on the page. */
  const val KEY = "served-with"
  private const val INGRESSES = "/apis/networking.k8s.io/v1"
  private const val TLS = "kubernetes.io/tls"

  /** The types a Secret somebody wrote may have: the others are kept by Helm or by Kubernetes, or hold a login to a registry. */
  private val WRITTEN = setOf(null, "Opaque", TLS, "kubernetes.io/basic-auth")

  /** Whether [secret] holds a certificate a host may be served with. */
  fun certificate(secret: JsonObject): Boolean = secret.text("type") == TLS || secret.at("data", "tls.crt") != null

  /** The list of the Secret [of], the Ingresses of its namespace first, then what each integration has; null without any. A kind that could not be read is left out. */
  suspend fun read(client: KubeClient, of: PageObject, versionOf: VersionOf): EntryList? = coroutineScope {
    val namespace = of.namespace
    if (of.kind != "Secret" || of.group.isNotEmpty() || namespace == null) return@coroutineScope null
    val secret = of.json()
    if (secret.text("type") !in WRITTEN) return@coroutineScope null
    val ingresses =
      async { if (certificate(secret)) runCatching { IntegrationReads.items(client.raw(KubeClient.collection(INGRESSES, "ingresses", namespace))) }.getOrDefault(emptyList()) else emptyList() }
    val others = async { IntegrationModules.needing(of, client, versionOf) }
    val ref = Ref("Secret", namespace, of.name)
    val entries = ingresses.await().mapNotNull { line("Ingress", null, it, IngressPages.served(it), ref) } + others.await()
    EntryList(KEY, txt(R.string.list_used_by), entries).takeIf { entries.isNotEmpty() }
  }

  /** The line of [obj], of [kind] in [group], when one of the certificates it is [served] with is in [secret]: the hosts it serves with it. */
  fun line(kind: String, group: String?, obj: JsonObject, served: List<HostTls.Served>, secret: Ref): Entry? {
    val hosts = served.filter { secret in it.secrets }.map { it.title }.ifEmpty { return null }
    val name = obj.text("metadata", "name").orEmpty()
    val own = obj.text("metadata", "namespace")
    return Entry(name, listOfNotNull(raw(kind), own?.takeIf { it != secret.namespace }?.let(::raw), RoutedBy.said(hosts)).joined(" · "), target = Ref(kind, own, name, group))
  }
}
