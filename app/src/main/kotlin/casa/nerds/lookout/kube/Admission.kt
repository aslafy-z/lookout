package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What runs an admission check: a webhook of a configuration, or a policy the API server evaluates itself. */
enum class AdmissionKind(val configKind: String, val mutating: Boolean, val webhook: Boolean) {
  MUTATING_WEBHOOK("MutatingWebhookConfiguration", mutating = true, webhook = true),
  VALIDATING_WEBHOOK("ValidatingWebhookConfiguration", mutating = false, webhook = true),
  MUTATING_POLICY("MutatingAdmissionPolicy", mutating = true, webhook = false),
  VALIDATING_POLICY("ValidatingAdmissionPolicy", mutating = false, webhook = false),
}

/**
 * One rule of `rules` (a webhook) or `resourceRules` (a policy): the operations, API groups,
 * versions and resources it catches, its scope, and for a policy the names it narrows to.
 * Each list holds `*` for any.
 */
data class AdmissionRule(
  val operations: List<String>,
  val groups: List<String>,
  val versions: List<String>,
  val resources: List<String>,
  val scope: String = "*",
  val names: List<String> = emptyList(),
)

/**
 * What a check is matched on. A webhook has one; a policy has its own `matchConstraints` and,
 * when its binding narrows it, the binding's `matchResources`: a request must pass both.
 * A null selector picks everything, as an absent or empty one does in the API.
 */
data class AdmissionScope(
  val rules: List<AdmissionRule>,
  val excluded: List<AdmissionRule> = emptyList(),
  val namespaceSelector: JsonElement? = null,
  val objectSelector: JsonElement? = null,
  /** `matchPolicy: Equivalent` (the default): a rule catches its resource at any version the group serves. */
  val equivalent: Boolean = true,
  /** A binding's `matchResources` without rules narrows by its selectors only: any resource of the policy passes. */
  val anyResource: Boolean = false,
)

/** The Service a webhook calls. */
data class AdmissionService(val namespace: String, val name: String, val port: Int? = null, val path: String? = null)

/**
 * One check the API server runs on a write: a webhook of a configuration ([config] holds it,
 * [name] is the webhook's), or a policy ([config] and [name] are the policy's) through one of
 * its bindings ([binding]). [conditions] are the names of its `matchConditions`, CEL that Lookout
 * does not evaluate. [failClosed] is `failurePolicy: Fail`, the default: a call that fails turns
 * the write down. [actions] are a ValidatingAdmissionPolicyBinding's `validationActions`.
 */
data class AdmissionCheck(
  val kind: AdmissionKind,
  val config: String,
  val name: String,
  val scopes: List<AdmissionScope>,
  val conditions: List<String> = emptyList(),
  val failClosed: Boolean = true,
  val service: AdmissionService? = null,
  val url: String? = null,
  val sideEffects: String? = null,
  val timeout: Int? = null,
  val binding: String? = null,
  val actions: List<String> = emptyList(),
  /** A policy's `paramKind`, when it reads its settings from another object. */
  val params: String? = null,
)

/**
 * The object a write goes to: its group, version and resource (plural) as the API serves it,
 * whether it is namespaced, its namespace and name, its labels, and the labels of its namespace
 * (null when they could not be read).
 */
data class AdmissionTarget(
  val group: String,
  val version: String,
  val resource: String,
  val namespaced: Boolean,
  val namespace: String?,
  val name: String,
  val labels: Map<String, String> = emptyMap(),
  val namespaceLabels: Map<String, String>? = emptyMap(),
)

/** One write a check may see: an operation on the object itself (empty [subresource]) or on one of its subresources. */
data class AdmissionOp(val operation: String, val subresource: String = "")

/** Why a check only may apply: Lookout cannot tell it from what it read. */
enum class AdmissionDoubt {
  /** Its `matchConditions` decide, CEL on the request that Lookout does not evaluate. */
  CONDITION,

  /** It picks namespaces by label and the object's namespace could not be read. */
  NAMESPACE_UNREAD,
}

/** A check that applies to an object, for [ops]; [doubts] say why it only may. */
data class AdmissionMatch(val check: AdmissionCheck, val ops: List<AdmissionOp>, val doubts: Set<AdmissionDoubt> = emptySet()) {
  val certain: Boolean
    get() = doubts.isEmpty()
}

/**
 * How the Service of a webhook answers: [ready] endpoints of [total]; null when it was not read
 * (a webhook called by URL, or endpoint slices that could not be listed).
 */
data class AdmissionBackend(val ready: Int, val total: Int)

/** What becomes of writes a check catches, by how its Service answers. */
enum class AdmissionState {
  /** Its Service has a ready endpoint, or it is a policy the API server runs itself. */
  ANSWERS,

