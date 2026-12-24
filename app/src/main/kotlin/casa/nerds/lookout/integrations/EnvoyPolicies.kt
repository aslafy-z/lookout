package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.GatewayPages.Obj
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.PlainFields
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The policies of Envoy Gateway: what it asks of the requests of a route or of a Gateway beyond
 * the Gateway API, an API key or a rate limit. A policy applies to objects of its own namespace,
 * named or picked by their labels. That of a route takes the place of the one of the same kind on
 * its Gateway, and that of a listener the place of the one of its whole Gateway, unless it asks to be
 * merged with it. The policy that gives way names where, each kind of place on its own and no more
 * than the first twenty of them.
 */
object EnvoyPolicies {
  const val GROUP = "gateway.envoyproxy.io"

  const val SECURITY = "SecurityPolicy"

  /** The kinds that apply to a route as well as to a Gateway, with their plurals. */
  val ON_ROUTES = mapOf(SECURITY to "securitypolicies", "BackendTrafficPolicy" to "backendtrafficpolicies", "EnvoyExtensionPolicy" to "envoyextensionpolicies")

  /** Every kind, in the order a page lists them. */
  val KINDS = ON_ROUTES + mapOf("ClientTrafficPolicy" to "clienttrafficpolicies", "EnvoyPatchPolicy" to "envoypatchpolicies")

  /** A Gateway a route names as its parent, with the listener it names. */
  private class Parent(val namespace: String?, val name: String, val listener: String?)

  private fun parents(route: JsonObject): List<Parent> =
    route.list("spec", "parentRefs")
      .filter { (it.text("kind") ?: GATEWAY) == GATEWAY && (it.text("group") ?: GatewayPages.GROUP) == GatewayPages.GROUP }
      .mapNotNull { r -> r.text("name")?.let { Parent(r.text("namespace") ?: route.namespace(), it, r.text("sectionName")) } }

  /** The namespaces that may hold a policy for [route]: its own, then those of its Gateways. */
  fun namespaces(route: JsonObject): List<String> = (listOf(route.namespace()) + parents(route).map { it.namespace }).filterNotNull().distinct()

  /** The [policies] that apply to [route], of [kind]: its own, as its Gateways answered them, then those of its Gateways, of which one that gives way to a closer one says so. */
  fun ofRoute(kind: String, route: JsonObject, policies: List<Obj>): List<Entry> {
    val name = route.text("metadata", "name").orEmpty()
    val gateways = parents(route).groupBy({ it.namespace to it.name }, { it.listener })
    val mine = policies.filter { it.json.namespace() == route.namespace() }.mapNotNull { p -> parts(p.json, kind, name, labels(route))?.let { p to it } }
    val own = mine.map { (p, rules) -> entry(p, answers(p.json).filter { (it.namespace to it.gateway) in gateways }, part = rules.joinToString().ifEmpty { null }) }
    val above =
      policies.mapNotNull { p ->
        val reached =
          gateways.firstNotNullOfOrNull { (at, listeners) ->
            val covers = if (p.json.namespace() == at.first) parts(p.json, GATEWAY, at.second, null) else null
            covers?.let { through(listeners, it) }?.let { only -> at to only }
          }
        val (gateway, only) = reached ?: return@mapNotNull null
        val same = mine.filter { (o, _) -> o.kind == p.kind }
        // A policy for some rules leaves the others to that of the Gateway, though the Gateway names the whole route.
        val replaced = if (same.isEmpty()) "${route.namespace()}/$name" in named(p.json, OVERRIDDEN).routes else same.any { (o, rules) -> rules.isEmpty() && !merges(o.json) }
        val attached = gateways.getValue(gateway)
        val there = closer(p, gateway.second, policies).filter { null in attached || it in attached }
        entry(
          p,
          answers(p.json).filter { it.namespace == gateway.first && it.gateway == gateway.second },
          on = gateway.second,
          part = only.joinToString().ifEmpty { null },
          note = if (replaced) txt(R.string.envoy_replaced_here) else there.takeIf { it.isNotEmpty() }?.let { txt(R.string.envoy_replaced_there, it.joinToString()) },
          applies = !replaced && !attached.all { it in there },
        )
      }
    return own + above
  }

