package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import java.util.Base64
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
  /**
   * When the last CA certificate of a webhook's `caBundle` ended, once it has: the API server
   * then trusts nothing the webhook serves, and every call to it fails, endpoints or not.
   */
  val caEnded: Instant? = null,
)

/**
 * The object a write goes to: its group, version and resource (plural) as the API serves it,
 * whether it is namespaced, its namespace and name, its labels, the labels of its namespace
 * (null when they could not be read), and the versions the group serves the resource at (null
 * when not known).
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
  val served: List<String>? = null,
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
 * (a webhook called by URL, or endpoint slices that could not be listed). An [external] Service
 * (ExternalName) has no endpoints: the API server calls the name it gives.
 */
data class AdmissionBackend(val ready: Int, val total: Int, val external: Boolean = false)

/** What becomes of writes a check catches, by how its Service answers. */
enum class AdmissionState {
  /** Its Service has a ready endpoint, or it is a policy the API server runs itself. */
  ANSWERS,

  /** Its Service has no ready endpoint, or its CA has ended, and it fails closed: the writes it catches are turned down. */
  BLOCKS,

  /** Its Service has no ready endpoint, or its CA has ended, and it fails open: the writes go through without it. */
  SKIPPED,

  /** Not known: called by URL, or its endpoints could not be read. */
  UNKNOWN,

