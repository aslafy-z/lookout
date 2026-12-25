package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The pages of the admission objects: a webhook configuration with its webhooks, whether each
 * one's Service answers and what it catches; an admission policy with its bindings; a binding
 * with its policy. The words of a check on an object's Admission tab are here too.
 */
object AdmissionPages {
  val CONFIG_KINDS = setOf("MutatingWebhookConfiguration", "ValidatingWebhookConfiguration")
  val POLICY_KINDS = setOf("ValidatingAdmissionPolicy", "MutatingAdmissionPolicy")
  val BINDING_KINDS = setOf("ValidatingAdmissionPolicyBinding", "MutatingAdmissionPolicyBinding")

  /** Whether an object of [kind] in [group] has a page here. */
  fun designs(group: String, kind: String): Boolean = group == Admission.GROUP && (kind in CONFIG_KINDS || kind in POLICY_KINDS || kind in BINDING_KINDS)

  /** The page of an admission object of [kind]: [read] tells the Services, the bindings and the namespaces; [kinds] is the catalog, to name what a rule catches. */
  fun of(kind: String, obj: JsonObject, read: AdmissionRead?, kinds: List<ApiKind>?): KindPage? =
    when (kind) {
      in CONFIG_KINDS -> config(JsonObject(obj + ("kind" to JsonPrimitive(kind))), read, kinds)
      in POLICY_KINDS -> policy(kind, obj, read, kinds)
      in BINDING_KINDS -> binding(kind, obj)
      else -> null
    }

  /**
   * A MutatingWebhookConfiguration or ValidatingWebhookConfiguration: how many webhooks, each
   * with whether its Service answers (it opens the Service), its rules and selectors as the
   * cluster wrote them, and the namespaces it picks; then the kinds its rules catch, each opening
   * those objects in Search. A webhook that fails closed with no ready endpoint, or with a CA that
   * has ended, is broken: every write it catches is turned down.
   */
  fun config(obj: JsonObject, read: AdmissionRead?, kinds: List<ApiKind>?): KindPage {
    val checks = Admission.webhooks(obj)
    val states = checks.map { Admission.state(it, read?.backends) }
    val blocking = states.count { it == AdmissionState.BLOCKS }
    val skipped = states.count { it == AdmissionState.SKIPPED }
    // What is told is what stops writes, else what goes through unchecked: for each, why.
    val ended = checks.count { it.caEnded != null && it.failClosed == (blocking > 0) }
    val silent = (if (blocking > 0) blocking else skipped) - ended
    val entries =
      checks.zip(states).map { (c, state) ->
        val backend = c.service?.let { read?.backends?.get(it.copy(port = null, path = null)) }
        Entry(
          c.name,
          detail = stateLine(c, state, backend),
          ok = when (state) {
            AdmissionState.ANSWERS -> true
            AdmissionState.BLOCKS -> false
            else -> null
          },
          look = state == AdmissionState.SKIPPED,
          target = c.service?.let { Ref("Service", it.namespace, it.name) },
          lines = raw(rulesBlock(c)),
          facts = listOfNotNull(namespacesPicked(c, read)?.let { txt(R.string.adm_label_in) to it }),
        )
      }
    return KindPage(
      headline = if (blocking > 0 || skipped > 0) txt(R.string.adm_state_down) else plural(R.plurals.adm_webhooks, checks.size, checks.size),
      problem =
        joined(
          "\n",
          if (ended > 0) plural(if (blocking > 0) R.plurals.adm_page_ca_blocking else R.plurals.adm_page_ca_skipped, ended, ended) else null,
          if (silent > 0) plural(if (blocking > 0) R.plurals.adm_page_blocking else R.plurals.adm_page_skipped, silent, silent) else null,
        ),
      health = when {
        blocking > 0 -> PageHealth.FAIL
        skipped > 0 -> PageHealth.WARN
        else -> null
      },
      listTitle = txt(R.string.adm_list_webhooks),
      entries = entries,
      lists = listOf(catches(checks, read, kinds)),
    )
  }

