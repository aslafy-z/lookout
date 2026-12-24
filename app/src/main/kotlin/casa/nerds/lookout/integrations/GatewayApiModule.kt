package casa.nerds.lookout.integrations

import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.VersionOf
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

  override fun problems(read: GatewayLists, now: Instant): List<AttentionItem.OfModule> = emptyList()

  override fun groupTitle(trouble: String): Int? = null
}