  /** Not known: its Service is an ExternalName, which the API server calls by name, outside the cluster's endpoints. */
  EXTERNAL,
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
      "pods" to listOf("exec", "attach", "portforward", "ephemeralcontainers", "eviction"),
      "deployments" to listOf("scale"),
      "statefulsets" to listOf("scale"),
      "replicasets" to listOf("scale"),
    )

  /** The operations on the object itself: CONNECT exists only on a subresource. */
  private val OBJECT_OPERATIONS = listOf("CREATE", "UPDATE", "DELETE")

  /**
   * The operation each subresource of Kubernetes goes through admission as: a stream (exec,
   * attach, a forward, a proxy) is CONNECT, a POST of a new object (eviction, binding, token)
   * CREATE, a PUT or PATCH UPDATE. `log` is read only and never goes through admission. A
   * subresource not listed may take any operation.
   */
  private val SUBRESOURCE_OPERATIONS =
    mapOf(
      "exec" to listOf("CONNECT"),
      "attach" to listOf("CONNECT"),
      "portforward" to listOf("CONNECT"),
      "proxy" to listOf("CONNECT"),
      "eviction" to listOf("CREATE"),
      "binding" to listOf("CREATE"),
      "token" to listOf("CREATE"),
      "scale" to listOf("UPDATE"),
      "status" to listOf("UPDATE"),
      "ephemeralcontainers" to listOf("UPDATE"),
      "resize" to listOf("UPDATE"),
      "finalize" to listOf("UPDATE"),
      "approval" to listOf("UPDATE"),
      "log" to emptyList(),
    )

  /** The webhooks of a MutatingWebhookConfiguration or ValidatingWebhookConfiguration, as they stand at [now]. */
  fun webhooks(config: JsonObject, now: Instant = Instant.now()): List<AdmissionCheck> {
    val kind = if (config.str("kind") == "MutatingWebhookConfiguration") AdmissionKind.MUTATING_WEBHOOK else AdmissionKind.VALIDATING_WEBHOOK
    val configName = config.at("metadata", "name").str().orEmpty()
    // The webhooks of a configuration mostly share one bundle.
    val ends = mutableMapOf<String, Instant?>()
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
        caEnded = client?.str("caBundle")?.let { ends.getOrPut(it) { caEnd(it) } }?.takeIf { it <= now },
      )
    }
  }

  /** When the last certificate of [bundle], PEM in base64, ends; null when it holds none that reads. */
  private fun caEnd(bundle: String): Instant? =
    runCatching { KubeTls.parseCertificates(String(Base64.getDecoder().decode(bundle))).maxOf { it.notAfter.toInstant() } }.getOrNull()

  /**
   * The checks of ValidatingAdmissionPolicies or MutatingAdmissionPolicies: one for each binding
   * that names a policy, matched on the policy's constraints and then on the binding's
   * `matchResources` when it has them. A policy no binding names checks nothing.
   */
  fun policies(kind: AdmissionKind, policies: List<JsonObject>, bindings: List<JsonObject>): List<AdmissionCheck> {
    val byName = policies.associateBy { it.at("metadata", "name").str().orEmpty() }
    return bindings.mapNotNull { b ->
      val policy = byName[b.at("spec", "policyName").str() ?: return@mapNotNull null] ?: return@mapNotNull null
      val alone = policy(kind, policy)
      val narrowed = (b.at("spec", "matchResources") as? JsonObject)?.let { scope(it, narrowing = true) }
      alone.copy(scopes = alone.scopes + listOfNotNull(narrowed), binding = b.at("metadata", "name").str(), actions = (b.at("spec", "validationActions") as? JsonArray).orEmpty().mapNotNull { it.str() })
    }
  }

  /** A policy on its own, matched on its `matchConstraints`: what it catches through a binding that does not narrow it. */
  fun policy(kind: AdmissionKind, policy: JsonObject): AdmissionCheck {
    val name = policy.at("metadata", "name").str().orEmpty()
    val spec = policy["spec"] as? JsonObject
    return AdmissionCheck(
      kind = kind,
      config = name,
      name = name,
      scopes = listOf(scope(spec?.at("matchConstraints") as? JsonObject ?: JsonObject(emptyMap()))),
      conditions = spec?.arr("matchConditions").orEmpty().mapNotNull { (it as? JsonObject)?.str("name") },
      failClosed = spec?.str("failurePolicy") != "Ignore",
      params = (spec?.at("paramKind") as? JsonObject)?.str("kind"),
    )
  }

  /**
   * The checks of [checks] that apply to [target], each with the operations it catches on the
   * object and on the subresources a person reaches, or that its rules name.
   */
  fun matching(checks: List<AdmissionCheck>, target: AdmissionTarget): List<AdmissionMatch> {
    if (target.group == GROUP && target.resource in EXEMPT) return emptyList()
    return checks.mapNotNull { c -> match(c, target, opsOf(c, target)) }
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
    if ("*" !in rule.versions && target.version !in rule.versions) {
      if (!equivalent) return false
      if (target.served != null && rule.versions.none { it in target.served }) return false
    }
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
   * subresources, a star on both sides everything, `pods` then a star the pods and every
   * subresource of theirs, a star then `scale` the scale of every resource.
   */
  fun resourceCatches(entry: String, resource: String, subresource: String): Boolean {
    val res = entry.substringBefore('/')
    val sub = if ('/' in entry) entry.substringAfter('/') else ""
    val resOk = res == "*" || res == resource
    val subOk = sub == "*" || sub == subresource
    return resOk && subOk
  }

  /** How [check] answers, from [backends] keyed by the Service it calls (null: endpoints not read). */
  fun state(check: AdmissionCheck, backends: Map<AdmissionService, AdmissionBackend>?): AdmissionState {
    if (!check.kind.webhook) return AdmissionState.ANSWERS
    val down = if (check.failClosed) AdmissionState.BLOCKS else AdmissionState.SKIPPED
    if (check.caEnded != null) return down
    val service = check.service ?: return AdmissionState.UNKNOWN
    val backend = backends?.get(service.copy(port = null, path = null)) ?: return AdmissionState.UNKNOWN
    return when {
      backend.external -> AdmissionState.EXTERNAL
      backend.ready > 0 -> AdmissionState.ANSWERS
      else -> down
    }
  }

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

  /**
   * The items of Now for [read]: each webhook configuration with webhooks whose Service has no
   * ready endpoint or whose CA has ended, by name. One that fails closed turns away every write it
   * catches, whatever object it is: a page shows it on the objects it checks, Now on the cluster.
   * A webhook called by URL or through an ExternalName is known to be down by its CA alone.
   */
  fun attention(read: AdmissionRead): List<AttentionItem.Webhook> =
    read.checks
      .filter { it.kind.webhook }
      .map { it to state(it, read.backends) }
      .filter { (_, s) -> s == AdmissionState.BLOCKS || s == AdmissionState.SKIPPED }
      .groupBy { (c, _) -> c.kind.configKind to c.config }
      .toSortedMap(compareBy({ it.second }, { it.first }))
      .map { (key, down) ->
        // One called by URL has no Service: its own name tells it.
        fun services(state: AdmissionState?, ended: Boolean = false) =
          down.filter { (c, s) -> (state == null || s == state) && (!ended || c.caEnded != null) }.map { (c, _) -> c.service?.let { "${it.namespace}/${it.name}" } ?: c.name }.distinct()
        val closed = services(AdmissionState.BLOCKS)
        AttentionItem.Webhook(
          kind = key.first,
          name = key.second,
          webhooks = down.map { (c, _) -> c.name }.distinct(),
          services = closed.ifEmpty { services(null) },
          failClosed = closed.isNotEmpty(),
          skipped = if (closed.isEmpty()) emptyList() else services(AdmissionState.SKIPPED) - closed.toSet(),
          expired = services(if (closed.isEmpty()) null else AdmissionState.BLOCKS, ended = true),
        )
      }

  /**
   * What turned a write down, as the API server names it in [said]: the configurations of [read]
   * that hold the webhook, whether it denied the write or could not be called, or the policy.
   */
  fun refusers(said: String, read: AdmissionRead?): List<Ref> {
    val policy = REFUSING_POLICY.find(said)?.groupValues?.get(1)
    if (policy != null) return listOf(Ref(AdmissionKind.VALIDATING_POLICY.configKind, null, policy, GROUP))
    val webhook = REFUSING_WEBHOOK.find(said)?.groupValues?.get(1) ?: return emptyList()
    return read?.checks.orEmpty().filter { it.kind.webhook && it.name == webhook }.map(AdmissionPages::refOf).distinct()
  }

  /** The words of the API server for a webhook that denied a write and for one it could not call. */
  private val REFUSING_WEBHOOK = Regex("(?:admission|failed calling) webhook \"([^\"]+)\"")

  /** Its words for a policy that denied a write. */
  private val REFUSING_POLICY = Regex("ValidatingAdmissionPolicy '([^']+)'(?: with binding '[^']*')? denied request")

  /**
   * The write a request makes on [target], by its [method] and [path] as a dry run gave them:
   * the operation, on the object or one of its subresources. Null for a request on another
   * object (the Job a CronJob starts, the Backup Velero is asked for), or one admission never sees.
   */
  fun opOf(method: String, path: String, target: AdmissionTarget): AdmissionOp? {
    val parts = path.substringBefore('?').trim('/').split('/')
    // /api/v1/... or /apis/<group>/<version>/...
    val rest =
      when (parts.firstOrNull()) {
        "api" -> parts.drop(2)
        "apis" -> parts.drop(3)
        else -> return null
      }
    // A namespaced path drops its namespace; a Namespace's own (its status, its finalize) keeps it.
    val ownNamespace = target.group.isEmpty() && target.resource == "namespaces"
    val local = if (rest.firstOrNull() == "namespaces" && rest.size > 2 && !ownNamespace) rest.drop(2) else rest
    if (local.getOrNull(0) != target.resource || local.getOrNull(1) != target.name) return null
    val sub = local.getOrNull(2).orEmpty()
    val operation =
      when (method.uppercase()) {
        "POST" -> if (sub in CONNECTS) "CONNECT" else "CREATE"
        "PUT", "PATCH" -> "UPDATE"
        "DELETE" -> "DELETE"
        else -> return null
      }
    return AdmissionOp(operation, sub)
  }

  private val CONNECTS = setOf("exec", "attach", "portforward", "proxy")

  /** A webhook down for less than this may be restarting: one replica rolled, its node drained. */
  val DOWN_GRACE: Duration = Duration.ofMinutes(5)

  /** What [lasting] says: the configurations down past [DOWN_GRACE], and since when each one down is. */
  data class Lasting(val items: List<AttentionItem.Webhook>, val since: Map<String, Long>)

  /** A [lasting] read further back than this says nothing of what was down since: it starts again. A widget reads up to every 2 h. */
  val SINCE_KEPT: Duration = Duration.ofHours(3)

  /**
   * Of [down], read at [now] (epoch milliseconds), the configurations down for [DOWN_GRACE] or
   * more, by [since]: when each was first read down, by `kind|name`, as the read at [sinceAt]
   * left it (null: none). A configuration read down for the first time starts its wait now; one
   * no longer down is forgotten.
   */
  fun lasting(down: List<AttentionItem.Webhook>, since: Map<String, Long>, sinceAt: Long?, now: Long): Lasting {
    val known = if (sinceAt != null && now - sinceAt <= SINCE_KEPT.toMillis()) since else emptyMap()
    val seen = down.associate { w -> "${w.kind}|${w.name}".let { it to (known[it] ?: now) } }
    return Lasting(down.filter { now - seen.getValue("${it.kind}|${it.name}") >= DOWN_GRACE.toMillis() }, seen)
  }

  /**
   * The writes a page asks [check] about: on the object, then on the subresources a person
   * reaches or its rules name, each with the operations it can take, so a rule that overlaps only
   * on a write that cannot happen (CREATE on `pods/exec`) catches nothing.
   */
  private fun opsOf(check: AdmissionCheck, target: AdmissionTarget): List<AdmissionOp> {
    val named =
      check.scopes.flatMap { s -> s.rules.flatMap { r -> r.resources } }.mapNotNull { e ->
        val res = e.substringBefore('/')
        val sub = e.substringAfter('/', "")
        sub.takeIf { (res == target.resource || res == "*") && it.isNotEmpty() && it != "*" }
      }
    val subs = (SUBRESOURCES[target.resource].orEmpty() + named).distinct()
    return OBJECT_OPERATIONS.map { AdmissionOp(it) } + subs.flatMap { s -> (SUBRESOURCE_OPERATIONS[s] ?: OPERATIONS).map { AdmissionOp(it, s) } }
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

  private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.arr(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
}

/**
 * The admission checks of a cluster as one read: every webhook and bound policy, how the Service
 * of each webhook answers ([backends], null when endpoint slices could not be read), the labels
 * of each namespace when a check picks namespaces by them ([namespaceLabels], null when they
 * could not be read), the kinds of configuration the credentials may not list ([unread]), and
 * whether they may list none of those the cluster serves ([refused]): no page can tell its checks.
 */
data class AdmissionRead(
  val checks: List<AdmissionCheck> = emptyList(),
  val backends: Map<AdmissionService, AdmissionBackend>? = emptyMap(),
  val namespaceLabels: Map<String, Map<String, String>>? = emptyMap(),
  val unread: List<String> = emptyList(),
  val refused: Boolean = false,
)

/** A check that applies to an object, and how it answers. */
data class AdmissionRow(val match: AdmissionMatch, val state: AdmissionState)

/**
 * The checks that apply to one object, what stops its writes first; [unread] as in [AdmissionRead].
 * For a workload, [pods] are the checks down that turn away the pods it creates, which its own
 * writes go through without: a rollout or a restart stalls. For a workload that creates none
 * now (scaled to 0, a Job suspended or ended), those checks are [ahead]: what a write that
 * makes pods again runs into, which the tab does not count. [target] is the object they were
 * matched to.
 */
data class AdmissionView(val rows: List<AdmissionRow>, val unread: List<String> = emptyList(), val pods: List<AdmissionRow> = emptyList(), val target: AdmissionTarget? = null, val ahead: List<AdmissionRow> = emptyList()) {
  /**
   * The checks that apply for certain and whose webhook has no ready endpoint, writes turned down
   * or not, with those on its pods that its own writes do not count already: the count of the
   * Admission tab. A check that only may apply ("May apply") is left out.
   */
  val down: Int
    get() = rows.count { it.match.certain && (it.state == AdmissionState.BLOCKS || it.state == AdmissionState.SKIPPED) } + podsOnly.size

  /** Whether a check counted [down] fails closed: writes it catches fail, so the count is red; else amber, they go through unchecked. */
  val blocking: Boolean
    get() = pods.isNotEmpty() || rows.any { it.match.certain && it.state == AdmissionState.BLOCKS }

  /** The checks the tab lists, each once: what the label of the tab counts. */
  val count: Int
    get() = rows.size + podsOnly.size

  /** Whether the tab has anything to show. */
  val shows: Boolean
    get() = rows.isNotEmpty() || pods.isNotEmpty()

  private val podsOnly: List<AdmissionRow>
    get() = pods.filter { p -> rows.none { it.match.certain && it.state == AdmissionState.BLOCKS && it.match.check == p.match.check } }

  /**
   * What a write sheet tells of admission for a write of [op] on the object (null: a write on
   * another object, which this view says nothing of): the checks that catch it, and when it makes
   * new pods ([makesPods]: a restart, a scale up, a rollback) the checks down that turn them away
   * and that the write itself does not go through. Null when there is nothing to tell.
   */
  fun through(op: AdmissionOp?, makesPods: Boolean): AdmissionThrough? {
    // Matched again for that one write: a rule on `*` catches a subresource the tab does not list.
    val on = target
    val caught = if (op == null || on == null) emptyList() else rows.mapNotNull { r -> Admission.match(r.match.check, on, listOf(op))?.let { AdmissionRow(it, r.state) } }
    val onPods = if (makesPods) (pods + ahead).filter { p -> caught.none { it.match.check == p.match.check } } else emptyList()
    return AdmissionThrough(caught, onPods).takeIf { caught.isNotEmpty() || onPods.isNotEmpty() }
  }
}

/**
 * The checks one write goes through ([rows], those that stop writes first) and the checks down
 * that turn away the new pods it makes ([pods]).
 */
data class AdmissionThrough(val rows: List<AdmissionRow>, val pods: List<AdmissionRow> = emptyList()) {
  /** The checks whose webhook has no ready endpoint: each is a row of its own on the sheet. */
  val down: List<AdmissionRow>
    get() = rows.filter { it.state == AdmissionState.BLOCKS || it.state == AdmissionState.SKIPPED }

  /** The checks that answer and apply for certain. */
  val answering: List<AdmissionRow>
    get() = rows.filter { it.state == AdmissionState.ANSWERS && it.match.certain }

  /** The rest: whose Service could not be told, or that only may apply. */
  val unsure: List<AdmissionRow>
    get() = rows - down.toSet() - answering.toSet()
}

/** [target] with the labels of its namespace as this read has them (null when they were not read). */
fun AdmissionRead.placed(target: AdmissionTarget): AdmissionTarget =
  target.copy(namespaceLabels = if (!target.namespaced || target.namespace == null) emptyMap() else namespaceLabels?.get(target.namespace))

/** The checks of this read that apply to [target], those that stop writes first, then as the API server runs them: mutating before validating. */
fun AdmissionRead.rows(target: AdmissionTarget): List<AdmissionRow> =
  Admission.matching(checks, placed(target))
    .map { AdmissionRow(it, Admission.state(it.check, backends)) }
    .sortedWith(compareBy({ STATE_ORDER.indexOf(it.state) }, { !it.match.check.kind.mutating }, { !it.match.check.kind.webhook }, { it.match.check.config }, { it.match.check.name }, { it.match.check.binding }))

/**
 * The checks of this read that apply to [target], with the kinds it could not read; for a
 * workload whose pods carry [podLabels], the checks that turn its new pods away now, or once it
 * makes pods again when it [creates] none now.
 */
fun AdmissionRead.view(target: AdmissionTarget, podLabels: Map<String, String>? = null, creates: Boolean = true): AdmissionView {
  val onPods = podLabels?.let { blockingPods(target.namespace ?: return@let emptyList(), it) }.orEmpty()
  return AdmissionView(rows(target), unread, if (creates) onPods else emptyList(), placed(target), if (creates) emptyList() else onPods)
}

/**
 * The checks of this read that turn away a new pod of [namespace] with [labels] now: they catch
 * its creation for certain, fail closed, and their webhook has no ready endpoint.
 */
fun AdmissionRead.blockingPods(namespace: String, labels: Map<String, String>): List<AdmissionRow> =
  rows(AdmissionTarget("", "v1", "pods", true, namespace, "", labels)).filter { r ->
    r.state == AdmissionState.BLOCKS && r.match.certain && r.match.ops.any { it.operation == "CREATE" && it.subresource.isEmpty() }
  }

private val STATE_ORDER = listOf(AdmissionState.BLOCKS, AdmissionState.SKIPPED, AdmissionState.UNKNOWN, AdmissionState.EXTERNAL, AdmissionState.ANSWERS)

/**
 * The ready endpoints of each Service of [services], from the EndpointSlices of their namespaces
 * (`kubernetes.io/service-name` names a slice's Service). An endpoint whose `ready` is not said
 * is ready, as the API defines it. A Service no slice names has none.
 */
fun admissionBackends(services: Collection<AdmissionService>, slices: List<JsonObject>): Map<AdmissionService, AdmissionBackend> {
  val endpoints =
    slices.groupBy { s -> s.at("metadata").at("namespace").text().orEmpty() to s.at("metadata").at("labels").at("kubernetes.io/service-name").text().orEmpty() }
      .mapValues { (_, of) -> of.flatMap { (it["endpoints"] as? JsonArray).orEmpty() } }
  return services.map { it.copy(port = null, path = null) }.distinct().associateWith { svc ->
    val eps = endpoints[svc.namespace to svc.name].orEmpty()
    AdmissionBackend(ready = eps.count { it.at("conditions").at("ready").text() != "false" }, total = eps.size)
  }
}
