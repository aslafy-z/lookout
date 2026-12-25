package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import kotlinx.serialization.json.JsonElement

/** What a rule of a Gateway API route takes, and what becomes of the requests on the way to its backends. */
internal object RouteRules {
  private const val EXACT = "Exact"
  private const val EXPRESSION = "RegularExpression"

  /**
   * What [rule] of a route of [kind] matches, as the title of its rows: the method, path, headers
   * and query of an HTTPRoute ("/" for any), the service, method and headers of a GRPCRoute ("*"
   * for any), each match apart. A path stands for all that is under it, unless it says otherwise.
   * Null for the routes that match nothing but their listener (TLS, TCP, UDP): their rows are
   * titled by their backend.
   */
  fun match(kind: String, rule: JsonElement): String? =
    when (kind) {
      "HTTPRoute" ->
        rule.list("matches").joinToString(", ") { m -> (listOfNotNull(m.text("method"), path(m)) + headers(m) + m.list("queryParams").mapNotNull(::condition).map { "?$it" }).joinToString(" ") }.ifEmpty { "/" }
      "GRPCRoute" ->
        rule.list("matches").joinToString(", ") { m ->
          val service = m.text("method", "service")
          val name = m.text("method", "method")
          (listOf(if (service == null && name == null) "*" else "${service ?: "*"}/${name ?: "*"}") + headers(m)).joinToString(" ")
        }.ifEmpty { "*" }
      else -> null
    }

  private fun path(match: JsonElement): String? {
    val value = match.text("path", "value") ?: return null
    return when (match.text("path", "type")) {
      EXACT -> "$value (exact)"
      EXPRESSION -> "$value (regex)"
      else -> value
    }
  }

  private fun headers(match: JsonElement): List<String> = match.list("headers").mapNotNull(::condition)

  private fun condition(field: JsonElement): String? = field.text("name")?.let { asked(it, field.text("type"), field.text("value").orEmpty()) }

  /** A header or a query parameter a request must have: `name=value`, `name~value` for an expression, `name=…` where the value may be what lets the request in. */
  fun asked(name: String, type: String?, value: String): String = name + (if (type == EXPRESSION) "~" else "=") + (if (CREDENTIAL.containsMatchIn(name)) "…" else value)

  /** The names a shared secret goes by in a header or a query. */
  private val CREDENTIAL = Regex("token|secret|passw|pwd|auth|cred|signature|verify|cookie|session|apikey|(^|[-_.])(key|sig|pass)$", RegexOption.IGNORE_CASE)

  /**
   * What a gateway does with the requests of [rule] besides handing them to its backends: the path
   * or host it changes, where it sends a copy, who lets them in, a filter of its own, how long it
   * waits and how often it tries again. Null when the rule asks for none.
   */
  fun does(rule: JsonElement): Txt? = (rule.list("filters").mapNotNull(::done) + timeouts(rule) + listOfNotNull(retries(rule))).takeIf { it.isNotEmpty() }?.joined(" · ")

  private fun done(filter: JsonElement): Txt? =
    when (filter.text("type")) {
      "URLRewrite" -> listOfNotNull(filter.text("urlRewrite", "hostname"), newPath(filter.at("urlRewrite"))).takeIf { it.isNotEmpty() }?.let { txt(R.string.gw_rule_rewrite, it.joinToString("")) }
      "RequestMirror" -> filter.at("requestMirror", "backendRef")?.let { txt(R.string.gw_rule_mirror, place(it)) }
      "ExternalAuth" -> filter.at("externalAuth", "backendRef")?.let { txt(R.string.gw_rule_auth, place(it)) }
      "ExtensionRef" -> txt(R.string.gw_rule_filter, extension(filter))
      else -> null
    }

  /** The Service [ref] names, with its port. */
  private fun place(ref: JsonElement): String = ref.text("name").orEmpty() + ref.text("port")?.let { ":$it" }.orEmpty()

  /** The path a redirect or a rewrite gives a request; "…" stands for the rest of its own. */
  fun newPath(change: JsonElement?): String? = change.text("path", "replaceFullPath") ?: change.text("path", "replacePrefixMatch")?.let { "$it…" }

  /** The object of the gateway's own that [filter] names. */
  fun extension(filter: JsonElement): String = "${filter.text("extensionRef", "kind").orEmpty()}/${filter.text("extensionRef", "name").orEmpty()}"

  /** How long the gateway waits for the whole request, then for each try of a backend; a zero is no limit. */
  private fun timeouts(rule: JsonElement): List<Txt> {
    fun told(field: String, say: (String) -> Txt): Txt? = rule.text("timeouts", field)?.let { if (goDuration(it) == Duration.ZERO) null else say(durationSaid(it)) }
    val whole = rule.text("timeouts", "request")
    return listOfNotNull(
      if (goDuration(whole) == Duration.ZERO) txt(R.string.gw_rule_no_timeout) else told("request") { txt(R.string.gw_rule_timeout, it) },
      told("backendRequest") { txt(R.string.gw_rule_try, it) },
    )
  }

  private fun retries(rule: JsonElement): Txt? {
    val retry = rule.at("retry") ?: return null
    val codes = retry.list("codes").mapNotNull { it.text() }
    val times = retry.text("attempts")?.toIntOrNull()?.let { plural(R.plurals.gw_rule_retries, it, it) } ?: txt(R.string.gw_rule_retries_any).takeIf { codes.isNotEmpty() } ?: return null
    return if (codes.isEmpty()) times else txt(R.string.gw_rule_retries_on, times, codes.joinToString())
  }
}