  /** Its Service has no ready endpoint and it fails closed: the writes it catches are turned down. */
  BLOCKS,

  /** Its Service has no ready endpoint and it fails open: the writes go through without it. */
  SKIPPED,

  /** Not known: called by URL, or its endpoints could not be read. */
  UNKNOWN,
}

/**
 * Which admission webhooks and policies apply to an object, matched as the API server matches
 * them (`k8s.io/apiserver/pkg/admission/plugin/webhook/predicates`): by rules (operations,
 * groups, versions, resources and subresources, scope), by the labels of the object's namespace
 * and of the object, and for a policy by its binding too. `matchConditions` are CEL on the
 * request: a check that has them only may apply, and says so.
 */
object Admission {
  const val GROUP = "admissionregistration.k8s.io"

  /** Every operation a rule can name, in the order the API lists them. */
  val OPERATIONS = listOf("CREATE", "UPDATE", "DELETE", "CONNECT")

  /**
   * The configurations and policies the API server never sends through admission, so that a
   * broken webhook can always be fixed (`IsExemptAdmissionConfigurationResource`).
   */
  private val EXEMPT = setOf("mutatingwebhookconfigurations", "validatingwebhookconfigurations", "mutatingadmissionpolicies", "mutatingadmissionpolicybindings", "validatingadmissionpolicies", "validatingadmissionpolicybindings")

  /**
   * The subresources a person reaches from Lookout, by resource: a shell (exec, attach), a
   * forward, a debug container, a drain's eviction, a scale. A check on another subresource
   * shows when its rule names it.
   */
  private val SUBRESOURCES =
    mapOf(
      "pods" to listOf(AdmissionOp("CONNECT", "exec"), AdmissionOp("CONNECT", "attach"), AdmissionOp("CONNECT", "portforward"), AdmissionOp("UPDATE", "ephemeralcontainers"), AdmissionOp("CREATE", "eviction")),
      "deployments" to listOf(AdmissionOp("UPDATE", "scale")),
      "statefulsets" to listOf(AdmissionOp("UPDATE", "scale")),
      "replicasets" to listOf(AdmissionOp("UPDATE", "scale")),
    )

  /** The webhooks of a MutatingWebhookConfiguration or ValidatingWebhookConfiguration. */
  fun webhooks(config: JsonObject): List<AdmissionCheck> {
    val kind = if (config.str("kind") == "MutatingWebhookConfiguration") AdmissionKind.MUTATING_WEBHOOK else AdmissionKind.VALIDATING_WEBHOOK
    val configName = config.at("metadata", "name").str().orEmpty()
    return config.arr("webhooks").mapNotNull { w ->
      val o = w as? JsonObject ?: return@mapNotNull null
      val client = o.at("clientConfig") as? JsonObject
      val svc = client?.at("service") as? JsonObject
      AdmissionCheck(
        kind = kind,
        config = configName,
        name = o.str("name").orEmpty(),
        scopes = listOf(AdmissionScope(rules(o.arr("rules")), namespaceSelector = o["namespaceSelector"], objectSelector = o["objectSelector"], equivalent = o.str("matchPolicy") != "Exact")),
        conditions = o.arr("matchConditions").mapNotNull { (it as? JsonObject)?.str("name") },
        failClosed = o.str("failurePolicy") != "Ignore",
        service = svc?.let { AdmissionService(it.str("namespace").orEmpty(), it.str("name").orEmpty(), it.str("port")?.toIntOrNull(), it.str("path")) },
        url = client?.str("url"),
        sideEffects = o.str("sideEffects"),
        timeout = o.str("timeoutSeconds")?.toIntOrNull(),
      )
    }
  }

  /**
   * The checks of ValidatingAdmissionPolicies or MutatingAdmissionPolicies: one for each binding
   * that names a policy, matched on the policy's constraints and then on the binding's
   * `matchResources` when it has them. A policy no binding names checks nothing.
   */
  fun policies(kind: AdmissionKind, policies: List<JsonObject>, bindings: List<JsonObject>): List<AdmissionCheck> {
    val byName = policies.associateBy { it.at("metadata", "name").str().orEmpty() }
    return bindings.mapNotNull { b ->
      val policyName = b.at("spec", "policyName").str() ?: return@mapNotNull null
      val policy = byName[policyName] ?: return@mapNotNull null
      val spec = policy["spec"] as? JsonObject
      val narrowed = (b.at("spec", "matchResources") as? JsonObject)?.let { scope(it, narrowing = true) }
      AdmissionCheck(
        kind = kind,
        config = policyName,
        name = policyName,
        scopes = listOfNotNull(scope(spec?.at("matchConstraints") as? JsonObject ?: JsonObject(emptyMap())), narrowed),
        conditions = spec?.arr("matchConditions").orEmpty().mapNotNull { (it as? JsonObject)?.str("name") },
        failClosed = spec?.str("failurePolicy") != "Ignore",
        binding = b.at("metadata", "name").str(),
        actions = (b.at("spec", "validationActions") as? JsonArray).orEmpty().mapNotNull { it.str() },
        params = (spec?.at("paramKind") as? JsonObject)?.str("kind"),
      )
    }
  }

