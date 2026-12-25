package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.NamedBy
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.RoutedBy
import casa.nerds.lookout.kube.ServedWith
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The lists of the Gateway API Now reads: the Gateways, and the [routes] of the kinds that carry most of the traffic, each with its kind. */
data class GatewayLists(val gateways: List<JsonObject>, val routes: List<GatewayPages.Obj> = emptyList())

/** The sorts of trouble of the Gateway API: items in the same one share a card. */
object GatewayWord {
  const val GATEWAY = "gateway"
  const val LISTENER = "listener"
  const val REFUSED = "refused"
  const val UNRESOLVED = "unresolved"
}

/** The Gateways that are not programmed or have a listener down, and the routes a gateway refuses or cannot resolve. */
object GatewayApiModule : IntegrationModule<GatewayLists> {
  private const val GATEWAY = "Gateway"

  /** The kinds of route listed, a list each on every read, with their plurals. */
  private val ROUTES = listOf("HTTPRoute" to "httproutes", "GRPCRoute" to "grpcroutes")

  override val kind = IntegrationKind.GATEWAY_API

  override val known =
    // v1 is v1beta1 promoted without a change of shape.
    Known.each(GatewayPages.GROUP, listOf("v1", "v1beta1"), GATEWAY, "GatewayClass", "HTTPRoute", "ReferenceGrant") +
      // As the experimental channel v1.7.0 serves them: its v1alpha2 and v1alpha3 routes have the fields of v1.
      Known(GatewayPages.GROUP, "GRPCRoute", listOf("v1")) +
      Known(GatewayPages.GROUP, "TLSRoute", listOf("v1", "v1alpha3", "v1alpha2")) +
      Known.each(GatewayPages.GROUP, listOf("v1", "v1alpha2"), "TCPRoute", "UDPRoute")

  override val lists = (listOf("gateways") + ROUTES.map { it.second }).map { Listed(GatewayPages.GROUP, it) }.toSet()

  override val watched = mapOf(GatewayPages.GROUP to setOf(GATEWAY) + ROUTES.map { it.first })

  override val reasonClass = "gateway"

  /** Each kind is read on its own: who writes the routes of a namespace may not list the Gateways of the cluster. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): GatewayLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val gateways = async { kept(kinds, kube, versionOf, GatewayPages.GROUP, GATEWAY, "gateways") }
    val routes = ROUTES.map { (kind, plural) -> async { kept(kinds, kube, versionOf, GatewayPages.GROUP, kind, plural).map { GatewayPages.Obj(kind, it) } } }
    GatewayLists(gateways.await(), routes.awaitAll().flatten()).also { kinds.check() }
  }

  /**
   * Failing first; of the same severity the Gateways, which every route goes through, then the
   * routes. A Gateway that is down says how many routes it holds back, and stands for those of
   * them that are refused or unanswered because of it.
   */
  override fun problems(read: GatewayLists, now: Instant): List<AttentionItem.OfModule> {
    val down = read.gateways.mapNotNull { g -> GatewayPages.gatewayTrouble(g, now)?.let { Attention.named(g) to it } }.toMap()
    val routes = read.routes.map { Route(it, GatewayPages.heldBy(it.json, down), GatewayPages.routeTrouble(it.json, now)) }
    val gateways =
      down.map { (at, trouble) ->
        val held = routes.filter { at in it.heldBy }
        val word = if (trouble.listeners == null) GatewayWord.GATEWAY else GatewayWord.LISTENER
        item(Subject(GATEWAY, at.first, at.second), trouble.trouble, word).copy(holds = held.size, standsFor = held.filter { it.waits }.map { it.subject })
      }
    val own = routes.filter { !it.waits }.mapNotNull { r -> r.trouble?.let { item(r.subject, it.trouble, if (it.refused) GatewayWord.REFUSED else GatewayWord.UNRESOLVED) } }
    return listOf(gateways, own).flatMap { items -> items.sortedWith(compareBy({ it.namespace }, { it.name })) }.sortedBy { it.severity }
  }

