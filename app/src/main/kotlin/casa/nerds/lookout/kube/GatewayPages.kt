package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The designed pages of the Gateway API: GatewayClass, Gateway, the five kinds of route and
 * ReferenceGrant, in the versions of [KnownVersions]. Each reads only the fields it shows and
 * leaves any other alone, so a field a new release adds changes nothing.
 */
object GatewayPages {
  const val GROUP = "gateway.networking.k8s.io"

  /** The kinds of route, in the order a Gateway lists them. */
  val ROUTE_KINDS = listOf("HTTPRoute", "GRPCRoute", "TLSRoute", "TCPRoute", "UDPRoute")

  /** An object of the Gateway API with its kind: the items of a list do not always carry theirs. */
  data class Obj(val kind: String, val json: JsonObject)

  /**
   * What a page reads besides its object. [gateways] are the Gateways a route names as parents
   * that could be read. [grants] are the ReferenceGrants of each namespace the object points
   * into, null for a namespace whose grants could not be read; a namespace missing was not read.
   * [routes] are, for a Gateway, the routes of every kind; for an HTTPRoute, the HTTPRoutes of
   * the cluster; for a ReferenceGrant, the routes and
   * Gateways of the namespaces it lets in; null when none could be read. [unread] are the parents
   * of a route that could not be read (namespace/name), with why. [behind] is what answers behind
   * the Services of a route, [held] what the Secrets of a Gateway's certificates hold.
   */
  data class Related(val gateways: List<JsonObject> = emptyList(), val grants: Map<String, List<JsonObject>?> = emptyMap(), val routes: List<Obj>? = null, val unread: List<Pair<String, Throwable>> = emptyList(), val behind: Map<Ref, Backend> = emptyMap(), val held: Map<Ref, HostTls.Held> = emptyMap())

  /** The page of [kind], or null when it has none. */
  fun of(kind: String, obj: JsonObject, related: Related = Related()): KindPage? =
    when (kind) {
      "Gateway" -> gateway(obj, related.routes, related.grants, related.held)
      "GatewayClass" -> gatewayClass(obj)
      in ROUTE_KINDS -> route(kind, obj, related.gateways, related.grants, related.behind, related.routes.orEmpty().map { it.json })
      "ReferenceGrant" -> referenceGrant(obj, related.routes)
      else -> null
    }

  // References across namespaces

  /**
   * A reference of an object of the Gateway API ([fromKind] in [fromNamespace]) to an object in
   * another namespace, which a ReferenceGrant of that namespace must allow: a route's backend, a
   * Gateway's certificate. [toGroup] is empty for the core API.
   */
  data class CrossRef(val fromKind: String, val fromNamespace: String, val toGroup: String, val toKind: String, val toNamespace: String, val toName: String, val port: String? = null)

  /** The references of [obj], of [kind], that leave its namespace. */
  fun crossRefs(kind: String, obj: JsonObject): List<CrossRef> {
    val ns = obj.namespace() ?: return emptyList()
    val refs =
      when (kind) {
        "Gateway" -> obj.list("spec", "listeners").flatMap { it.list("tls", "certificateRefs") }.map { it to "Secret" }
        in ROUTE_KINDS -> obj.list("spec", "rules").flatMap { it.list("backendRefs") }.map { it to "Service" }
        else -> emptyList()
      }
    return refs
      .mapNotNull { (r, defaultKind) ->
        val to = r.at("namespace")?.text()?.takeIf { it != ns } ?: return@mapNotNull null
        CrossRef(kind, ns, r.at("group")?.text().orEmpty(), r.at("kind")?.text() ?: defaultKind, to, r.at("name")?.text() ?: return@mapNotNull null, r.at("port")?.text())
      }
      .distinct()
  }

  /** Whether [grant], a ReferenceGrant, allows [ref]: it is in the namespace [ref] points into, lets its kind and namespace in, and opens what it points at. */
  fun allows(grant: JsonObject, ref: CrossRef): Boolean =
    grant.namespace() == ref.toNamespace &&
      grant.list("spec", "from").any { f -> f.at("group")?.text().orEmpty() == GROUP && f.at("kind")?.text() == ref.fromKind && f.at("namespace")?.text() == ref.fromNamespace } &&
      grant.list("spec", "to").any { t -> t.at("group")?.text().orEmpty() == ref.toGroup && t.at("kind")?.text() == ref.toKind && t.at("name")?.text().let { it.isNullOrEmpty() || it == ref.toName } }

