package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.kube.Backend
import casa.nerds.lookout.kube.Backends
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.HeaderNames
import casa.nerds.lookout.kube.HostTls
import casa.nerds.lookout.kube.HostUrl
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ObjectState
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.RoutedBy
import casa.nerds.lookout.kube.ServedWith
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The pages of Traefik's kinds. None of them has a status, and Traefik only logs what it cannot
 * build: what is wrong is worked out from the objects they name.
 */
object TraefikPages {
  const val GROUP = "traefik.io"
  const val ROUTE = "IngressRoute"
  const val TCP_ROUTE = "IngressRouteTCP"
  const val UDP_ROUTE = "IngressRouteUDP"
  const val MIDDLEWARE = "Middleware"
  const val TCP_MIDDLEWARE = "MiddlewareTCP"
  const val SERVICE = "TraefikService"
  const val TLS_OPTION = "TLSOption"
  const val TLS_STORE = "TLSStore"
  private const val TCP_TRANSPORT = "ServersTransportTCP"

  /** The kinds of route. */
  val ROUTES = listOf(ROUTE, TCP_ROUTE, UDP_ROUTE)
  val MIDDLEWARES = listOf(MIDDLEWARE, TCP_MIDDLEWARE)

  /** How Traefik speaks TLS to the servers behind it. */
  val TRANSPORTS = listOf("ServersTransport", TCP_TRANSPORT)

  /** The Service of Kubernetes, the kind of what a route sends to unless it says otherwise. */
  private const val CORE = "Service"

  /** The entry point its chart gives a certificate to, for the routes that ask for none. */
  private const val SECURE = "websecure"

  /**
   * What a page reads besides its object: what answers [behind] the Services, the other objects it
   * names ([named], null for one that is missing; one that could not be read is absent), what the
   * Secrets of its certificates hold ([held]), and the objects that use it, each with its kind
   * ([users], null when they could not be read or are not asked for).
   */
  data class Related(val behind: Map<Ref, Backend> = emptyMap(), val named: Map<Ref, JsonObject?> = emptyMap(), val held: Map<Ref, HostTls.Held> = emptyMap(), val users: List<Pair<String, JsonObject>>? = null) {
    fun lacks(ref: Ref?): Boolean = ref != null && ref in named && named[ref] == null
  }

  /** The page of [kind], or null when it has none. */
  fun of(kind: String, obj: JsonObject, related: Related = Related(), now: Instant = Instant.now()): KindPage? =
    when (kind) {
      in ROUTES -> route(kind, obj, related, now)
      in MIDDLEWARES -> middleware(kind, obj, related)
      SERVICE -> service(obj, related)
      TLS_OPTION -> tlsOption(obj, related)
      else -> null
    }

  // References

  /** An object of Traefik that another names: what it is [shown] as, and where it is, null for one of another provider (`auth@file`). */
  private class Named(name: JsonElement, kind: String, own: String?) {
    private val called = name.text("name").orEmpty()
    private val namespace = name.text("namespace")?.ifEmpty { null } ?: own
    val ref: Ref? = refTo(kind, called, namespace)
    val away = ref != null && namespace != own
    val shown: String = if (away) "$namespace/$called" else called
  }

  private fun refTo(kind: String, name: String, namespace: String?): Ref? = if (name.isEmpty() || '@' in name) null else Ref(kind, namespace, name, GROUP.takeIf { kind != CORE })

  /** Where [service], an item of an object of [own], sends traffic: a Service on a port, or a TraefikService. */
  private class Sent(service: JsonElement, own: String?) {
    val name = service.text("name").orEmpty()
    private val namespace = service.text("namespace")?.ifEmpty { null } ?: own
    val target: Ref? = refTo(service.text("kind")?.ifEmpty { null } ?: CORE, name, namespace)
    val port = service.text("port")?.ifEmpty { null }
    val number = port?.all(Char::isDigit) == true

    /** A number between quotes is read as the name of a port, which none can have. */
    val quoted = number && (service.at("port") as? JsonPrimitive)?.isString == true
    val weight = service.text("weight")
    val away = target != null && namespace != own
    val shown = (if (away) "$namespace/" else "") + name + port?.let { ":$it" }.orEmpty()
  }