  /** The listeners of [gateway] that have a policy among [policies] in place of [policy], when that one is for the whole Gateway. */
  private fun closer(policy: Obj, gateway: String, policies: List<Obj>): List<String> {
    val namespace = policy.json.namespace()
    if (parts(policy.json, GATEWAY, gateway, null)?.isEmpty() != true) return emptyList()
    return policies.filter { it.kind == policy.kind && it.json.namespace() == namespace && !merges(it.json) }.flatMap { parts(it.json, GATEWAY, gateway, null).orEmpty() }.distinct()
  }

  /** Whether [policy] adds to the one it is closer than, in place of replacing it. */
  private fun merges(policy: JsonObject): Boolean = policy.text("spec", "mergeType") != null

  /**
   * The listeners among [parts], those a policy is for, that a route attached to [attached] (null for the whole Gateway)
   * goes through: empty when every request of the route meets the policy, null when none does.
   */
  private fun through(attached: List<String?>, parts: List<String>): List<String>? {
    if (parts.isEmpty() || attached.all { it in parts }) return emptyList()
    return parts.filter { null in attached || it in attached }.ifEmpty { null }
  }

  /** The [policies] that apply to [gateway], with the listeners and how many routes have one of their own in their place. */
  fun ofGateway(gateway: JsonObject, policies: List<Obj>): List<Entry> {
    val name = gateway.text("metadata", "name").orEmpty()
    return policies.filter { it.json.namespace() == gateway.namespace() }.mapNotNull { p ->
      val parts = parts(p.json, GATEWAY, name, labels(gateway)) ?: return@mapNotNull null
      val replaced = named(p.json, OVERRIDDEN, name).let { it.routes.size + it.moreRoutes }
      val there = closer(p, name, policies)
      val note = listOfNotNull(if (there.isEmpty()) null else txt(R.string.envoy_replaced_there, there.joinToString()), if (replaced > 0) plural(R.plurals.envoy_replaced_on, replaced, replaced) else null)
      entry(p, answers(p.json).filter { it.namespace == gateway.namespace() && it.gateway == name }, part = parts.joinToString().ifEmpty { null }, note = note.takeIf { it.isNotEmpty() }?.joined("\n"))
    }
  }

  /**
   * A policy of [kind]: whether its Gateways took it, the listeners and the routes that have their own
   * in its place or merge theirs with it, what it applies to, and its fields.
   */
  fun page(kind: String, obj: JsonObject): KindPage {
    val answers = answers(obj)
    val refused = answers.firstOrNull { it.unmet != null }
    val replaced = named(obj, OVERRIDDEN)
    val merged = named(obj, MERGED)
    return (PlainFields.page(obj) ?: KindPage()).copy(
      rows =
        answers.map { row(R.string.label_gateway, raw("${it.at}: ") + txt(if (it.unmet == null) R.string.intg_parent_accepted else R.string.intg_parent_not_accepted)) } +
          listOfNotNull(
            replaced.listeners.takeIf { it.isNotEmpty() }?.let { row(R.string.envoy_label_replaced_there, it.joinToString()) },
            replaced.others?.let { row(R.string.envoy_label_replaced, it) },
            merged.others?.let { row(R.string.envoy_label_merged, it) },
          ),
      headline = txt(if (answers.isEmpty()) R.string.state_no_status else if (refused != null) R.string.state_not_accepted else R.string.state_accepted),
      problem = if (answers.isEmpty()) txt(R.string.envoy_no_answer) else refused?.let { refusal(it) },
      health = if (answers.isEmpty() || refused != null && !failing(kind, refused)) PageHealth.WARN else null,
      links = targets(obj).mapNotNull { t -> t.text("name")?.let { txt(R.string.label_target) to Ref(t.text("kind").orEmpty(), obj.namespace(), it, t.text("group")?.ifEmpty { null }) } }.distinct(),
    )
  }

