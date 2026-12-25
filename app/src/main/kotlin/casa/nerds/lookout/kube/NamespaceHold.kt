package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * What keeps a namespace asked to go, read from the conditions its controller writes: how many objects are [left] in it by
 * resource (`configmaps`, `widgets.example.com`), the [finalizers] that hold some of them, the APIs that do not answer
 * ([silent], `metrics.k8s.io/v1beta1`), without which its deletion does not end, and what else they [said], in their own words.
 */
@Serializable
data class NamespaceHold(val left: Map<String, Int> = emptyMap(), val finalizers: List<String> = emptyList(), val silent: List<String> = emptyList(), val said: List<String> = emptyList()) {

  /** Why it does not end, but for what is [left] in it; null when no condition says. */
  val why: Txt?
    get() =
      (listOfNotNull(
          finalizers.takeIf { it.isNotEmpty() }?.let { plural(R.plurals.ns_held_by, it.size, it.joinToString()) },
          silent.takeIf { it.isNotEmpty() }?.let { plural(R.plurals.ns_waits_for_api, it.size, it.joinToString()) },
        ) + said.map(::raw))
        .takeIf { it.isNotEmpty() }
        ?.joined("\n")

  /** The kinds the most of what is [left] is of, for a line; null when none is told. */
  val remains: Txt?
    get() =
      left.entries
        .sortedByDescending { it.value }
        .takeIf { it.isNotEmpty() }
        ?.let { all -> txt(R.string.ns_left, all.take(NAMED).joinToString { (resource, n) -> "$n ${kindOf(resource) ?: resource}" } + if (all.size > NAMED) ", +${all.size - NAMED}" else "") }

  /** The APIServices of the [silent] APIs. */
  val apis: List<Ref>
    get() = silent.map { Ref(ApiServices.KIND, null, "${it.substringAfter('/')}.${it.substringBefore('/')}", ApiServices.GROUP) }

  /** What is [left] in [namespace], the most first, with how many of each kind have a problem ([failing]). */
  fun held(namespace: String, failing: Map<String, Int>): List<HeldKind> =
    left.entries
      .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
      .map { (resource, n) ->
        val known = builtIn(resource)
        val kind = known ?: kindOf(resource) ?: resource
        HeldKind(kind, n, failing[kind] ?: 0, "ns:$namespace kind:${known?.let(Search::short) ?: resource} ")
      }

  companion object {
    /** How many kinds a line names. */
    private const val NAMED = 3
    private const val LEFT = "Some resources are remaining: "
    private const val HELD = "Some content in the namespace has finalizers remaining: "
    private const val APIS = "server APIs: "
    private const val FAILED = " remaining: "
    private const val STILL_THERE = "unexpected items still remain in namespace"

    /** What the conditions of [ns] say; a sentence of another form is kept as it is. */
    fun of(ns: JsonObject): NamespaceHold {
      val told = ns.list("status", "conditions").filter { it.text("status") == "True" }.associate { it.text("type") to it.text("message").orEmpty() }
      val said = ArrayList<String>()
      val left = told["NamespaceContentRemaining"]?.ifEmpty { null }?.let { m -> counts(m, LEFT, " has ").also { if (it == null) said += m } }.orEmpty()
      val finalizers = told["NamespaceFinalizersRemaining"]?.ifEmpty { null }?.let { m -> counts(m, HELD, " in ").also { if (it == null) said += m } }.orEmpty()
      told["NamespaceDeletionContentFailure"]?.ifEmpty { null }?.let { m -> if (left.isEmpty() || !onlyLeftovers(m)) said += m.substringAfter(FAILED) }
      val silent = told["NamespaceDeletionDiscoveryFailure"]?.ifEmpty { null }?.let { m -> apis(m).also { if (it.isEmpty()) said += m } }.orEmpty()
      return NamespaceHold(left, finalizers.keys.toList(), silent, said)
    }

    /** The names and figures of [message], "[prefix]a[between]1 resource instances, b[between]2 resource instances"; null when it is of another form. */
    private fun counts(message: String, prefix: String, between: String): Map<String, Int>? {
      if (!message.startsWith(prefix)) return null
      return message.removePrefix(prefix).split(", ").associate { part ->
        val name = part.substringBefore(between, "").removeSuffix(".").ifEmpty { null } ?: return null
        name to (part.substringAfter(between).substringBefore(' ').toIntOrNull() ?: return null)
      }
    }

    /** Whether each failure of [message] ("Failed to delete all resource types, 2 remaining: ...") is that objects are still there, which their count says. */
    private fun onlyLeftovers(message: String): Boolean = message.substringBefore(FAILED).substringAfterLast(' ').toIntOrNull() == message.split(STILL_THERE).size - 1

    /** The APIs that [message] names as failing, `group/version: why` each. */
    private fun apis(message: String): List<String> =
      message
        .substringAfter(APIS, "")
        .split(", ")
        .map { it.substringBefore(": ") }
        .filter { api -> ' ' !in api && api.substringBefore('/').isNotEmpty() && api.substringAfter('/', "").let { it.startsWith("v") && it.getOrNull(1)?.isDigit() == true } }
        .distinct()

    private fun builtIn(resource: String): String? = ResourceTypes.forWord(resource.substringBefore('.'))?.takeIf { it.group == resource.substringAfter('.', "") }?.kind

    /** The kind Lookout knows [resource] as. */
    private fun kindOf(resource: String): String? =
      builtIn(resource) ?: ResourceTypes.integrationSearchable.firstOrNull { it.plural == resource.substringBefore('.') && it.group == resource.substringAfter('.', "") }?.kind
  }
}