  /** How the traffic sent somewhere fares, and whether it is [lost] on Traefik: it builds nothing without the object, or its port. */
  private class Fate(val state: ObjectState? = null, val lost: Boolean = false)

  private fun failing(said: Txt) = ObjectState(said, null, PageHealth.FAIL)

  private fun missing(kind: String) = failing(txt(R.string.traefik_missing, kind))

  private fun fate(to: Sent, related: Related): Fate {
    val target = to.target ?: return Fate()
    if (target.kind != CORE) return if (related.lacks(target)) Fate(missing(target.kind), lost = true) else Fate()
    if (to.port == null) return Fate(failing(txt(R.string.traefik_no_port)), lost = true)
    if (to.quoted) return Fate(failing(txt(R.string.traefik_port_quoted, to.port)), lost = true)
    val backend = related.behind[target] ?: return Fate()
    // An ExternalName is sent to on any number.
    val port = to.port.takeUnless { backend.ready == null && to.number }
    return Fate(Backends.state(backend, port), lost = backend == Backends.MISSING || (port != null && backend.ports.isNotEmpty() && port !in backend.ports))
  }

  /** What Traefik does with what [kind] cannot be built from. */
  private fun leftOut(kind: String): Txt =
    txt(
      when (kind) {
        ROUTE -> R.string.traefik_route_left_out
        in ROUTES -> R.string.traefik_connections_left_out
        else -> R.string.traefik_users_left_out
      }
    )

  private fun middlewares(kind: String) = if (kind == ROUTE || kind == MIDDLEWARE) MIDDLEWARE else TCP_MIDDLEWARE

  /** The line of [to]: where it goes under [title], its share, and how it fares. */
  private fun line(to: Sent, fate: Fate, related: Related, title: String? = null, share: Txt? = null, more: List<Txt> = emptyList(), url: String? = null): Entry {
    val facts = listOfNotNull(title?.let { raw("→ ${to.shown}") }, share, if (to.away) txt(R.string.traefik_other_namespace) else null, fate.state?.headline)
    return Entry(
      title ?: to.shown,
      (listOfNotNull(facts.takeIf { it.isNotEmpty() }?.joined(" · ")) + more).takeIf { it.isNotEmpty() }?.joined("\n"),
      ok = Backends.ok(to.target?.let { related.behind[it] }, fate.state),
      target = to.target,
      url = url,
      look = fate.state?.health == PageHealth.WARN,
    )
  }

  /** The middlewares [all], each once, with their type or that they are missing. */
  private fun listed(all: List<Named>, related: Related): List<Entry> =
    all.distinctBy { it.ref ?: it.shown }.map { m ->
      val lacking = related.lacks(m.ref)
      val said = if (lacking) txt(R.string.traefik_missing, m.ref?.kind.orEmpty()) else m.ref?.let { related.named[it] }?.let(::type)?.let(::raw)
      val facts = listOfNotNull(said, if (m.away) txt(R.string.traefik_other_namespace) else null)
      Entry(m.shown, facts.takeIf { it.isNotEmpty() }?.joined(" · "), ok = false.takeIf { lacking }, target = m.ref)
    }

  private fun Named.lost(related: Related): Pair<String, ObjectState>? = ref?.takeIf(related::lacks)?.let { shown to missing(it.kind) }

  // Routes

  private fun rules(obj: JsonObject): List<JsonElement> = obj.list("spec", "routes")

  private fun options(obj: JsonObject): Named? = obj.at("spec", "tls", "options")?.takeIf { !it.text("name").isNullOrEmpty() }?.let { Named(it, TLS_OPTION, obj.namespace()) }

  /**
   * What is wrong with the TLS [options] the route [obj] names. Those called `default` are the ones
   * of every route that names none, and Traefik finds them under no other name. A TCP route that
   * passes its TLS through reads none.
   */
  private fun optionsTrouble(kind: String, obj: JsonObject, options: Named, related: Related): ObjectState? {
    val ref = options.ref ?: return null
    if (kind != ROUTE && obj.text("spec", "tls", "passthrough") == "true") return null
    val said = if (ref.name == DEFAULT) txt(R.string.traefik_options_default_named) else if (related.lacks(ref)) txt(R.string.traefik_missing, ref.kind) else return null
    return ObjectState(raw("${options.shown}: ") + said, if (kind == ROUTE) leftOut(kind) else txt(R.string.traefik_connections_closed), PageHealth.FAIL)
  }

