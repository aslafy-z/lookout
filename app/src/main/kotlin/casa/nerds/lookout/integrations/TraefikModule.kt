package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.TraefikPages.GROUP
import casa.nerds.lookout.integrations.TraefikPages.MIDDLEWARE
import casa.nerds.lookout.integrations.TraefikPages.MIDDLEWARES
import casa.nerds.lookout.integrations.TraefikPages.ROUTE
import casa.nerds.lookout.integrations.TraefikPages.ROUTES
import casa.nerds.lookout.integrations.TraefikPages.SERVICE
import casa.nerds.lookout.integrations.TraefikPages.TCP_MIDDLEWARE
import casa.nerds.lookout.integrations.TraefikPages.TCP_ROUTE
import casa.nerds.lookout.integrations.TraefikPages.TLS_OPTION
import casa.nerds.lookout.integrations.TraefikPages.TLS_STORE
import casa.nerds.lookout.integrations.TraefikPages.TRANSPORTS
import casa.nerds.lookout.integrations.TraefikPages.UDP_ROUTE
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Backends
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.FormCustom
import casa.nerds.lookout.kube.HostTls
import casa.nerds.lookout.kube.Kept
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Named
import casa.nerds.lookout.kube.NamedBy
import casa.nerds.lookout.kube.Naming
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.VersionOf
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The names of the objects of a kind, by namespace, and the namespaces they were read in, null for every one. */
class TraefikNames(private val names: Set<Pair<String, String>>, private val within: Set<String>? = null) {
  /** Whether the object at [ref] is known to be missing: nothing is told of a namespace that was not read. */
  fun lacks(ref: Ref): Boolean = ref.namespace.orEmpty().let { (within == null || it in within) && it to ref.name !in names }
}

/** What Now reads of Traefik: its [routes], each with its kind, its [services], and the [names] of what they may point at, by kind; a kind that could not be read is absent. */
data class TraefikLists(val routes: List<Pair<String, JsonObject>>, val services: List<JsonObject> = emptyList(), val names: Map<String, TraefikNames> = emptyMap())

/** Traefik: the routes it leaves out, for what they name and the cluster lacks, the pages of its kinds, and its part of what sends traffic to a Service. */
object TraefikModule : IntegrationModule<TraefikLists> {
  override val kind = IntegrationKind.TRAEFIK

  private val KINDS = ROUTES + MIDDLEWARES + SERVICE + TLS_OPTION

  /** The kinds that may name a Secret; the last three have no page of their own. */
  private val NEEDING = listOf(ROUTE, TCP_ROUTE, MIDDLEWARE, TLS_OPTION, TLS_STORE) + TRANSPORTS

  /** As Traefik v3.8 serves them. */
  override val known = Known.each(GROUP, listOf("v1alpha1"), *(KINDS + NEEDING).distinct().toTypedArray())

  override val searched = listOf(ROUTE, TCP_ROUTE, UDP_ROUTE, MIDDLEWARE, SERVICE).map { ResourceType(it, GROUP, "v1alpha1", plural(it), namespaced = true) }

  override val lists = KINDS.map { Listed(GROUP, plural(it)) }.toSet() + Listed.SERVICES

  override val watched = mapOf(GROUP to ROUTES.toSet() + SERVICE)

  /** The routes first: what they name is read only by the kinds they name. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): TraefikLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val routes = ROUTES.map { kind -> async { kind to held(kind, kube, versionOf, kinds) } }.awaitAll()
    kinds.check()
    val named = routes.flatMap { (kind, held) -> held?.first.orEmpty().flatMap { TraefikPages.refs(kind, it) } }.map { it.kind }.toSet()
    val services = async { if (SERVICE in named) held(SERVICE, kube, versionOf, kinds) else null }
    val others = (MIDDLEWARES + TLS_OPTION).filter { it in named }.map { kind -> async { kind to held(kind, kube, versionOf, kinds) } }
    val core = async { if (CORE in named || SERVICE in named) serviceNames(kube) else null }
    val names = (routes + others.awaitAll() + (SERVICE to services.await())).mapNotNull { (kind, held) -> held?.let { kind to it.second } } + listOfNotNull(core.await()?.let { CORE to it })
    TraefikLists(routes.flatMap { (kind, held) -> held?.first.orEmpty().map { kind to it } }, services.await()?.first.orEmpty(), names.toMap())
  }

  private const val CORE = "Service"

  /** The objects of [kind] with their names; null when the cluster does not serve it or the credentials may not list it, which [kinds] keeps. */
  private suspend fun held(kind: String, kube: KubeClient, versionOf: VersionOf, kinds: IntegrationReads.Kinds): Pair<List<JsonObject>, TraefikNames>? {
    val version = versionOf(GROUP, kind) ?: return null
    return try {
      val read = kube.access.perScope(Listed(GROUP, plural(kind))) { namespace -> IntegrationReads.items(kube.raw(KubeClient.collection("/apis/$GROUP/$version", plural(kind), namespace))) }
      kinds.answered = true
      val items = read.values.flatten()
      items to TraefikNames(items.map(Attention::named).toSet(), within(read.keys))
    } catch (e: ListRefusedException) {
      kinds.refusals += e
      null
    } catch (e: KubeApiException) {
      if (e.code == 404) null else throw e
    }
  }