  /**
   * Whether [ref] is refused: no grant of [grants] for its namespace allows it. When the grants
   * of that namespace were not read, what the gateway said decides: [saidRefused], a
   * ResolvedRefs condition with the reason RefNotPermitted.
   */
  private fun refused(ref: CrossRef, grants: Map<String, List<JsonObject>?>, saidRefused: Boolean): Boolean {
    val read = grants[ref.toNamespace] ?: return saidRefused
    return read.none { allows(it, ref) }
  }

  /** "Refused: no ReferenceGrant in gwfx-other allows GRPCRoutes of gwfx-apps", with the reason the gateway gave. */
  private fun refusal(ref: CrossRef, said: Boolean): Txt = txt(R.string.gw_ref_refused, ref.toNamespace, "${ref.fromKind}s", ref.fromNamespace) + if (said) " ($REF_NOT_PERMITTED)" else ""

  private const val REF_NOT_PERMITTED = "RefNotPermitted"

  // Gateway and GatewayClass

  /**
   * A Gateway: its class and addresses, each listener with its state, how many routes attached,
   * and the [routes] of every kind that name it as a parent, with what it said of each. A
   * listener whose certificate is in another namespace that no grant of [grants] opens needs a look.
   * Its certificates say when they end, as [held] tells; the worst one leads when the Gateway itself
   * has nothing to say.
   */
  fun gateway(obj: JsonObject, routes: List<Obj>? = null, grants: Map<String, List<JsonObject>?> = emptyMap(), held: Map<Ref, HostTls.Held> = emptyMap(), now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val name = obj.at("metadata", "name")?.text()
    val cls = obj.at("spec", "gatewayClassName")?.text()
    val reported = obj.list("status", "listeners").associateBy { it.at("name")?.text() }
    val crossing = crossRefs("Gateway", obj)
    var attached = 0
    val listeners =
      obj.list("spec", "listeners").map { l ->
        val listener = l.at("name")?.text().orEmpty()
        val status = reported[listener]
        val unmet = status?.let { unmet(it.list("conditions")).map(::said) }
        val count = status.int("attachedRoutes")
        attached += count ?: 0
        val refusedCerts =
          l.list("tls", "certificateRefs").mapNotNull { r -> crossing.firstOrNull { it.toName == r.at("name")?.text() && it.toNamespace == r.at("namespace")?.text() } }.filter { refused(it, grants, saidRefused = false) }
        val facts =
          listOfNotNull(
            l.at("hostname")?.text()?.let(::raw) ?: txt(R.string.intg_any_host),
            count?.let { plural(R.plurals.intg_routes, it, it) },
            if (status == null) txt(R.string.intg_no_status) else null,
          ).joined(" · ")
        val title = "$listener · ${l.at("protocol")?.text().orEmpty()} :${l.at("port")?.text().orEmpty()}"
        Listener(listener, Entry(title, (listOf(facts) + unmet.orEmpty().map(::raw) + refusedCerts.map { refusal(it, said = false) }).joined("\n"), ok = unmet?.isEmpty(), look = refusedCerts.isNotEmpty()), unmet.orEmpty())
      }
    val state = standing(obj)
    val broken = listeners.firstOrNull { it.entry.ok == false }
    val problem = state.problem ?: broken?.let { txt(R.string.intg_listener_problem, it.name, it.unmet.joinToString("\n")) }
    val addresses = obj.list("status", "addresses").ifEmpty { obj.list("spec", "addresses") }.mapNotNull { it.at("value")?.text() }
    val certificates = HostTls.lines(served(obj), held, now)
    val lead = HostTls.lead(certificates).takeIf { problem == null }
    val ok = listeners.count { it.entry.ok == true }
    val mine = routes?.filter { r -> parentRefs(r).any { names(it, r.json.namespace(), ns, name) } }
    return KindPage(
      listOf(
        stat("$ok/${listeners.size}", R.string.stat_listeners_ready, ok < listeners.size),
        countStat(attached, R.plurals.stat_routes_attached),
      ),
      listOfNotNull(addresses.takeIf { it.isNotEmpty() }?.let { row(R.string.label_address, it.joinToString()) }),
      txt(R.string.list_listeners),
      listeners.map { it.entry },
      headline = txt(state.headline),
      problem = problem ?: lead?.headline,
      health = lead?.health,
      links = listOfNotNull(cls?.let { txt(R.string.link_class) to Ref("GatewayClass", null, it, GROUP) }),
      lists =
        listOfNotNull(
          if (certificates.isEmpty()) null else EntryList("tls", txt(R.string.list_certificates), certificates.map { it.entry }),
          mine?.let { EntryList("routes", txt(R.string.list_routes), it.map { r -> attachedRoute(r, ns, name) }, empty = txt(R.string.gw_no_route)) },
        ),
    )
  }