  /** The name of the TLSOption for the routes that name none. */
  private const val DEFAULT = "default"

  private fun parents(obj: JsonObject): List<Named> = obj.list("spec", "parentRefs").map { Named(it, ROUTE, obj.namespace()) }

  private fun secure(obj: JsonObject): Boolean = obj.at("spec", "tls") is JsonObject || obj.list("spec", "entryPoints").any { it.text() == SECURE }

  /** The certificate each host of the route [obj] is served with, where it names a Secret. */
  fun served(obj: JsonObject): List<HostTls.Served> {
    val secret = obj.text("spec", "tls", "secretName")?.ifEmpty { null }?.let { Ref("Secret", obj.namespace(), it) } ?: return emptyList()
    val hosts = rules(obj).flatMap { TraefikRule.addresses(it.text("match").orEmpty()) }.map { it.host }.distinct()
    return hosts.ifEmpty { listOf(null) }.map { HostTls.Served(it, it ?: "*", listOf(secret)) }
  }

  /** A rule of a route: where it sends, how each fares, the middleware that is [gone], and what Traefik leaves the rule out for ([lost]), null when it builds it. */
  private class Rule(val match: String?, val through: List<Named>, val sent: List<Sent>, val fates: List<Fate>, val gone: Pair<String, ObjectState>?, val lost: Pair<String, ObjectState>?)

  private fun read(kind: String, rule: JsonElement, own: String?, related: Related): Rule {
    val through = rule.list("middlewares").map { Named(it, middlewares(kind), own) }
    val sent = rule.list("services").map { Sent(it, own) }
    val fates = sent.map { fate(it, related) }
    val gone = through.firstNotNullOfOrNull { it.lost(related) }
    val unbuilt = sent.zip(fates).filter { it.second.lost }
    val lost = gone ?: unbuilt.firstOrNull()?.takeIf { kind == ROUTE || unbuilt.size == sent.size }?.let { (dest, fate) -> fate.state?.let { dest.name to it } }
    return Rule(rule.text("match"), through, sent, fates, gone, lost)
  }

  /** How the traffic of [rules] fares, by the name of what tells it. */
  private fun fares(kind: String, rules: List<Rule>): List<Pair<String, ObjectState?>> =
    rules.flatMap { rule ->
      rule.lost?.let { (name, state) -> listOf(name to state.copy(problem = leftOut(kind))) }
        ?: rule.sent.zip(rule.fates).filter { it.first.weight != IDLE }.map { (dest, fate) -> dest.name to fate.state }
    }

  /** What takes every rule of the route [obj] away: its TLS options, or a parent. */
  private fun whole(kind: String, obj: JsonObject, related: Related): ObjectState? =
    options(obj)?.let { optionsTrouble(kind, obj, it, related) }
      ?: parents(obj).firstNotNullOfOrNull { it.lost(related) }?.let { (name, state) -> ObjectState(state.headline?.let { raw("$name: ") + it }, leftOut(kind), PageHealth.FAIL) }

  /**
   * Why Traefik leaves out [obj], a route or a TraefikService, or a part of it, in the words of its
   * page, for what [related] knows to be missing: failing when nothing of it is left. One that was
   * just made may come before what it names.
   */
  fun trouble(kind: String, obj: JsonObject, related: Related, now: Instant): Trouble? {
    if (GatewayPages.going(obj) || !GatewayPages.lasting(obj, null, now)) return null
    val state =
      when (kind) {
        in ROUTES -> whole(kind, obj, related) ?: Backends.lead(fares(kind, rules(obj).map { read(kind, it, obj.namespace(), related) }))
        SERVICE -> lost(shares(obj).map { it.first to fate(it.first, related) })
        else -> null
      }
    return state?.headline?.let { Trouble(it, failing = state.health == PageHealth.FAIL) }
  }