  /** What is wrong with [policy] at [now], once its Gateways had the time to answer: one refuses it, or none has taken it. */
  fun trouble(policy: Obj, now: Instant): Trouble? {
    if (GatewayPages.going(policy.json)) return null
    val answers = answers(policy.json)
    if (answers.isEmpty()) return Trouble(txt(R.string.envoy_no_answer), failing = false).takeIf { GatewayPages.lasting(policy.json, null, now) }
    val refused = answers.firstOrNull { it.unmet != null } ?: return null
    return Trouble(refusal(refused), failing(policy.kind, refused)).takeIf { GatewayPages.lasting(policy.json, refused.unmet, now) }
  }

  /** Who may enter is not checked as asked when a SecurityPolicy is refused; one in conflict leaves another in force. */
  private fun failing(kind: String, refused: Answer): Boolean = kind == SECURITY && refused.unmet.text("reason") != "Conflicted"

  private fun refusal(answer: Answer): Txt = raw("${answer.at}: ") + (GatewayPages.why(answer.unmet)?.let(::raw) ?: txt(R.string.intg_parent_not_accepted))

  /** The row of [policy] on the page of what it applies to: [on] is the Gateway it comes from for a route, [part] the rules or the listeners it is for alone, and [note] what more there is to say. */
  private fun entry(policy: Obj, answers: List<Answer>, on: String? = null, part: String? = null, note: Txt? = null, applies: Boolean = true): Entry {
    val refused = answers.firstOrNull { it.unmet != null }
    val facts =
      listOfNotNull(
        raw(policy.kind),
        sets(policy.json).takeIf { it.isNotEmpty() }?.joined(", "),
        on?.let { txt(R.string.envoy_on_gateway, it) },
        part?.let { txt(R.string.envoy_only_for, it) },
        if (answers.isEmpty()) txt(R.string.intg_no_status) else null,
      ).joined(" · ")
    val name = policy.json.text("metadata", "name").orEmpty()
    return Entry(
      name,
      listOfNotNull(facts, refused?.let(::refusal) ?: note).joined("\n"),
      ok = if (refused != null) false else true.takeIf { applies && answers.isNotEmpty() },
      target = Ref(policy.kind, policy.json.namespace(), name, GROUP),
    )
  }

  /** What [policy] asks for: in words for who may enter and what may stop a request, else the name of its field. */
  private fun sets(policy: JsonObject): List<Txt> =
    (policy.at("spec") as? JsonObject).orEmpty().filterKeys { it !in FRAME }.map { (key, value) ->
      val timeout = if (key == "timeout") value.text("http", "requestTimeout") else null
      when {
        timeout == null -> WORDS[key]?.let { txt(it) } ?: raw(key)
        // A duration of zero turns it off.
        timeout.none { it in '1'..'9' } -> txt(R.string.envoy_no_request_timeout)
        else -> txt(R.string.envoy_request_timeout, timeout)
      }
    }

  /** What a spec holds beside what it asks for. */
  private val FRAME = setOf("targetRef", "targetRefs", "targetSelectors", "mergeType", "type", "priority")

  private val WORDS =
    mapOf(
      "apiKeyAuth" to R.string.envoy_api_key,
      "basicAuth" to R.string.envoy_basic_auth,
      "oidc" to R.string.envoy_oidc,
      "jwt" to R.string.envoy_jwt,
      "extAuth" to R.string.envoy_ext_auth,
      "authorization" to R.string.envoy_authorization,
      "cors" to R.string.envoy_cors,
      "csrf" to R.string.envoy_csrf,
      "rateLimit" to R.string.envoy_rate_limit,
      "faultInjection" to R.string.envoy_faults,
    )

  private fun targets(policy: JsonObject): List<JsonElement> = listOfNotNull(policy.at("spec", "targetRef")) + policy.list("spec", "targetRefs")