  /** The names of the Services; null when they may not be listed, or when one of them did not read: it would be told as missing. */
  private suspend fun serviceNames(kube: KubeClient): TraefikNames? =
    try {
      val read = kube.access.perScope(Listed.SERVICES) { kube.listMetadata(ResourceTypes.forKind(CORE)!!, it) }
      if (read.values.any { Kept.unread(it) > 0 }) null else TraefikNames(read.values.flatten().map { it.namespace.orEmpty() to it.name }.toSet(), within(read.keys))
    } catch (_: ListRefusedException) {
      null
    }

  /** The namespaces of the [scopes] a list was read in, null when one is the whole cluster. */
  private fun within(scopes: Set<String?>): Set<String>? = if (null in scopes) null else scopes.filterNotNull().toSet()

  /**
   * The TraefikServices left out, each with the count of the routes it takes along, which it stands
   * for, then the routes left out, or short of a Service, for what they name themselves.
   */
  override fun problems(read: TraefikLists, now: Instant): List<AttentionItem.OfModule> {
    val refs = read.routes.associate { (kind, o) -> subject(kind, o) to TraefikPages.refs(kind, o) }
    val missing = (refs.values.flatten() + read.services.flatMap { TraefikPages.refs(SERVICE, it) }).distinct().filter { read.names[it.kind]?.lacks(it) == true }
    val (core, own) = missing.partition { it.group == null }
    val related = TraefikPages.Related(core.associateWith { Backends.MISSING }, own.associateWith { null })
    val services =
      Attention.troubled(read.services) { TraefikPages.trouble(SERVICE, it, related, now) }.map { (namespace, name, t) ->
        val held = refs.filterValues { Ref(SERVICE, namespace, name, GROUP) in it }.keys
        item(Subject(SERVICE, namespace, name), t, LEFT_OUT).copy(holds = held.size, standsFor = held.toList())
      }
    val routes =
      ROUTES.flatMap { kind ->
        Attention.troubled(read.routes.filter { it.first == kind }.map { it.second }) { TraefikPages.trouble(kind, it, related, now) }.map { (namespace, name, t) -> item(Subject(kind, namespace, name), t, UNRESOLVED) }
      }
    val told = routes.map { Subject(it.kind, it.namespace, it.name) }.toSet()
    return (services.map { s -> s.copy(standsFor = s.standsFor - told) } + routes).sortedBy { it.severity }
  }

  private const val LEFT_OUT = "left-out"
  private const val UNRESOLVED = "unresolved"

  private fun subject(kind: String, obj: JsonObject): Subject = Attention.named(obj).let { (namespace, name) -> Subject(kind, namespace, name) }

  private fun item(of: Subject, trouble: Trouble, word: String) = AttentionItem.OfModule(kind, of.kind, GROUP, of.namespace, of.name, trouble.message, trouble.failing, word)

  override fun groupTitle(trouble: String): Int = if (trouble == LEFT_OUT) R.string.now_group_traefik_services else R.string.now_group_traefik_routes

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
  override suspend fun routes(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found {
    val service = Ref("Service", of.namespace, of.name)
    return around(of, ROUTES + SERVICE, kube, versionOf) { kind, obj -> TraefikPages.sends(kind, obj, service) }
  }

  /** What names the Secret [of] in its namespace, the only one Traefik reads it from. */
  override suspend fun needing(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found {
    val secret = Ref("Secret", of.namespace, of.name)
    return around(of, NEEDING, kube, versionOf) { kind, obj -> TraefikPages.needs(kind, obj, secret) }
  }

  /** What [line] says of the objects of [kinds] in the namespace of [of], where Traefik is. */
  private suspend fun around(of: PageObject, kinds: List<String>, kube: KubeClient, versionOf: VersionOf, line: (String, JsonObject) -> Entry?): NamedBy.Found {
    val namespace = of.namespace ?: return NamedBy.Found()
    return of.among(kind, GROUP, kinds, versionOf) {
      coroutineScope {
        kinds
          .map { kind ->
            async {
              val read = IntegrationReads.within(kube, versionOf, GROUP, kind, plural(kind), namespace)
              if (read == null) NamedBy.Found(unread = listOf(kind)) else NamedBy.Found(read.mapNotNull { line(kind, it) })
            }
          }
          .awaitAll()
          .fold(NamedBy.Found()) { found, more -> found + more }
      }
    }
  }
}