  /**
   * A route of [kind]: its class and entry points, each rule to the Services it sends to with the
   * address a browser opens for it, its middlewares and its certificates. A rule Traefik cannot
   * build whole is left out by it, and the page says for what: a middleware, a TraefikService, a
   * Service or its port that is missing; over TCP and UDP the other Services of a rule still serve.
   */
  private fun route(kind: String, obj: JsonObject, related: Related, now: Instant): KindPage {
    val own = obj.namespace()
    val points = obj.list("spec", "entryPoints").mapNotNull { it.text() }
    val read = rules(obj).map { read(kind, it, own, related) }
    val used = read.flatMap { it.through }
    val entries =
      read.flatMap { rule ->
        val match = rule.match
        val sent = rule.sent
        val more = listOfNotNull(if (rule.through.isEmpty()) null else txt(R.string.traefik_through, rule.through.joinToString { it.shown }), rule.gone?.let { (name, state) -> state.headline?.let { raw("$name: ") + it } })
        val url = if (kind == ROUTE) TraefikRule.addresses(match.orEmpty()).firstNotNullOfOrNull { a -> a.host?.let { HostUrl.of(it, secure(obj), path = a.path) } } else null
        val rows = sent.mapIndexed { i, dest -> line(dest, rule.fates[i], related, match, dest.weight?.takeIf { sent.size > 1 || it == IDLE }?.let { txt(R.string.intg_weight, it) }, if (i == 0) more else emptyList(), url.takeIf { i == 0 }) }
        val all = rows.ifEmpty { listOf(Entry(match.orEmpty(), more.takeIf { it.isNotEmpty() }?.joined("\n"), url = url)) }
        if (rule.lost == null) all else all.map { it.copy(ok = false) }
      }
    val options = options(obj)
    val parents = parents(obj)
    val certificates = HostTls.lines(served(obj), related.held, now)
    val fine = certificates.count { it.state?.health != PageHealth.FAIL }
    val told = listOfNotNull(whole(kind, obj, related), Backends.lead(fares(kind, read)), HostTls.lead(certificates))
    val lead = told.firstOrNull { it.health == PageHealth.FAIL } ?: told.firstOrNull()
    return KindPage(
      listOfNotNull(
        countStat(rules(obj).size, R.plurals.stat_routes),
        when {
          fine < certificates.size -> Stat(raw("$fine/${certificates.size}"), txt(R.string.label_tls), warn = fine > 0, failed = fine == 0)
          obj.at("spec", "tls") is JsonObject -> stat(txt(R.string.word_yes), R.string.label_tls)
          else -> null
        },
      ),
      listOfNotNull(
        (obj.text("spec", "ingressClassName")?.ifEmpty { null } ?: obj.at("metadata", "annotations", "kubernetes.io/ingress.class")?.text())?.let { row(R.string.label_class, it) },
        points.takeIf { it.isNotEmpty() }?.let { row(R.string.traefik_entry_points, it.joinToString()) },
        obj.text("spec", "tls", "certResolver")?.ifEmpty { null }?.let { row(R.string.traefik_resolver, it) },
        options?.takeIf { it.ref == null }?.let { row(R.string.traefik_tls_options, it.shown) },
      ),
      txt(R.string.list_routes),
      entries,
      headline = lead?.headline,
      problem = lead?.problem,
      health = lead?.health,
      links =
        listOfNotNull(options?.ref?.takeIf { !related.lacks(it) }?.let { txt(R.string.traefik_link_options) to it }) +
          parents.mapNotNull { p -> p.ref?.takeIf { !related.lacks(it) }?.let { txt(R.string.traefik_link_parent) to it } },
      lists =
        listOfNotNull(
          EntryList("middlewares", txt(R.string.traefik_middlewares), listed(used, related)).takeIf { used.isNotEmpty() },
          EntryList("tls", txt(R.string.list_certificates), certificates.map { it.entry }).takeIf { certificates.isNotEmpty() },
        ),
    )
  }

  private const val IDLE = "0"

  // Middlewares

