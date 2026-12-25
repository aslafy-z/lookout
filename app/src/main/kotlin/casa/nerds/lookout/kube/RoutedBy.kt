package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.IntegrationReads
import casa.nerds.lookout.integrations.PageObject
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The Ingresses and the routes that send traffic to a Service, for its page: a line each, with the addresses they take for it. */
object RoutedBy {
  /** The addresses a line says before it leaves the others to the page it opens. */
  private const val MOST = 3
  private const val INGRESSES = "/apis/networking.k8s.io/v1"
  private const val ANY = "*"

  /** The list of the Service [of], the Ingresses of its namespace first, then what each integration sends it, with the kinds that could not be read; null when all were and none does. */
  suspend fun read(client: KubeClient, of: PageObject, versionOf: VersionOf): EntryList? = coroutineScope {
    if (of.kind != "Service" || of.group.isNotEmpty() || of.namespace == null) return@coroutineScope null
    val ingresses = async { fromIngresses(client, of.namespace, of.name) }
    val routes = async { IntegrationModules.routes(of, client, versionOf) }
    val found = ingresses.await() + routes.await()
    if (found.nobody) null else EntryList("routed-by", txt(R.string.service_routed_by), found.entries, unread = found.unread)
  }

  private suspend fun fromIngresses(client: KubeClient, namespace: String, service: String): NamedBy.Found {
    val read = runCatching { IntegrationReads.items(client.raw(KubeClient.collection(INGRESSES, "ingresses", namespace))) }.getOrNull()
    return if (read == null) NamedBy.Found(unread = listOf("Ingress")) else NamedBy.Found(read.mapNotNull { ingress(it, service) })
  }

  /** The line of the Ingress [obj], with the first address a browser opens; null when it sends nothing to [service], of its namespace. */
  fun ingress(obj: JsonObject, service: String): Entry? {
    val sections = obj.list("spec", "tls").map { it.list("hosts").mapNotNull { h -> h.text() } }
    val taken =
      obj.list("spec", "rules").flatMap { rule ->
        rule.list("http", "paths").filter { it.text("backend", "service", "name") == service }.map { rule.text("host")?.ifEmpty { null } to it.text("path") }
      }
    val rest = obj.text("spec", "defaultBackend", "service", "name") == service
    if (taken.isEmpty() && !rest) return null
    val addresses = taken.map { (host, path) -> address(host, path) } + listOfNotNull("defaultBackend".takeIf { rest })
    val name = obj.text("metadata", "name").orEmpty()
    return Entry(
      name,
      listOfNotNull(raw("Ingress"), said(addresses)).joined(" · "),
      target = Ref("Ingress", obj.text("metadata", "namespace"), name),
      url = taken.firstNotNullOfOrNull { (host, path) -> HostUrl.ingress(host, path, sections) },
    )
  }

  /**
   * The line of [route], of the Gateway API; null when it sends nothing to [service] of [namespace].
   * One that its gateways refuse or cannot resolve at [now] says why, and one that gives the Service
   * a weight of 0 says so: it gets none of its requests.
   */
  fun route(route: GatewayPages.Obj, namespace: String, service: String, now: Instant): Entry? {
    val own = route.json.text("metadata", "namespace")
    val sent = route.json.list("spec", "rules").map { rule -> rule to rule.list("backendRefs").filter { names(it, own, namespace, service) } }.filter { it.second.isNotEmpty() }
    if (sent.isEmpty()) return null
    val paths = if (route.kind == "HTTPRoute") sent.flatMap { (rule, _) -> rule.list("matches").map { it.text("path", "value") }.ifEmpty { listOf(null) } }.distinct() else listOf(null)
    val hosts = route.json.list("spec", "hostnames").mapNotNull { it.text() }
    val addresses = if (hosts.isEmpty() && route.kind != "HTTPRoute") emptyList() else hosts.ifEmpty { listOf(null) }.flatMap { host -> paths.map { address(host, it) } }
    val idle = sent.all { (_, refs) -> refs.all { it.text("weight") == "0" } }
    val trouble = GatewayPages.routeTrouble(route.json, now)?.trouble
    val name = route.json.text("metadata", "name").orEmpty()
    val facts = listOfNotNull(raw(route.kind), own?.takeIf { it != namespace }?.let(::raw), said(addresses), if (idle) txt(R.string.intg_weight, "0") else null).joined(" · ")
    return Entry(name, listOfNotNull(facts, trouble?.message).joined("\n"), ok = if (trouble?.failing == true) false else null, target = Ref(route.kind, own, name, GatewayPages.GROUP), look = trouble?.failing == false)
  }

  /** Whether the backend [ref] of a route of [own] is [service] of [namespace]. */
  private fun names(ref: JsonElement, own: String?, namespace: String, service: String): Boolean =
    ref.text("group").isNullOrEmpty() && (ref.text("kind") ?: "Service") == "Service" && ref.text("name") == service && (ref.text("namespace") ?: own) == namespace

  /** [host], any when it is null, and [path] unless it is the root. */
  internal fun address(host: String?, path: String?): String = (host ?: ANY) + path?.takeIf { it != "/" }.orEmpty()

  internal fun said(addresses: List<String>) = addresses.distinct().takeIf { it.isNotEmpty() }?.let { raw(few(it, MOST)) }
}