  /**
   * The checks of [checks] that apply to [target], each with the operations it catches on the
   * object and on the subresources a person reaches, or that its rules name. [ops] narrows them to
   * one write (a write sheet's).
   */
  fun matching(checks: List<AdmissionCheck>, target: AdmissionTarget, ops: List<AdmissionOp>? = null): List<AdmissionMatch> {
    if (target.group == GROUP && target.resource in EXEMPT) return emptyList()
    return checks.mapNotNull { c -> match(c, target, ops ?: opsOf(c, target)) }
  }

  /** Whether [check] catches [target] for some of [ops], and for which, with what keeps it uncertain. */
  fun match(check: AdmissionCheck, target: AdmissionTarget, ops: List<AdmissionOp>): AdmissionMatch? {
    val doubts = mutableSetOf<AdmissionDoubt>()
    for (s in check.scopes) {
      when (picksNamespace(s.namespaceSelector, target)) {
        false -> return null
        null -> doubts += AdmissionDoubt.NAMESPACE_UNREAD
        true -> Unit
      }
      if (!picks(s.objectSelector, target.labels)) return null
    }
    val caught = ops.filter { op -> check.scopes.all { s -> (s.anyResource || s.rules.any { catches(it, s.equivalent, target, op) }) && s.excluded.none { catches(it, s.equivalent, target, op) } } }
    if (caught.isEmpty()) return null
    if (check.conditions.isNotEmpty()) doubts += AdmissionDoubt.CONDITION
    return AdmissionMatch(check, caught, doubts)
  }

  /** Whether [rule] catches [op] on [target]. */
  fun catches(rule: AdmissionRule, equivalent: Boolean, target: AdmissionTarget, op: AdmissionOp): Boolean {
    if ("*" !in rule.operations && op.operation !in rule.operations) return false
    if ("*" !in rule.groups && target.group !in rule.groups) return false
    // Equivalent: the API server converts the request to a version the rule names when the group serves the same resource there.
    if (!equivalent && "*" !in rule.versions && target.version !in rule.versions) return false
    if (rule.resources.none { resourceCatches(it, target.resource, op.subresource) }) return false
    when (rule.scope) {
      "Cluster" -> if (target.namespaced) return false
      "Namespaced" -> if (!target.namespaced) return false
    }
    return rule.names.isEmpty() || target.name in rule.names
  }

  /**
   * Whether an entry of `resources` names [resource] or its [subresource]. A star stands for any
   * name on its side of the slash: a star alone is every resource and none of their
   * subresources, a star on both sides everything, `pods` then a star every subresource of pods,
   * a star then `scale` the scale of every resource.
   */
  fun resourceCatches(entry: String, resource: String, subresource: String): Boolean {
    val res = entry.substringBefore('/')
    val sub = if ('/' in entry) entry.substringAfter('/') else ""
    val resOk = res == "*" || res == resource
    val subOk = if (sub == "*") subresource.isNotEmpty() || res == "*" else sub == subresource
    return resOk && subOk
  }

  /** How [check] answers, from [backends] keyed by the Service it calls (null: endpoints not read). */
  fun state(check: AdmissionCheck, backends: Map<AdmissionService, AdmissionBackend>?): AdmissionState {
    if (!check.kind.webhook) return AdmissionState.ANSWERS
    val service = check.service ?: return AdmissionState.UNKNOWN
    val backend = backends?.get(service.copy(port = null, path = null)) ?: return AdmissionState.UNKNOWN
    return when {
      backend.ready > 0 -> AdmissionState.ANSWERS
      check.failClosed -> AdmissionState.BLOCKS
      else -> AdmissionState.SKIPPED
    }
  }