  /** The type of the middleware [obj]: the one field of its spec, with the name of its plugin. */
  private fun type(obj: JsonObject): String? {
    val (type, conf) = (obj.at("spec") as? JsonObject)?.entries?.firstOrNull() ?: return null
    return listOfNotNull(type, (conf as? JsonObject)?.keys?.firstOrNull()?.takeIf { type == PLUGIN }).joinToString(" · ")
  }

  private const val PLUGIN = "plugin"

  private fun chained(kind: String, obj: JsonObject): List<Named> = obj.list("spec", "chain", "middlewares").map { Named(it, middlewares(kind), obj.namespace()) }

  /** The Service that answers in place of an error. */
  private fun errors(obj: JsonObject): Sent? = (obj.at("spec", "errors", "service") as? JsonObject)?.let { Sent(it, obj.namespace()) }

  /** The Secrets the middleware [obj] reads: who may sign in, or the certificates it speaks to the server that decides with. */
  private fun secrets(obj: JsonObject): List<Ref> =
    listOf(listOf("basicAuth", "secret"), listOf("digestAuth", "secret"), listOf("forwardAuth", "tls", "caSecret"), listOf("forwardAuth", "tls", "certSecret"))
      .mapNotNull { path -> obj.text("spec", *path.toTypedArray())?.ifEmpty { null }?.let { Ref("Secret", obj.namespace(), it) } }
      .distinct()

  /** What the middleware does, its settings, what it needs, and what uses it. Without one of these Traefik leaves out the middleware, and all that uses it. */
  private fun middleware(kind: String, obj: JsonObject, related: Related): KindPage {
    val chained = chained(kind, obj)
    val errors = errors(obj)
    val secrets = secrets(obj)
    val fate = errors?.let { fate(it, related) }
    val lost =
      secrets.firstOrNull(related::lacks)?.let { it.name to missing(it.kind) }
        ?: chained.firstNotNullOfOrNull { it.lost(related) }
        ?: fate?.takeIf { it.lost }?.state?.let { errors.name to it }
    val said = lost?.let { (name, state) -> state.headline?.let { raw("$name: ") + it } }
    val rows = (obj.at("spec") as? JsonObject)?.entries?.firstOrNull()?.let { (type, conf) -> settings(type, conf) }.orEmpty()
    return KindPage(
      listOfNotNull(type(obj)?.let { stat(it, R.string.stat_type) }),
      rows,
      if (chained.isEmpty()) null else txt(R.string.traefik_middlewares),
      listed(chained, related),
      headline = said,
      problem = said?.let { leftOut(kind) },
      health = said?.let { PageHealth.FAIL },
      links = secrets.filterNot(related::lacks).map { txt(R.string.link_secret) to it } + listOfNotNull(errors?.target?.takeIf { fate?.lost != true }?.let { txt(R.string.link_svc) to it }),
      lists = listOfNotNull(users(related)),
    )
  }