  /** The certificates of the listeners of [gateway], under the host of each, or its name when it takes any. */
  fun served(gateway: JsonObject): List<HostTls.Served> =
    gateway.list("spec", "listeners").mapNotNull { l ->
      val secrets =
        l.list("tls", "certificateRefs")
          .filter { (it.at("kind")?.text() ?: "Secret") == "Secret" && it.at("group")?.text().isNullOrEmpty() }
          .mapNotNull { r -> r.at("name")?.text()?.let { Ref("Secret", r.at("namespace")?.text() ?: gateway.namespace(), it) } }
      val host = l.at("hostname")?.text()?.ifEmpty { null }
      if (secrets.isEmpty()) null else HostTls.Served(host, host ?: l.at("name")?.text().orEmpty(), secrets)
    }

  /** Whether a Gateway as a whole is taken and set up: its [headline], why not in [problem], and the condition that says so ([by]), null when none does. */
  private data class Standing(@param:StringRes val headline: Int, val problem: Txt? = null, val by: JsonElement? = null)

  private fun standing(gateway: JsonObject): Standing {
    val accepted = gateway.condition("Accepted")
    val programmed = gateway.condition("Programmed")
    return when {
      accepted == null && programmed == null -> Standing(R.string.state_no_status, txt(R.string.intg_gateway_no_controller))
      !accepted.isTrue() -> Standing(R.string.state_not_accepted, why(accepted)?.let(::raw) ?: txt(R.string.intg_gateway_not_accepted), accepted)
      !programmed.isTrue() -> Standing(R.string.state_not_programmed, why(programmed)?.let(::raw) ?: txt(R.string.intg_gateway_not_programmed), programmed)
      else -> Standing(R.string.state_programmed)
    }
  }

  /** Why a Gateway needs a person, and the [listeners] that are down: null when none of it serves. */
  data class GatewayTrouble(val trouble: Trouble, val listeners: Set<String>?)

  /**
   * What is wrong with the Gateway [obj] at [now], in the words of its page: it is not accepted or
   * not programmed, or a listener has a condition that is not met, for [GRACE]. A controller that
   * accepts it and writes no Programmed condition says nothing of its data plane, which is no
   * trouble. A listener whose references alone are not resolved serves on.
   */
  fun gatewayTrouble(obj: JsonObject, now: Instant): GatewayTrouble? {
    if (going(obj)) return null
    val state = standing(obj)
    val silent = state.headline == R.string.state_not_programmed && state.by == null
    if (state.problem != null && !silent) return GatewayTrouble(Trouble(state.problem, failing = true), listeners = null).takeIf { lasting(obj, state.by, now) }
    val reported = obj.list("status", "listeners").associateBy { it.at("name")?.text() }
    val broken =
      obj.list("spec", "listeners").mapNotNull { l ->
        val name = l.at("name")?.text() ?: return@mapNotNull null
        val unmet = unmet(reported[name]?.list("conditions").orEmpty()).filter { lasting(obj, it, now) }
        if (unmet.isEmpty()) null else name to unmet
      }
    val down = broken.filter { (_, unmet) -> unmet.any { it.at("type")?.text() != RESOLVED } }
    val (name, unmet) = (down.firstOrNull() ?: broken.firstOrNull()) ?: return null
    // A listener is not programmed because of what its other conditions say.
    val causes = unmet.filter { it.at("type")?.text() != "Programmed" }.ifEmpty { unmet }
    return GatewayTrouble(Trouble(txt(R.string.intg_listener_problem, name, causes.joinToString("\n", transform = ::said)), failing = down.isNotEmpty()), down.mapTo(mutableSetOf()) { it.first })
  }

  /** The Gateways that hold [route] back, by namespace and name, when every parent it names is one of [down] or a listener of it that is; none when another may serve it. */
  fun heldBy(route: JsonObject, down: Map<Pair<String, String>, GatewayTrouble>): List<Pair<String, String>> {
    val ns = route.namespace()
    val holding =
      route.list("spec", "parentRefs").map { ref ->
        val key = (ref.at("namespace")?.text() ?: ns).orEmpty() to ref.at("name")?.text().orEmpty()
        val trouble = down[key]?.takeIf { names(ref, ns, key.first, key.second) } ?: return emptyList()
        if (trouble.listeners != null && ref.at("sectionName")?.text() !in trouble.listeners) return emptyList()
        key
      }
    return holding.distinct()
  }