  /**
   * The parts of the [kind] [name], of the namespace of [policy], that it applies to: rules of a
   * route or listeners of a Gateway, empty for all of it; null when it does not apply. Without its
   * [labels], a Gateway is one that a selector picks when it answered.
   */
  private fun parts(policy: JsonObject, kind: String, name: String, labels: Map<String, String>?): List<String>? {
    val named = targets(policy).filter { it.text("kind") == kind && it.text("name") == name }.map { it.text("sectionName") }
    val picked = policy.list("spec", "targetSelectors").any { s -> s.text("kind") == kind && if (labels != null) LabelSelectors.matches(s, labels) else answers(policy).any { it.namespace == policy.namespace() && it.gateway == name } }
    return if (named.isEmpty() && !picked) null else if (picked || null in named) emptyList() else named.filterNotNull()
  }

  /** What a [gateway] of [namespace] said of a policy, called [at] with the listener it is about: the condition it does not meet, null when it took it. */
  private class Answer(val namespace: String?, val gateway: String?, val at: String, val unmet: JsonElement?)

  private fun answers(policy: JsonObject): List<Answer> =
    policy.list("status", "ancestors").map { a ->
      val gateway = a.text("ancestorRef", "name")
      Answer(a.text("ancestorRef", "namespace") ?: policy.namespace(), gateway, listOfNotNull(gateway, a.text("ancestorRef", "sectionName")).joinToString("/"), a.list("conditions").firstOrNull { it.text("type") in TAKEN && it.text("status") == "False" })
    }

  /** The conditions that say whether a Gateway took a policy; a patch is accepted, then programmed. */
  private val TAKEN = setOf("Accepted", "Programmed")

  /** Where a policy gives way or is merged: [listeners] by name, [routes] and their [rules] as namespace/name, and how many more of each it does not name. */
  private class Named(val listeners: List<String>, val routes: List<String>, val moreRoutes: Int, val rules: List<String>, val more: Int) {
    /** The routes and the rules in words; null when it names none. */
    val others: Txt?
      get() = (routes + rules).takeIf { it.isNotEmpty() }?.let { names -> raw(names.joinToString()).let { if (more == 0) it else txt(R.string.envoy_and_more, it, more) } }
  }

  /** What a condition [type] of [policy] names, in the answers of [gateway] alone when given. */
  private fun named(policy: JsonObject, type: String, gateway: String? = null): Named {
    val found =
      policy.list("status", "ancestors")
        .filter { gateway == null || it.text("ancestorRef", "name") == gateway }
        .flatMap { it.list("conditions") }
        .filter { it.text("type") == type && it.text("status") == "True" }
        .flatMap { c -> NAMED.findAll(c.text("message").orEmpty()).map { it.destructured.toList() }.toList() }
        // Each Gateway a route is on repeats what gives way there.
        .distinct()
    fun names(vararg places: String) = found.filter { (place) -> place in places }.flatMap { (_, list) -> list.split(' ') }.filter { it.isNotEmpty() }.distinct()
    fun more(vararg places: String) = found.filter { (place) -> place in places }.sumOf { (_, _, rest) -> rest.toIntOrNull() ?: 0 }
    return Named(
      listeners = names("listeners", "gateway listeners").map { it.substringAfterLast('/') }.distinct(),
      routes = names("routes"),
      moreRoutes = more("routes"),
      rules = names("route rules"),
      more = more("routes", "route rules"),
    )
  }

  /** "This policy is being overridden by other securityPolicies for these gateway listeners: [edge/main/http] and these routes: [web/shop web/blog] and 4 more". */
  private val NAMED = Regex("these ([a-z ]+): \\[([^\\]]*)\\](?: and (\\d+) more)?")

  private const val GATEWAY = "Gateway"
  private const val OVERRIDDEN = "Overridden"
  private const val MERGED = "Merged"

  private fun labels(obj: JsonObject): Map<String, String> = (obj.at("metadata", "labels") as? JsonObject).orEmpty().mapValues { it.value.text().orEmpty() }

  private fun JsonObject.namespace(): String? = text("metadata", "namespace")
}