  /** The settings a middleware tells in a line, under their own names: a value, or several. Of a map only the names are told: a header or an option of a plugin may hold a credential. */
  private fun settings(type: String, conf: JsonElement): List<Pair<Txt, Txt>> =
    (conf as? JsonObject).orEmpty().mapNotNull { (field, value) ->
      val said =
        when {
          field in REFERENCES || type == PLUGIN -> null
          value is JsonPrimitive -> value.text()
          value is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.text() }.joinToString()
          else -> (value as? JsonObject)?.keys?.joinToString()
        }
      said?.takeIf { it.isNotEmpty() && it.length <= ObjectFacts.READABLE }?.let { raw(field) to raw(it) }
    }

  /** The settings a page tells as a link or a list, or by one of their own fields. */
  private val REFERENCES = setOf("secret", "service", "middlewares", "tls", "clientAuth")

  /** Names a setting of a plugin has when it holds a credential. */
  private val OPTION = Regex("(key|token|secret|password|authorization)$", RegexOption.IGNORE_CASE)

  /** The paths of what may be a credential in clear in the middleware [obj]: the options of a plugin and the headers it sets, by their names. */
  fun credentials(obj: JsonObject): List<List<String>> {
    val found = mutableListOf<List<String>>()
    fun walk(path: List<String>, value: JsonElement?, hides: (String) -> Boolean, depth: Int = 0) {
      when {
        value is JsonObject && depth < DEEP -> value.forEach { (key, inner) -> walk(path + key, inner, hides, depth + 1) }
        value is JsonPrimitive && hides(path.last()) && !value.text().isNullOrEmpty() -> found += path
      }
    }
    walk(listOf("spec", PLUGIN), obj.at("spec", PLUGIN), OPTION::containsMatchIn)
    for (headers in listOf("customRequestHeaders", "customResponseHeaders")) walk(listOf("spec", "headers", headers), obj.at("spec", "headers", headers), HeaderNames::mayLetIn)
    return found
  }

  private const val DEEP = 10

  // TraefikServices

  /** Each Service [obj], a TraefikService, sends to, with what part of the traffic. */
  private fun shares(obj: JsonObject): List<Pair<Sent, Txt?>> {
    val own = obj.namespace()
    val failover = obj.at("spec", "failover")
    return (obj.list("spec", "weighted", "services") + obj.list("spec", "highestRandomWeight", "services")).map { Sent(it, own) to txt(R.string.intg_weight, it.text("weight") ?: "1") } +
      listOfNotNull((obj.at("spec", "mirroring") as? JsonObject)?.let { Sent(it, own) to null }) +
      obj.list("spec", "mirroring", "mirrors").map { Sent(it, own) to txt(R.string.traefik_mirror, it.text("percent") ?: "0") } +
      listOfNotNull((failover.at("service") as? JsonObject)?.let { Sent(it, own) to null }, (failover.at("fallback") as? JsonObject)?.let { Sent(it, own) to txt(R.string.traefik_fallback) })
  }

  /** What a TraefikService that sends to [all] is left out for. */
  private fun lost(all: List<Pair<Sent, Fate>>): ObjectState? =
    all.firstOrNull { it.second.lost }?.let { (dest, fate) -> ObjectState(fate.state?.headline?.let { raw("${dest.name}: ") + it }, leftOut(SERVICE), PageHealth.FAIL) }

  /** How it shares the traffic, each Service with its part and how it fares, and what uses it. Traefik builds it whole or not at all. */
  private fun service(obj: JsonObject, related: Related): KindPage {
    val shares = shares(obj).map { (dest, share) -> Triple(dest, share, fate(dest, related)) }
    val lead = lost(shares.map { it.first to it.third }) ?: Backends.lead(shares.filter { it.first.weight != IDLE }.map { it.first.name to it.third.state })
    return KindPage(
      listOfNotNull((obj.at("spec") as? JsonObject)?.keys?.firstOrNull()?.let { stat(it, R.string.stat_type) }),
      listTitle = txt(R.string.traefik_services),
      entries = shares.map { (dest, share, fate) -> line(dest, fate, related, share = share) },
      headline = lead?.headline,
      problem = lead?.problem,
      health = lead?.health,
      lists = listOfNotNull(users(related)),
    )
  }

  /** The TLS settings routes ask for: versions, ciphers, whether a client shows a certificate and the Secrets of the authorities that sign it, and the routes; the one called `default` is for those that ask for none. */
  private fun tlsOption(obj: JsonObject, related: Related): KindPage =
    KindPage(
      rows =
        settings(TLS_OPTION, obj.at("spec") ?: JsonObject(emptyMap())) +
          listOfNotNull(
            obj.text("spec", "clientAuth", "clientAuthType")?.ifEmpty { null }?.let { raw("clientAuthType") to raw(it) },
            if (obj.text("metadata", "name") == DEFAULT) row(R.string.list_used_by, txt(R.string.traefik_options_default_users)) else null,
          ),
      links = obj.list("spec", "clientAuth", "secretNames").mapNotNull { it.text()?.ifEmpty { null } }.distinct().map { txt(R.string.link_secret) to Ref("Secret", obj.namespace(), it) },
      lists = listOfNotNull(users(related).takeIf { obj.text("metadata", "name") != DEFAULT }),
    )

  // What uses what

  /** The objects [obj], of [kind], names and its page needs to know of. */
  fun refs(kind: String, obj: JsonObject): List<Ref> {
    val own = obj.namespace()
    val all =
      when (kind) {
        in ROUTES -> rules(obj).flatMap { rule -> rule.list("middlewares").map { Named(it, middlewares(kind), own).ref } + rule.list("services").map { Sent(it, own).target } } + options(obj)?.ref + parents(obj).map { it.ref }
        in MIDDLEWARES -> chained(kind, obj).map { it.ref } + errors(obj)?.target + secrets(obj)
        SERVICE -> shares(obj).map { it.first.target }
        else -> emptyList()
      }
    return all.filterNotNull().distinct()
  }

  private fun users(related: Related): EntryList? =
    related.users?.let { users ->
      val entries = users.map { (kind, obj) -> obj.text("metadata", "name").orEmpty().let { name -> Entry(name, listOfNotNull(raw(kind), obj.namespace()?.let(::raw)).joined(" · "), target = Ref(kind, obj.namespace(), name, GROUP)) } }
      EntryList("used-by", txt(R.string.list_used_by), entries, txt(R.string.traefik_unused))
    }

  /** The line of [obj], of [kind], on the page of [secret] when it names it: the hosts a route serves with its certificate, or what it is read for. */
  fun needs(kind: String, obj: JsonObject, secret: Ref): Entry? {
    if (kind in ROUTES) return ServedWith.line(kind, GROUP, obj, served(obj), secret)
    if (obj.namespace() != secret.namespace) return null
    val fields = secretFields(kind, obj).filter { (_, names) -> secret.name in names }.map { it.first }.ifEmpty { return null }
    val name = obj.text("metadata", "name").orEmpty()
    return Entry(name, raw("$kind · ${fields.joinToString()}"), target = Ref(kind, obj.namespace(), name, GROUP))
  }

  /** The fields of [obj], of a [kind] that is no route, that name Secrets of its namespace, each with the names it holds. */
  private fun secretFields(kind: String, obj: JsonObject): List<Pair<String, List<String?>>> {
    val spec = if (kind == TCP_TRANSPORT) obj.at("spec", "tls") else obj.at("spec")
    return when (kind) {
      TLS_OPTION -> listOf("clientAuth" to spec.list("clientAuth", "secretNames").map { it.text() })
      TLS_STORE -> listOf("defaultCertificate" to listOf(spec.text("defaultCertificate", "secretName")), "certificates" to spec.list("certificates").map { it.text("secretName") })
      in TRANSPORTS -> listOf("rootCAs" to spec.list("rootCAs").map { it.text("secret") }) + listOf("rootCAsSecrets", "certificatesSecrets").map { field -> field to spec.list(field).map { it.text() } }
      else -> listOfNotNull(type(obj)?.let { type -> type to secrets(obj).map { it.name } })
    }
  }

  /** The line of [obj], of [kind], on the page of [service] when it sends it traffic: the addresses it takes for it, or the part it gives it. */
  fun sends(kind: String, obj: JsonObject, service: Ref): Entry? {
    val name = obj.text("metadata", "name").orEmpty()
    val target = Ref(kind, obj.namespace(), name, GROUP)
    if (kind == SERVICE) {
      val shares = shares(obj).filter { it.first.target == service }.ifEmpty { return null }
      return Entry(name, (listOf(raw(kind)) + shares.mapNotNull { it.second }.distinct()).joined(" · "), target = target)
    }
    val rules = rules(obj).filter { rule -> rule.list("services").any { Sent(it, obj.namespace()).target == service } }.ifEmpty { return null }
    val addresses = rules.mapNotNull { it.text("match") }.map { it to TraefikRule.addresses(it) }
    val said = RoutedBy.said(addresses.flatMap { (match, all) -> all.map { RoutedBy.address(it.host, it.path) }.ifEmpty { listOf(match) } })
    val url = if (kind == ROUTE) addresses.flatMap { it.second }.firstNotNullOfOrNull { a -> a.host?.let { HostUrl.of(it, secure(obj), path = a.path) } } else null
    return Entry(name, listOfNotNull(raw(kind), said).joined(" · "), target = target, url = url)
  }
}
