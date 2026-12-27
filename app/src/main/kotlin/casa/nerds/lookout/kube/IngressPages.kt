package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The page of an Ingress, and what it reads besides it. */
object IngressPages {
  private const val GROUP = "networking.k8s.io"
  private const val CLASS = "IngressClass"

  /**
   * What the page of an Ingress is read with: what answers [behind] the Services that could be read,
   * what the Secrets of its certificates hold ([held]), and whether the class it names is in
   * the cluster ([classFound], null when that is not known).
   */
  data class Related(val behind: Map<Ref, Backend> = emptyMap(), val held: Map<Ref, HostTls.Held> = emptyMap(), val classFound: Boolean? = null)

  /** Each read stands on its own: one that fails is left out. */
  suspend fun related(client: KubeClient, obj: JsonObject, versionOf: VersionOf): Related = coroutineScope {
    val behind = async { Backends.read(client, page(obj).entries.mapNotNull { it.target }, versionOf) }
    val held = async { HostTls.read(client, served(obj)) }
    val classFound = async { obj.text("spec", "ingressClassName")?.ifEmpty { null }?.let { found(client, it) } }
    Related(behind.await(), held.await(), classFound.await())
  }

  private suspend fun found(client: KubeClient, name: String): Boolean? =
    runCatching { client.raw("/apis/$GROUP/v1/ingressclasses/$name") }.fold({ true }, { e -> false.takeIf { (e as? KubeApiException)?.code == 404 } })

  /** The hosts of each TLS section of [ingress], and the Secret it names. */
  fun served(ingress: JsonObject): List<HostTls.Served> {
    val namespace = ingress.text("metadata", "namespace")
    return ingress.list("spec", "tls").flatMap { section ->
      val secrets = listOfNotNull(section.text("secretName")?.ifEmpty { null }?.let { Ref("Secret", namespace, it) })
      section.list("hosts").mapNotNull { it.text() }.map { HostTls.Served(it, it, secrets) }.ifEmpty { listOf(HostTls.Served(null, "*", secrets)) }
    }
  }

  /**
   * An Ingress: class, address, each host and path to its Service, with the address a browser opens
   * for it, then the Service of what no rule takes, and the certificate of each host of its TLS
   * sections. The worst of these leads the page. A class the cluster does not have leads only while no
   * controller gave an address: some take an Ingress by the name alone. That it names none is told until then
   * too, and calmly, as some take it all the same and never write an address.
   */
  fun page(obj: JsonObject, related: Related = Related(), now: Instant = Instant.now()): KindPage {
    val ns = obj.text("metadata", "namespace")
    val address = obj.list("status", "loadBalancer", "ingress").mapNotNull { it.text("ip") ?: it.text("hostname") }
    val sections = obj.list("spec", "tls").map { it.list("hosts").mapNotNull { h -> h.text() } }
    val named = obj.text("spec", "ingressClassName")?.ifEmpty { null }
    val noClass = related.classFound == false
    val rows =
      listOfNotNull(
        (named ?: obj.at("metadata", "annotations", "kubernetes.io/ingress.class")?.text())?.let { row(R.string.label_class, if (noClass) listOf(raw(it), txt(R.string.ingress_class_missing)).joined(" · ") else raw(it)) }
          ?: if (address.isEmpty()) row(R.string.label_class, txt(R.string.ingress_class_unnamed)) else null,
        row(R.string.label_address, if (address.isEmpty()) txt(R.string.ingress_no_address) else raw(address.joinToString())),
        if (sections.isEmpty()) row(R.string.label_tls, txt(R.string.word_no)) else null,
      )
    val lines = mutableListOf<Pair<String, ObjectState?>>()
    fun line(title: String, backend: JsonElement?, url: String? = null): Entry? {
      val svc = backend?.at("service") ?: return null
      val name = svc.at("name")?.text() ?: return null
      val port = svc.at("port", "number")?.text() ?: svc.at("port", "name")?.text()
      val target = Ref("Service", ns, name)
      val fares = related.behind[target]?.let { Backends.state(it, port) }
      lines += name to fares
      return Entry(title, listOfNotNull(raw("→ $name${port?.let { ":$it" }.orEmpty()}"), fares?.headline).joined(" · "), ok = Backends.ok(related.behind[target], fares), target = target, url = url, look = fares?.health == PageHealth.WARN)
    }
    val entries =
      obj.list("spec", "rules").flatMap { rule ->
        val host = rule.text("host")
        rule.list("http", "paths").mapNotNull { p ->
          val path = p.text("path")
          line("${host ?: "*"}${path ?: "/"}", p.at("backend"), HostUrl.ingress(host, path, sections))
        }
      } + listOfNotNull(line("defaultBackend", obj.at("spec", "defaultBackend")))
    val certificates = HostTls.lines(served(obj), related.held, now)
    val served = certificates.count { it.state?.health != PageHealth.FAIL }
    val unclassed = named?.takeIf { noClass && address.isEmpty() }?.let { ObjectState(txt(R.string.ingress_no_class, it), null, PageHealth.FAIL) }
    val told = listOfNotNull(unclassed, Backends.lead(lines), HostTls.lead(certificates))
    val lead = told.firstOrNull { it.health == PageHealth.FAIL } ?: told.firstOrNull()
    return KindPage(
      // Of the only one, the headline and its line say how it fares.
      listOfNotNull(Stat(raw("$served/${certificates.size}"), txt(R.string.label_tls), warn = served > 0, failed = served == 0).takeIf { served < certificates.size && certificates.size > 1 }),
      rows,
      txt(R.string.list_routes),
      entries,
      headline = lead?.headline,
      problem = lead?.problem,
      health = lead?.health,
      links = listOfNotNull(named?.takeIf { related.classFound == true }?.let { txt(R.string.link_class) to Ref(CLASS, null, it, GROUP) }),
      empty = txt(R.string.route_no_service),
      lists = if (certificates.isEmpty()) emptyList() else listOf(EntryList("tls", txt(R.string.list_certificates), certificates.map { it.entry })),
    )
  }
}