  /**
   * A ValidatingAdmissionPolicy or MutatingAdmissionPolicy: how many bindings put it to work
   * (one with none checks nothing), what it does when it cannot be evaluated, where it reads its
   * settings, what the API server found wrong in its expressions, and the kinds it catches. Without the admission read, or when the policies or
   * their bindings may not be listed, the page says the bindings could not be read, never that
   * there are none.
   */
  fun policy(kind: String, obj: JsonObject, read: AdmissionRead?, kinds: List<ApiKind>?): KindPage {
    val name = obj.at("metadata", "name").str().orEmpty()
    val checks = read?.checks.orEmpty().filter { it.kind.configKind == kind && it.config == name }
    val spec = obj["spec"] as? JsonObject
    val rows =
      listOfNotNull(
        row(R.string.adm_label_failure, spec.at("failurePolicy").str() ?: "Fail"),
        (spec.at("paramKind") as? JsonObject)?.let { p -> row(R.string.adm_label_params, listOfNotNull(p.str("kind"), p.str("apiVersion")).joinToString(" · ")) },
        (spec.at("matchConditions") as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { row(R.string.adm_label_conditions, it.mapNotNull { c -> (c as? JsonObject)?.str("name") }.joinToString(", ")) },
        (spec.at("validations") as? JsonArray)?.let { row(R.string.adm_label_validations, "${it.size}") },
        (spec.at("mutations") as? JsonArray)?.let { row(R.string.adm_label_mutations, "${it.size}") },
      )
    val bindingKind = "${kind}Binding"
    val bindingsRead = read != null && kind !in read.unread && bindingKind !in read.unread
    val entries =
      checks.map { c ->
        Entry(c.binding.orEmpty(), detail = c.actions.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString(", ")) }, target = Ref(bindingKind, null, c.binding.orEmpty(), Admission.GROUP))
      }
    val alone = Admission.policy(AdmissionKind.entries.first { it.configKind == kind }, obj)
    return KindPage(
      headline =
        when {
          !bindingsRead -> txt(R.string.adm_policy_bindings_unread)
          checks.isEmpty() -> txt(R.string.adm_policy_unbound)
          else -> plural(R.plurals.adm_policy_bound, checks.size, checks.size)
        },
      rows = rows,
      listTitle = txt(R.string.adm_list_bindings),
      entries = entries,
      empty = txt(if (bindingsRead) R.string.adm_policy_no_binding else R.string.adm_policy_bindings_unread_list),
      lists = listOfNotNull(warnings(obj), catches(listOf(alone), read, kinds)),
    )
  }

  /** The expressions of a policy that name a field its kinds do not have, or otherwise do not check (`status.typeChecking`); null when none is told. */
  private fun warnings(obj: JsonObject): EntryList? {
    val entries = obj.list("status", "typeChecking", "expressionWarnings").map { w -> Entry(w.text("fieldRef").orEmpty().removePrefix("spec."), look = true, lines = w.text("warning")?.trim()?.let(::raw)) }
    return EntryList("type-check", txt(R.string.adm_list_type_check), entries).takeIf { entries.isNotEmpty() }
  }

  /** A binding of an admission policy: its policy, opened from its chip, how it acts and where it narrows the policy. */
  fun binding(kind: String, obj: JsonObject): KindPage {
    val spec = obj["spec"] as? JsonObject
    val policy = spec.at("policyName").str()
    val narrows = spec.at("matchResources") as? JsonObject
    val rows =
      listOfNotNull(
        (spec.at("validationActions") as? JsonArray)?.let { row(R.string.adm_label_actions, it.mapNotNull { a -> a.str() }.joinToString(", ")) },
        (spec.at("paramRef") as? JsonObject)?.let { p -> row(R.string.adm_label_param_ref, listOfNotNull(p.str("namespace"), p.str("name")).joinToString("/").ifEmpty { "selector" }) },
        narrows?.get("namespaceSelector")?.let(::selector)?.let { row(R.string.adm_label_namespaces, it) },
        narrows?.get("objectSelector")?.let(::selector)?.let { row(R.string.adm_label_object_selector, it) },
      )
    return KindPage(
      headline = policy?.let { txt(R.string.adm_binding_of, it) },
      rows = rows,
      links = listOfNotNull(policy?.let { txt(R.string.link_policy) to Ref(kind.removeSuffix("Binding"), null, it, Admission.GROUP) }),
    )
  }

  /**
   * What a check says on an object's page, under its name: its kind, for a policy the binding it
   * applies through (a policy bound twice has a row for each), and the writes it catches
   * (`CREATE, UPDATE · scale: UPDATE`).
   */
  fun what(m: AdmissionMatch): Txt = listOfNotNull(kindWord(m.check.kind), m.check.binding?.takeIf { !m.check.kind.webhook }?.let { txt(R.string.adm_bound_by, it) }, raw(opsText(m.ops))).joined(" · ")

  /** How a check stands, for its row: down and turning writes down, down and skipped, or what it does if it goes down. */
  fun how(c: AdmissionCheck, state: AdmissionState): Txt? =
    when {
      state == AdmissionState.BLOCKS && c.caEnded != null -> txt(R.string.adm_ca_blocks)
      state == AdmissionState.SKIPPED && c.caEnded != null -> txt(R.string.adm_ca_skipped)
      state == AdmissionState.BLOCKS -> txt(R.string.adm_blocks)
      state == AdmissionState.SKIPPED -> txt(R.string.adm_skipped)
      !c.kind.webhook -> c.actions.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString(", ")) }
      state == AdmissionState.UNKNOWN && c.url != null -> txt(R.string.adm_by_url)
      state == AdmissionState.UNKNOWN -> txt(R.string.adm_unknown)
      state == AdmissionState.EXTERNAL -> txt(R.string.adm_external)
      c.failClosed -> txt(R.string.adm_fails_closed)
      else -> txt(R.string.adm_fails_open)
    }

  /** Why a check only may apply, or null when it applies. */
  fun doubt(m: AdmissionMatch): Txt? =
    when {
      AdmissionDoubt.CONDITION in m.doubts -> plural(R.plurals.adm_condition, m.check.conditions.size, m.check.conditions.size)
      AdmissionDoubt.NAMESPACE_UNREAD in m.doubts -> txt(R.string.adm_namespace_unread)
      else -> null
    }

  fun kindWord(kind: AdmissionKind): Txt =
    txt(
      when (kind) {
        AdmissionKind.MUTATING_WEBHOOK -> R.string.adm_kind_mutating_webhook
        AdmissionKind.VALIDATING_WEBHOOK -> R.string.adm_kind_validating_webhook
        AdmissionKind.MUTATING_POLICY -> R.string.adm_kind_mutating_policy
        AdmissionKind.VALIDATING_POLICY -> R.string.adm_kind_validating_policy
      }
    )

  /** Operations on the object first, then each subresource with its own: `CREATE, UPDATE · scale: UPDATE`. */
  fun opsText(ops: List<AdmissionOp>): String =
    ops.groupBy { it.subresource }.entries.sortedBy { it.key.isNotEmpty() }.joinToString(" · ") { (sub, of) ->
      val words = of.map { it.operation }.distinct().joinToString(", ")
      if (sub.isEmpty()) words else "$sub: $words"
    }

  /** The page of the object a check is set in. */
  fun refOf(c: AdmissionCheck): Ref = Ref(c.kind.configKind, null, c.config, Admission.GROUP)

  private fun stateLine(c: AdmissionCheck, state: AdmissionState, backend: AdmissionBackend?): Txt? =
    when (state) {
      AdmissionState.ANSWERS -> backend?.let { txt(R.string.adm_endpoints_ready, it.ready, it.total) }?.let { listOfNotNull(it, how(c, state)).joined(" · ") }
      else -> how(c, state)
    }

  /**
   * The rules and settings of a webhook as the cluster wrote them, one line each: operations and
   * resources (`group/resource`, the core group bare), then its selectors, conditions and the
   * fields that say what a failure does.
   */
  fun rulesBlock(c: AdmissionCheck): String {
    val s = c.scopes.first()
    val rules =
      s.rules.map { r ->
        val ops = if ("*" in r.operations) "*" else r.operations.joinToString(", ")
        val resources = r.groups.flatMap { g -> r.resources.map { res -> if (g.isEmpty()) res else "$g/$res" } }.joinToString(", ")
        val scope = r.scope.takeIf { it != "*" }?.let { " ($it)" }.orEmpty()
        "$ops  $resources$scope"
      }
    return (
      rules +
        listOfNotNull(
          selector(s.namespaceSelector)?.let { "namespaceSelector: $it" },
          selector(s.objectSelector)?.let { "objectSelector: $it" },
          c.conditions.takeIf { it.isNotEmpty() }?.let { "matchConditions: ${it.joinToString(", ")}" },
          listOfNotNull("failurePolicy: ${if (c.failClosed) "Fail" else "Ignore"}", c.timeout?.let { "timeoutSeconds: $it" }, c.sideEffects?.let { "sideEffects: $it" }).joinToString(" · "),
          c.url?.let { "url: $it" },
          c.caEnded?.let { "caBundle: ended ${it.toString().take(10)}" },
        )
      ).joinToString("\n")
  }

  /** A label selector as kubectl writes it, null when it picks everything. */
  fun selector(sel: JsonElement?): String? {
    val o = sel as? JsonObject ?: return null
    if ((o["matchLabels"] as? JsonObject).isNullOrEmpty() && (o["matchExpressions"] as? JsonArray).isNullOrEmpty()) return null
    return LabelSelectors.query(o) ?: o.toString()
  }

  /** The namespaces a webhook's namespaceSelector picks, by name up to three, else a count; null when it picks every namespace or they were not read. */
  private fun namespacesPicked(c: AdmissionCheck, read: AdmissionRead?): Txt? {
    val sel = c.scopes.first().namespaceSelector
    if (selector(sel) == null) return null
    val all = read?.namespaceLabels ?: return null
    val picked = all.filter { (_, labels) -> LabelSelectors.matches(sel, labels) }.keys.sorted()
    return when {
      picked.isEmpty() -> txt(R.string.adm_namespaces_none)
      picked.size <= 3 -> raw(picked.joinToString(", "))
      else -> txt(R.string.adm_namespaces_some, picked.size, all.size)
    }
  }

  /**
   * The kinds the rules of [checks] catch, each once, opening its objects in Search (in the one
   * namespace the selector picks, when it picks one); a rule on every resource of a group, or of
   * every group, is one row. Without the catalog, the resources as written.
   */
  private fun catches(checks: List<AdmissionCheck>, read: AdmissionRead?, kinds: List<ApiKind>?): EntryList {
    val named = checks.flatMap { c -> Admission.named(c).map { it to c } }
    val catalog = kinds?.let(::ApiCatalog)
    val entries =
      named.groupBy({ it.first }, { it.second }).flatMap { (res, of) ->
        val (group, resource, sub) = res
        val ops = of.flatMap(Admission::operations).distinct().let { o -> Admission.OPERATIONS.filter { it in o } }.joinToString(", ")
        val subText = sub.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        when {
          group == "*" && resource == "*" -> listOf(Entry("*", txt(R.string.adm_every_kind)))
          resource == "*" -> listOf(Entry("$group/*", txt(R.string.adm_every_kind_of, group)))
          else -> {
            val served = kinds?.filter { (group == "*" || it.type.group == group) && it.type.plural == resource }.orEmpty()
            if (served.isEmpty()) listOf(Entry(if (group.isEmpty()) resource else "$group/$resource", raw(ops + subText)))
            else
              served.map { k ->
                val ns = onlyNamespace(of, read)
                Entry(k.kind, raw(listOf(k.fullName + (if (sub.isEmpty()) "" else "/$sub"), ops).joinToString(" · ")), search = catalog?.let { "kind:${it.token(k)} " + (ns?.let { n -> "ns:$n " }.orEmpty()) })
              }
          }
        }
      }.distinctBy { it.title + it.detail }
    return EntryList("catches", txt(R.string.adm_list_catches), entries)
  }

  /** The one namespace the checks' selectors all pick, when they pick exactly one. */
  private fun onlyNamespace(checks: List<AdmissionCheck>, read: AdmissionRead?): String? {
    val all = read?.namespaceLabels ?: return null
    val picked = all.filter { (_, labels) -> checks.all { c -> c.scopes.all { s -> selector(s.namespaceSelector) == null || LabelSelectors.matches(s.namespaceSelector, labels) } } }.keys
    return picked.singleOrNull()
  }

  private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