  /** A route with the Gateways that hold it back, and what is wrong with it. */
  private class Route(route: GatewayPages.Obj, val heldBy: List<Pair<String, String>>, val trouble: GatewayPages.RouteTrouble?) {
    val subject = Attention.named(route.json).let { (namespace, name) -> Subject(route.kind, namespace, name) }

    /** Whether it is refused or unanswered because of those Gateways. */
    val waits = heldBy.isNotEmpty() && trouble?.refused == true
  }

  private fun item(of: Subject, trouble: Trouble, word: String) =
    AttentionItem.OfModule(kind, of.kind, GatewayPages.GROUP, of.namespace, of.name, trouble.message, trouble.failing, word)

  /** The routes of the namespace of the Service [of], and those of the namespaces a ReferenceGrant there lets in. */
  override suspend fun routes(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found {
    val namespace = of.namespace ?: return NamedBy.Found()
    return of.among(kind, GatewayPages.GROUP, GatewayPages.ROUTE_KINDS, versionOf) { sending(namespace, of.name, kube, versionOf) }
  }

  private suspend fun sending(namespace: String, service: String, kube: KubeClient, versionOf: VersionOf): NamedBy.Found = coroutineScope {
    val own = GatewayPages.ROUTE_KINDS.map { async { routes(kube, versionOf, it, namespace) } }
    val grantsRead = async { IntegrationReads.within(kube, versionOf, GatewayPages.GROUP, "ReferenceGrant", "referencegrants", namespace) }
    val grants = grantsRead.await().orEmpty()
    val others =
      grants.flatMap { it.list("spec", "from") }
        .mapNotNull { from -> from.text("namespace")?.takeIf { it != namespace }?.let { from.text("kind").orEmpty() to it } }
        .filter { (kind, _) -> kind in GatewayPages.ROUTE_KINDS }
        .distinct()
        .filter { (kind, from) -> grants.any { GatewayPages.allows(it, GatewayPages.CrossRef(kind, from, "", "Service", namespace, service)) } }
        .map { (kind, from) -> async { routes(kube, versionOf, kind, from) } }
    val read = (own + others).awaitAll()
    val now = Instant.now()
    val unread = read.filter { it.second == null }.map { it.first }.distinct() + listOfNotNull("ReferenceGrant".takeIf { grantsRead.await() == null })
    NamedBy.Found(read.flatMap { it.second.orEmpty() }.mapNotNull { RoutedBy.route(it, namespace, service, now) }, unread)
  }

  /** The Gateways that serve with the certificate of the Secret [of], of any namespace: a ReferenceGrant lets them name it. */
  override suspend fun needing(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found {
    if (!ServedWith.certificate(of.json())) return NamedBy.Found()
    return of.among(kind, GatewayPages.GROUP, listOf(GATEWAY), versionOf) {
      val secret = Ref("Secret", of.namespace, of.name)
      val gateways = runCatching { IntegrationReads.gone404 { IntegrationReads.listed(kube, versionOf, GatewayPages.GROUP, GATEWAY, "gateways") } }.getOrNull()
      val inPart = gateways == null || kube.access.leftOut(Listed(GatewayPages.GROUP, "gateways"))
      NamedBy.Found(gateways.orEmpty().mapNotNull { ServedWith.line(GATEWAY, GatewayPages.GROUP, it, GatewayPages.served(it), secret) }, if (inPart) listOf(GATEWAY) else emptyList())
    }
  }

  /** The routes of [kind] in [namespace], beside their kind; null when they could not be read. */
  private suspend fun routes(kube: KubeClient, versionOf: VersionOf, kind: String, namespace: String): Pair<String, List<GatewayPages.Obj>?> =
    kind to IntegrationReads.within(kube, versionOf, GatewayPages.GROUP, kind, "${kind.lowercase()}s", namespace)?.map { GatewayPages.Obj(kind, it) }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      GatewayWord.GATEWAY -> R.string.now_group_gateways
      GatewayWord.LISTENER -> R.string.now_group_gateway_listeners
      GatewayWord.REFUSED -> R.string.now_group_routes_refused
      else -> R.string.now_group_routes_unresolved
    }
}
