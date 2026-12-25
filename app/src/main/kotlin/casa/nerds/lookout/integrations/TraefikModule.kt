package casa.nerds.lookout.integrations

import casa.nerds.lookout.integrations.TraefikPages.GROUP
import casa.nerds.lookout.integrations.TraefikPages.MIDDLEWARE
import casa.nerds.lookout.integrations.TraefikPages.MIDDLEWARES
import casa.nerds.lookout.integrations.TraefikPages.ROUTE
import casa.nerds.lookout.integrations.TraefikPages.ROUTES
import casa.nerds.lookout.integrations.TraefikPages.SERVICE
import casa.nerds.lookout.integrations.TraefikPages.TCP_MIDDLEWARE
import casa.nerds.lookout.integrations.TraefikPages.TCP_ROUTE
import casa.nerds.lookout.integrations.TraefikPages.TLS_OPTION
import casa.nerds.lookout.integrations.TraefikPages.UDP_ROUTE
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Backends
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.FormCustom
import casa.nerds.lookout.kube.HostTls
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Named
import casa.nerds.lookout.kube.Naming
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** Traefik: the pages of its routes and of what they go through, and its part of what sends traffic to a Service. */
object TraefikModule : IntegrationModule<Unit> {
  override val kind = IntegrationKind.TRAEFIK

  private val KINDS = ROUTES + MIDDLEWARES + SERVICE + TLS_OPTION

  /** As Traefik v3.8 serves them. */
  override val known = Known.each(GROUP, listOf("v1alpha1"), *KINDS.toTypedArray())

  override val searched = listOf(ROUTE, TCP_ROUTE, UDP_ROUTE, MIDDLEWARE, SERVICE).map { ResourceType(it, GROUP, "v1alpha1", plural(it), namespaced = true) }

  override val lists = emptySet<Listed>()

  override val watched = emptyMap<String, Set<String>>()

  override suspend fun read(kube: KubeClient, versionOf: VersionOf) = Unit

  override fun problems(read: Unit, now: Instant): List<AttentionItem.OfModule> = emptyList()

  override fun groupTitle(trouble: String): Int? = null

  private fun plural(kind: String) = kind.lowercase() + "s"

  private val service = listOf(Named("Service", sets = mapOf("kind" to "Service")), Named(SERVICE, GROUP, sets = mapOf("kind" to SERVICE)))
  private val secret = listOf(Named("Secret"))
  private val forms =
    mapOf(
      ROUTE to Naming("services.name" to service, "middlewares.name" to listOf(Named(MIDDLEWARE, GROUP)), "options.name" to listOf(Named(TLS_OPTION, GROUP)), "parentRefs.name" to listOf(Named(ROUTE, GROUP)), "tls.secretName" to secret),
      TCP_ROUTE to Naming("services.name" to listOf(Named("Service")), "middlewares.name" to listOf(Named(TCP_MIDDLEWARE, GROUP)), "options.name" to listOf(Named(TLS_OPTION, GROUP)), "tls.secretName" to secret),
      UDP_ROUTE to Naming("services.name" to listOf(Named("Service"))),
      MIDDLEWARE to
        Naming("middlewares.name" to listOf(Named(MIDDLEWARE, GROUP)), "service.name" to service, "basicAuth.secret" to secret, "digestAuth.secret" to secret, "redis.secret" to secret, "tls.caSecret" to secret, "tls.certSecret" to secret),
      SERVICE to Naming("services.name" to service, "mirrors.name" to service, "mirroring.name" to service, "service.name" to service, "fallback.name" to service),
    )

  override fun form(group: String, kind: String): FormCustom? = forms[kind].takeIf { group == GROUP }

  override val sensitive = setOf(MIDDLEWARE)

  override fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> = if (group == GROUP && kind == MIDDLEWARE) TraefikPages.credentials(obj) else emptyList()

  /** With the objects it names, and for all but a route, what uses it in any namespace. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    if (of.group != GROUP || of.kind !in KINDS) return@coroutineScope null
    val users = async { users(of, kube, versionOf) }
    val obj = of.json()
    val refs = TraefikPages.refs(of.kind, obj)
    val behind = async { Backends.read(kube, refs, versionOf) }
    val held = async { if (of.kind in ROUTES) HostTls.read(kube, TraefikPages.served(obj)) else emptyMap() }
    val named = refs.filter { it.kind != "Service" }.map { ref -> async { named(ref, kube, versionOf) } }.awaitAll().filterNotNull().toMap()
    TraefikPages.of(of.kind, obj, TraefikPages.Related(behind.await(), named, held.await(), users.await()))
  }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = if (group == GROUP) TraefikPages.of(kind, obj, now = now) else null

  /** The object at [ref], with null when it is missing; null when that is not known. Of a Secret only that it is there is asked. */
  private suspend fun named(ref: Ref, kube: KubeClient, versionOf: VersionOf): Pair<Ref, JsonObject?>? {
    val api = if (ref.group == null) "/api/v1" else versionOf(GROUP, ref.kind)?.let { "/apis/$GROUP/$it" } ?: return null
    val path = KubeClient.collection(api, plural(ref.kind), ref.namespace) + "/" + ApiPath.segment(ref.name)
    return try {
      ref to if (ref.group == null) kube.metadataOf(path) else kube.raw(path)
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      if ((e as? KubeApiException)?.code == 404) ref to null else null
    }
  }

  /** What uses [of], anything but a route; null for a route, or when a kind could not be read: none is told as unused then. */
  private suspend fun users(of: PageObject, kube: KubeClient, versionOf: VersionOf): List<Pair<String, JsonObject>>? = coroutineScope {
    val kinds =
      when (of.kind) {
        MIDDLEWARE -> listOf(ROUTE, MIDDLEWARE)
        TCP_MIDDLEWARE -> listOf(TCP_ROUTE)
        SERVICE -> listOf(ROUTE, SERVICE, MIDDLEWARE)
        TLS_OPTION -> listOf(ROUTE, TCP_ROUTE)
        else -> return@coroutineScope null
      }
    val self = Ref(of.kind, of.namespace, of.name, GROUP)
    val read = kinds.map { kind -> async { users(self, kind, kube, versionOf) } }.awaitAll()
    if (null in read) null else read.filterNotNull().flatten()
  }

  /** The objects of [kind] that name [self]; null when they could not be read. */
  private suspend fun users(self: Ref, kind: String, kube: KubeClient, versionOf: VersionOf): List<Pair<String, JsonObject>>? =
    try {
      IntegrationReads.listed(kube, versionOf, GROUP, kind, plural(kind)).filter { self in TraefikPages.refs(kind, it) }.map { kind to it }
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      null
    }

  /** The routes and TraefikServices of the namespace of the Service [of]. */
  override suspend fun routes(of: PageObject, kube: KubeClient, versionOf: VersionOf): List<Entry> = coroutineScope {
    val namespace = of.namespace
    if (namespace == null || of.found.none { it.kind == kind && !it.unread }) return@coroutineScope emptyList()
    val service = Ref("Service", namespace, of.name)
    (ROUTES + SERVICE)
      .map { kind -> async { IntegrationReads.labelled(kube, versionOf, GROUP, kind, plural(kind), namespace).mapNotNull { TraefikPages.sends(kind, it, service) } } }
      .awaitAll()
      .flatten()
  }
}