  /** The row of a route on the page of the Gateway [gatewayName] of [gatewayNamespace]: its kind, namespace and hostnames, and what that Gateway said of it. */
  private fun attachedRoute(route: Obj, gatewayNamespace: String?, gatewayName: String?): Entry {
    val ns = route.json.namespace()
    val said = route.json.list("status", "parents").filter { p -> p.at("parentRef")?.let { names(it, ns, gatewayNamespace, gatewayName) } == true }.map { parent(it) }
    val bad = said.firstOrNull { !it.ok }
    val facts =
      listOfNotNull(
        raw(route.kind),
        ns?.let(::raw),
        route.json.list("spec", "hostnames").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString()) },
        if (said.isEmpty()) txt(R.string.intg_no_status) else null,
      ).joined(" · ")
    return Entry(
      route.json.at("metadata", "name")?.text().orEmpty(),
      listOfNotNull(facts, bad?.full).joined("\n"),
      ok = if (said.isEmpty()) null else bad == null,
      target = route.json.at("metadata", "name")?.text()?.let { Ref(route.kind, ns, it, GROUP) },
    )
  }

  /** The parent references of a route. */
  private fun parentRefs(route: Obj): List<JsonElement> = route.json.list("spec", "parentRefs")

  /** Whether the parent reference [ref] of a route of [routeNamespace] names the Gateway [name] of [namespace]. */
  private fun names(ref: JsonElement, routeNamespace: String?, namespace: String?, name: String?): Boolean =
    (ref.at("kind")?.text() ?: "Gateway") == "Gateway" && (ref.at("group")?.text() ?: GROUP) == GROUP && ref.at("name")?.text() == name && (ref.at("namespace")?.text() ?: routeNamespace) == namespace

  /** A listener of a Gateway: its line in the list, and its conditions that are not as they should be. */
  private data class Listener(val name: String, val entry: Entry, val unmet: List<String>)

  /** A GatewayClass: whether its controller accepted it. */
  fun gatewayClass(obj: JsonObject): KindPage {
    val accepted = obj.condition("Accepted")
    val ok = accepted.isTrue()
    val parameters = obj.at("spec", "parametersRef")
    val rows =
      listOfNotNull(
        obj.at("spec", "controllerName")?.text()?.let { row(R.string.label_controller, it) },
        obj.at("spec", "description")?.text()?.let { row(R.string.label_description, it) },
        parameters?.at("name")?.text()?.let { row(R.string.label_parameters, "${parameters.at("kind")?.text().orEmpty()}/$it") },
        obj.condition("SupportedVersion")?.takeIf { !it.isTrue() }?.let { row(R.string.label_gateway_api_version, why(it)?.let(::raw) ?: txt(R.string.intg_not_supported)) },
      )
    val state = txt(if (ok) R.string.state_accepted else R.string.state_not_accepted)
    return KindPage(
      listOf(stat(state, R.string.stat_status, !ok)),
      rows,
      headline = state,
      problem = if (ok) null else why(accepted)?.let(::raw) ?: txt(R.string.intg_class_no_controller),
    )
  }

  // Routes

  /**
   * A route of [kind] (HTTPRoute, GRPCRoute, TLSRoute, TCPRoute, UDPRoute): its hostnames, what
   * each gateway said of it, and each rule to its backends with their weights. A backend in
   * another namespace that no grant of [grants] lets in is refused, and its row says so. A
   * hostname of an HTTPRoute opens in a browser on the scheme and port of the listener it
   * attaches to, read from [gateways], the Gateways it names as parents that could be read. A
   * rule without backends is a row too, with what it does instead. A parent that never answered
   * is named, next to the ones that did. The reason of a refusal is told once, in the problem; a
   * gateway that refuses for another reason says it on its row. [behind] is what answers behind
   * the Services that could be read: each row says it, and the worst one leads the page of a route
   * its gateways took. A backend of weight 0 gets no traffic and is no trouble. A rule whose
   * requests go to an older route of the [others] says which; a route with no rule left says it first.
   */
  fun route(kind: String, obj: JsonObject, gateways: List<JsonObject> = emptyList(), grants: Map<String, List<JsonObject>?> = emptyMap(), behind: Map<Ref, Backend> = emptyMap(), others: List<JsonObject> = emptyList()): KindPage {
    val ns = obj.namespace()
    val hostnames = obj.list("spec", "hostnames").mapNotNull { it.text() }
    val asked = obj.list("spec", "parentRefs")
    val answers = answers(asked, obj.list("status", "parents"), ns)
    val parents = answers.mapNotNull { it.second }
    val silent = if (parents.isEmpty()) emptyList() else answers.filter { it.second == null }.map { parentName(it.first) }
    val saidRefused = obj.list("status", "parents").any { p -> p.list("conditions").any { it.at("type")?.text() == RESOLVED && !it.isTrue() && it.at("reason")?.text() == REF_NOT_PERMITTED } }
    val crossing = crossRefs(kind, obj)
    val lines = mutableListOf<Pair<String, ObjectState?>>()
    val served = parents.isNotEmpty() && silent.isEmpty() && parents.all { it.accepted }
    val taken = if (kind == "HTTPRoute" && served) RouteOrder.taken(obj, others) else emptyList()
    val takers = taken.filterNotNull().flatMap { it.by }.distinct()
    val nothingLeft = taken.isNotEmpty() && taken.all { it?.all == true }
    // One route that takes everything is told once, by the state of the page.
    val byRule = taken.takeUnless { nothingLeft && takers.size == 1 }.orEmpty()
    val entries =
      obj.list("spec", "rules").flatMapIndexed { i, rule ->
        val older = byRule.getOrNull(i)
        val match = match(kind, rule)
        val backends = rule.list("backendRefs")
        if (backends.isEmpty() && match != null) return@flatMapIndexed listOf(withoutBackend(kind, match, rule).after(older))
        backends.mapNotNull { b ->
          val name = b.at("name")?.text() ?: return@mapNotNull null
          val namespace = b.at("namespace")?.text() ?: ns
          val port = b.at("port")?.text()?.let { ":$it" }.orEmpty()
          val shown = (if (namespace != ns) "$namespace/" else "") + name + port
          val cross = crossing.firstOrNull { it.toNamespace == namespace && it.toName == name && it.toKind == (b.at("kind")?.text() ?: "Service") }
          val refused = cross != null && refused(cross, grants, saidRefused)
          // The API server gives every backend a weight of 1: it says something beside another backend, or when it is 0 (no traffic).
          val weight = b.at("weight")?.text()?.takeIf { backends.size > 1 || it == "0" }
          val target = Ref(b.at("kind")?.text() ?: "Service", namespace, name, b.at("group")?.text()?.ifEmpty { null })
          val backend = behind[target].takeIf { !refused }
          val fares = backend?.let { Backends.state(it, b.at("port")?.text()) }
          val idle = weight == "0"
          if (!idle) lines += name to fares
          val facts = listOfNotNull(if (match != null) raw("→ $shown") else null, weight?.let { txt(R.string.intg_weight, it) }, fares?.headline)
          val detail = listOfNotNull(facts.takeIf { it.isNotEmpty() }?.joined(" · "), cross?.takeIf { refused }?.let { refusal(it, saidRefused) }).takeIf { it.isNotEmpty() }?.joined("\n")
          Entry(match ?: shown, detail, ok = Backends.ok(backend, fares).takeIf { it == true || !idle }, target = target, look = refused || (fares?.health == PageHealth.WARN && !idle))
        }.mapIndexed { n, row -> if (n == 0) row.after(older) else row }
      }
    val backends = entries.count { it.target != null }
    val redirects = obj.list("spec", "rules").count { it.list("backendRefs").isEmpty() && redirect(it) != null }
    val refusedParent = parents.firstOrNull { !it.ok }
    val lead =
      when {
        refusedParent != null || !served -> null
        nothingLeft -> ObjectState(txt(R.string.gw_state_no_request), plural(R.plurals.gw_rule_taken, takers.size, listed(takers)), PageHealth.WARN)
        else -> Backends.lead(lines)
      }
    val listeners = if (kind == "HTTPRoute") asked.flatMap { ref -> gateways.filter { it.at("metadata", "name")?.text() == ref.at("name")?.text() && it.namespace() == (ref.at("namespace")?.text() ?: ns) }.flatMap { attached(ref, it) } } else emptyList()
    return KindPage(
      listOfNotNull(
        countStat(backends, R.plurals.stat_backends).takeIf { backends > 0 || redirects == 0 },
        countStat(redirects, R.plurals.stat_redirects).takeIf { redirects > 0 },
        stat("${parents.count { it.ok }}/${asked.size}", R.string.stat_gateways_ok, refusedParent != null || parents.size < asked.size),
      ),
      hostnames.map { row(R.string.label_hostname, it) } + parents.map { row(R.string.label_gateway, raw("${it.name}: ") + if (it.why == refusedParent?.why) it.said else it.full) } + silent.map { row(R.string.label_gateway, txt(R.string.intg_parent_no_answer, it)) },
      txt(R.string.list_rules),
      entries,
      headline =
        lead?.headline ?: txt(
          when {
            refusedParent != null -> if (refusedParent.accepted) R.string.state_backends_not_resolved else R.string.state_not_accepted
            parents.isEmpty() -> R.string.state_no_gateway
            silent.isNotEmpty() -> R.string.state_accepted_in_part
            else -> R.string.state_accepted
          }
        ),
      problem =
        when {
          refusedParent != null -> raw("${refusedParent.name}: ") + refusedParent.full
          parents.isEmpty() && asked.isNotEmpty() -> txt(R.string.intg_route_no_gateway)
          silent.isNotEmpty() -> txt(R.string.intg_parent_no_answer, silent.joinToString())
          else -> lead?.problem
        },
      health = lead?.health,
      links =
        asked.mapNotNull { r ->
          val name = r.at("name")?.text() ?: return@mapNotNull null
          // An empty group is the core API (a Service as parent, in a mesh).
          txt(R.string.link_gateway) to Ref(r.at("kind")?.text() ?: "Gateway", r.at("namespace")?.text() ?: ns, name, (r.at("group")?.text() ?: GROUP).ifEmpty { null })
        } + takers.map { txt(R.string.link_older_route) to it },
      urls = if (kind == "HTTPRoute") hostnames.mapNotNull { h -> HostUrl.route(h, listeners)?.let { raw(h) to it } }.toMap() else emptyMap(),
    )
  }

  /** This row of a rule, with what an [older] route takes of it. */
  private fun Entry.after(older: RouteOrder.Taken?): Entry {
    if (older == null) return this
    val who = listed(older.by)
    val said = if (older.all) plural(R.plurals.gw_rule_taken, older.by.size, who) else plural(R.plurals.gw_rule_taken_in_part, older.by.size, who, older.what.joinToString())
    return copy(detail = listOfNotNull(detail, said).joined("\n"), look = true)
  }

  private fun listed(routes: List<Ref>): String = routes.joinToString { "${it.namespace}/${it.name}" }

  /** Whether every parent the route [obj] names took it. */
  internal fun accepted(obj: JsonObject): Boolean =
    answers(obj.list("spec", "parentRefs"), obj.list("status", "parents"), obj.namespace()).let { all -> all.isNotEmpty() && all.all { it.second?.accepted == true } }

  /** Why a route needs a person, and whether a gateway [refused] it: when it did not, the gateway cannot resolve what the route points at. */
  data class RouteTrouble(val trouble: Trouble, val refused: Boolean)

  /**
   * What the gateways of the route [obj] say against it at [now], in the words of its page, for
   * [GRACE]: failing when none took it or answered. One that names no parent asks for nothing, and
   * one that some of its parents took while others are silent is served.
   */
  fun routeTrouble(obj: JsonObject, now: Instant): RouteTrouble? {
    val asked = obj.list("spec", "parentRefs")
    if (asked.isEmpty() || going(obj)) return null
    val parents = answers(asked, obj.list("status", "parents"), obj.namespace()).mapNotNull { it.second }
    if (parents.isEmpty()) return RouteTrouble(Trouble(txt(R.string.intg_route_no_gateway), failing = true), refused = true).takeIf { lasting(obj, null, now) }
    val bad = parents.firstOrNull { !it.accepted } ?: parents.firstOrNull { !it.ok } ?: return null
    return RouteTrouble(Trouble(raw("${bad.name}: ") + bad.full, failing = parents.none { it.accepted }), refused = !bad.accepted).takeIf { lasting(obj, bad.by, now) }
  }

  /**
   * What a rule of a route matches, as the title of its rows: the method and path of an HTTPRoute
   * ("/" for any), the service and method of a GRPCRoute ("*" for any), each match apart. Null
   * for the routes that match nothing but their listener (TLS, TCP, UDP): their rows are titled
   * by their backend.
   */
  private fun match(kind: String, rule: JsonElement): String? =
    when (kind) {
      "HTTPRoute" -> rule.list("matches").joinToString(", ") { m -> listOfNotNull(m.at("method")?.text(), m.at("path", "value")?.text()).joinToString(" ") }.ifEmpty { "/" }
      "GRPCRoute" ->
        rule.list("matches").joinToString(", ") { m ->
          val method = m.at("method")
          val service = method?.at("service")?.text()
          val name = method?.at("method")?.text()
          val headers = m.list("headers").mapNotNull { h -> h.at("name")?.text()?.let { "$it=${h.at("value")?.text().orEmpty()}" } }
          (listOf(if (service == null && name == null) "*" else "${service ?: "*"}/${name ?: "*"}") + headers).joinToString(" ")
        }.ifEmpty { "*" }
      else -> null
    }

  /** The filter of [rule] that redirects, null without one. */
  private fun redirect(rule: JsonElement): JsonElement? = rule.list("filters").firstOrNull { it.at("type")?.text() == "RequestRedirect" }

  /** The row of a rule of a [kind] of route that names no backend: where it redirects, the filter that answers in its place, or the error a gateway must answer with. */
  private fun withoutBackend(kind: String, match: String, rule: JsonElement): Entry {
    redirect(rule)?.let { filter ->
      val to = filter.at("requestRedirect")
      val scheme = to?.at("scheme")?.text()
      val host = to?.at("hostname")?.text()
      val port = to?.at("port")?.text()?.let { ":$it" }
      val path = to?.at("path")?.let { it.at("replaceFullPath")?.text() ?: it.at("replacePrefixMatch")?.text()?.let { p -> "$p…" } }
      val where = if (host != null) scheme?.let { "$it://" }.orEmpty() + host + port.orEmpty() + path.orEmpty() else listOfNotNull(scheme, port, path).joinToString(" ")
      // The Gateway API's own default is a 302.
      val code = to?.at("statusCode")?.text() ?: "302"
      return Entry(match, if (where.isEmpty()) txt(R.string.intg_redirect, code) else txt(R.string.intg_redirect_to, where, code))
    }
    // A filter of the implementation may answer by itself: what it does is not known here.
    val own = rule.list("filters").firstOrNull { it.at("type")?.text() == "ExtensionRef" }?.at("extensionRef")
    if (own != null) return Entry(match, txt(R.string.intg_rule_filter, "${own.at("kind")?.text().orEmpty()}/${own.at("name")?.text().orEmpty()}"))
    return Entry(match, txt(R.string.intg_rule_no_backend, if (kind == "GRPCRoute") "UNAVAILABLE" else "500"), look = true)
  }

  /** What a parent reference goes by: its name, and the listener it names. */
  private fun parentName(ref: JsonElement?): String = listOfNotNull(ref?.at("name")?.text(), ref?.at("sectionName")?.text()).joinToString("/")

  /**
   * Each of the parents [asked] by a route of [namespace] with the worst of what [said] tells of
   * it (several controllers can report on one), null when none does. An entry for a parent the
   * route names no more is left out. One that leaves out the listener or the port the route
   * names, or adds one, answers for it when none matches in full.
   */
  private fun answers(asked: List<JsonElement>, said: List<JsonElement>, namespace: String?): List<Pair<JsonElement, Parent?>> {
    fun parentOf(r: JsonElement?) = listOf(r?.at("group")?.text() ?: GROUP, r?.at("kind")?.text() ?: "Gateway", r?.at("namespace")?.text() ?: namespace, r?.at("name")?.text())
    fun place(r: JsonElement?) = listOf(r?.at("sectionName")?.text(), r?.at("port")?.text())
    fun full(r: JsonElement?) = parentOf(r) + place(r)
    val named = asked.map(::full).toSet()
    return asked.map { ref ->
      val near = said.filter { parentOf(it.at("parentRef")) == parentOf(ref) }
      val of =
        near.filter { full(it.at("parentRef")) == full(ref) }.ifEmpty {
          near.filter { s -> full(s.at("parentRef")) !in named && place(s.at("parentRef")).zip(place(ref)).all { (a, b) -> a == null || b == null || a == b } }
        }
      val told = of.map(::parent)
      ref to (told.firstOrNull { !it.accepted } ?: told.firstOrNull { !it.ok } ?: told.firstOrNull())
    }
  }

  /** What a gateway said of a route, from its entry of `status.parents`. */
  private fun parent(p: JsonElement): Parent {
    val name = parentName(p.at("parentRef"))
    val accepted = p.list("conditions").firstOrNull { it.at("type")?.text() == "Accepted" }
    val resolved = p.list("conditions").firstOrNull { it.at("type")?.text() == RESOLVED }
    return when {
      !accepted.isTrue() -> Parent(name, txt(R.string.intg_parent_not_accepted), why(accepted), ok = false, accepted = false, by = accepted)
      resolved != null && !resolved.isTrue() -> Parent(name, txt(R.string.intg_parent_not_resolved), why(resolved), ok = false, accepted = true, by = resolved)
      else -> Parent(name, txt(if (resolved != null) R.string.intg_parent_resolved else R.string.intg_parent_accepted), why = null, ok = true, accepted = true)
    }
  }

  /** The HTTP and HTTPS listeners of [gateway] a route attaches to with the parent reference [ref]: the one it names by section or port, else all. */
  private fun attached(ref: JsonElement, gateway: JsonObject): List<GatewayListener> {
    val section = ref.at("sectionName")?.text()
    val port = ref.int("port")
    return gateway.list("spec", "listeners").mapNotNull { l ->
      if (section != null && l.at("name")?.text() != section || port != null && l.int("port") != port) return@mapNotNull null
      val https =
        when (l.at("protocol")?.text()) {
          "HTTPS" -> true
          "HTTP" -> false
          else -> return@mapNotNull null
        }
      GatewayListener(l.int("port"), https, l.at("hostname")?.text())
    }
  }

  /** A gateway a route attaches to: what it [said] of the route and [why] when it refuses some of it, in the condition [by], whether all of it is good, and whether it [accepted] the route. */
  private data class Parent(val name: String, val said: Txt, val why: String?, val ok: Boolean, val accepted: Boolean, val by: JsonElement? = null) {
    val full: Txt
      get() = said + why?.let { " ($it)" }.orEmpty()
  }

  // ReferenceGrant

  /**
   * A ReferenceGrant: what it lets in, in words ("HTTPRoutes of apps may point at Services here"),
   * and which of the [users] read, the routes and Gateways of the namespaces it lets in, point
   * into its namespace through it.
   */
  fun referenceGrant(obj: JsonObject, users: List<Obj>? = null): KindPage {
    val from = obj.list("spec", "from")
    val to = obj.list("spec", "to")
    val allows =
      from.flatMap { f ->
        val kinds = "${f.at("kind")?.text().orEmpty()}s"
        val namespace = f.at("namespace")?.text().orEmpty()
        to.map { t ->
          val target = t.at("kind")?.text().orEmpty()
          val name = t.at("name")?.text()?.takeIf { it.isNotEmpty() }
          row(R.string.label_allows, if (name == null) txt(R.string.gw_grant_allows, kinds, namespace, "${target}s") else txt(R.string.gw_grant_allows_named, kinds, namespace, target, name))
        }
      }
    val using =
      users?.mapNotNull { u ->
        val refs = crossRefs(u.kind, u.json).filter { allows(obj, it) }
        if (refs.isEmpty()) return@mapNotNull null
        val name = u.json.at("metadata", "name")?.text() ?: return@mapNotNull null
        Entry(name, listOf(raw(u.kind), raw(refs.first().fromNamespace), raw("→ " + refs.joinToString { it.toName + it.port?.let { p -> ":$p" }.orEmpty() })).joined(" · "), target = Ref(u.kind, u.json.namespace(), name, GROUP))
      }
    return KindPage(
      listOfNotNull(using?.let { stat("${it.size}", R.string.stat_used_by) }, stat("${from.size}", R.string.stat_grant_from)),
      allows,
      headline = using?.let { if (it.isEmpty()) txt(R.string.gw_grant_unused) else plural(R.plurals.gw_grant_used, it.size, it.size) },
      lists = listOfNotNull(using?.let { EntryList("users", txt(R.string.list_used_by), it, empty = txt(R.string.gw_grant_no_user)) }),
    )
  }

  // Reading JSON

  /** The conditions of a listener that are not as they should be. */
  private fun unmet(conditions: List<JsonElement>): List<JsonElement> =
    conditions.filter { c -> if (c.at("type")?.text() == "Conflicted") c.isTrue() else c.at("type")?.text() in LISTENER_CONDITIONS && !c.isTrue() }

  /** The condition [c] as one line. */
  private fun said(c: JsonElement): String = "${c.at("type")?.text()} ${c.at("status")?.text()}" + why(c)?.let { " · $it" }.orEmpty()

  /** The condition that says whether what an object points at was found and may be used. */
  private const val RESOLVED = "ResolvedRefs"

  private val LISTENER_CONDITIONS = setOf("Accepted", "Programmed", RESOLVED)

  /** How long what is not met may take to settle before it is told: a controller answers in seconds, a load balancer in minutes. */
  private val GRACE: Duration = Duration.ofMinutes(5)

  /** Whether the [condition] of [obj] has said the same for [GRACE]. It counts from the creation of [obj] when it has no date or an older one: the conditions a Gateway is created with are dated 1970. */
  internal fun lasting(obj: JsonObject, condition: JsonElement?, now: Instant): Boolean {
    val since = listOfNotNull(time(condition?.at("lastTransitionTime")), time(obj.at("metadata", "creationTimestamp"))).maxOrNull() ?: return true
    return Duration.between(since, now) >= GRACE
  }

  private fun time(e: JsonElement?): Instant? = e?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** Whether [obj] is being deleted. */
  internal fun going(obj: JsonObject): Boolean = obj.at("metadata", "deletionTimestamp") != null

  private fun JsonElement.namespace(): String? = at("metadata", "namespace")?.text()

  private fun JsonObject.condition(type: String): JsonElement? = list("status", "conditions").firstOrNull { it.at("type")?.text() == type }

  private fun JsonElement?.isTrue(): Boolean = this?.at("status")?.text() == "True"

  /** A condition's reason and message, as one line. */
  internal fun why(condition: JsonElement?): String? = listOfNotNull(condition?.at("reason")?.text(), condition?.at("message")?.text()).filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { null }

  private fun JsonElement?.int(key: String): Int? = this?.at(key)?.text()?.toIntOrNull()
}