  /**
   * The write a request of a write sheet is, from its method and path: the resource, subresource
   * and operation the API server matches. Null for a path that names no object of [target]'s kind
   * and name: that write goes to another object, which this page did not read.
   */
  fun opOf(method: String, path: String, target: AdmissionTarget): AdmissionOp? {
    val parts = path.substringBefore('?').trim('/').split('/')
    // /api/v1/... or /apis/<group>/<version>/...
    val rest = when {
      parts.firstOrNull() == "api" -> parts.drop(2)
      parts.firstOrNull() == "apis" -> parts.drop(3)
      else -> return null
    }
    val local = if (rest.firstOrNull() == "namespaces" && rest.size > 2) rest.drop(2) else rest
    val resource = local.getOrNull(0) ?: return null
    val name = local.getOrNull(1)
    val sub = local.getOrNull(2).orEmpty()
    if (resource != target.resource || name != target.name) return null
    val operation =
      when (method.uppercase()) {
        "POST" -> if (sub in CONNECTS) "CONNECT" else "CREATE"
        "PUT", "PATCH" -> "UPDATE"
        "DELETE" -> "DELETE"
        "GET" -> if (sub in CONNECTS) "CONNECT" else return null
        else -> return null
      }
    return AdmissionOp(operation, sub)
  }

  private val CONNECTS = setOf("exec", "attach", "portforward", "proxy")

  /**
   * The resources a check names, for the page of its configuration: (group, resource,
   * subresource) once each, `*` kept as written. Every group and resource is one entry.
   */
  fun named(check: AdmissionCheck): List<Triple<String, String, String>> =
    check.scopes.first().rules.flatMap { r -> r.groups.flatMap { g -> r.resources.map { e -> Triple(g, e.substringBefore('/'), if ('/' in e) e.substringAfter('/') else "") } } }.distinct()

  /** The operations a check's first scope names, `*` as every one. */
  fun operations(check: AdmissionCheck): List<String> {
    val named = check.scopes.first().rules.flatMap { it.operations }.toSet()
    return if ("*" in named) OPERATIONS else OPERATIONS.filter { it in named }
  }

  /** The writes a page asks [check] about: on the object, then on the subresources a person reaches or its rules name. */
  private fun opsOf(check: AdmissionCheck, target: AdmissionTarget): List<AdmissionOp> {
    val named =
      check.scopes.flatMap { s -> s.rules.flatMap { r -> r.resources } }.mapNotNull { e ->
        val res = e.substringBefore('/')
        val sub = e.substringAfter('/', "")
        sub.takeIf { (res == target.resource || res == "*") && it.isNotEmpty() && it != "*" }
      }
    val subs = (SUBRESOURCES[target.resource].orEmpty().map { it.subresource } + named).distinct()
    return OPERATIONS.map { AdmissionOp(it) } + subs.flatMap { s -> OPERATIONS.map { AdmissionOp(it, s) } }
  }

  /**
   * Whether a namespaceSelector picks [target]: a Namespace is matched on its own labels, any
   * other cluster-scoped object always; null when the labels it needs could not be read.
   */
  private fun picksNamespace(selector: JsonElement?, target: AdmissionTarget): Boolean? {
    if (selects(selector)) return true
    if (target.group.isEmpty() && target.resource == "namespaces") return LabelSelectors.matches(selector, target.labels)
    if (!target.namespaced) return true
    val labels = target.namespaceLabels ?: return null
    return LabelSelectors.matches(selector, labels)
  }

  private fun picks(selector: JsonElement?, labels: Map<String, String>): Boolean = selects(selector) || LabelSelectors.matches(selector, labels)

  /** An absent or empty selector picks everything. */
  private fun selects(selector: JsonElement?): Boolean {
    val o = selector as? JsonObject ?: return true
    return (o["matchLabels"] as? JsonObject).isNullOrEmpty() && o.arr("matchExpressions").isEmpty()
  }

  private fun scope(o: JsonObject, narrowing: Boolean = false): AdmissionScope =
    AdmissionScope(
      rules(o.arr("resourceRules")),
      rules(o.arr("excludeResourceRules")),
      namespaceSelector = o["namespaceSelector"],
      objectSelector = o["objectSelector"],
      equivalent = o.str("matchPolicy") != "Exact",
      anyResource = narrowing && o.arr("resourceRules").isEmpty(),
    )

  private fun rules(list: JsonArray): List<AdmissionRule> =
    list.mapNotNull { r ->
      val o = r as? JsonObject ?: return@mapNotNull null
      AdmissionRule(
        operations = o.arr("operations").mapNotNull { it.str() },
        groups = o.arr("apiGroups").mapNotNull { it.str() },
        versions = o.arr("apiVersions").mapNotNull { it.str() },
        resources = o.arr("resources").mapNotNull { it.str() },
        scope = o.str("scope") ?: "*",
        names = o.arr("resourceNames").mapNotNull { it.str() },
      )
    }

  private fun JsonElement?.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this ?: return null
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.arr(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
}
