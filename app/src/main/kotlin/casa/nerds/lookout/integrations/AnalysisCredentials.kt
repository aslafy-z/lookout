package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.HeaderNames
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The credentials an analysis of Argo Rollouts may hold in clear: in what its metrics send to the
 * services they ask, in the arguments those are given, by itself or by the Rollout or the
 * Experiment that starts it, and in what the status tells of a request that failed.
 */
internal object AnalysisCredentials {

  /** The headers known to hold none. */
  private val PLAIN_HEADERS = setOf("accept", "accept-encoding", "accept-language", "cache-control", "content-type", "host", "user-agent", "x-scope-orgid")

  private const val HEADERS = "headers"
  private const val ARGS = "args"

  /** An argument a metric uses, by its name: `{{args.token}}`. */
  private const val USED = """\{\{\s*args\.([\w.-]+)\s*\}\}"""
  private val ARGUMENT = Regex(USED)

  /** A credential given by arguments alone, after the scheme of a header or not: `Bearer {{args.token}}`. */
  private val BY_ARGUMENT = Regex("""(?i)(?:(?:basic|bearer|digest|token|apikey)\s+)?(?:$USED[\s:]*)+""")

  /** The user of an address, with the password. */
  private val USER = Regex("""://([^/?#@"]+)@""")

  /** A parameter of an address with its value. */
  private val PARAMETER = Regex("""[?&]([^=&#\s]+)=((?:\{\{[^}]*\}\}|[^&#\s"])+)""")

  /**
   * A name with its value in the body of a request, be it JSON, a form or XML: to its closing quote
   * when it is quoted. The value is only looked at, as a text may hold other names with theirs.
   */
  private val MEMBER = Regex("""([\w.-]+)[\\"']*\s*[:=>]\s*(?=(\\*["'])((?s:.*?))\2|["']?((?:\{\{[^}]*\}\}|[^\s"'&<,;])+))""")

  /** An address with a user or a query, in a text that tells what was asked: the arguments are filled in there. */
  private val ASKED = Regex("""(?s)://.*[?@]""")

  /** What a field of a metric holds that may be a credential, by its path. */
  private data class Held(val path: List<String>, val values: List<String>)

  /**
   * The paths of the fields of [obj] that may hold a credential. One a metric takes from an argument
   * is in that argument; one a Rollout or an Experiment passes on has only its name to tell it.
   */
  fun paths(obj: JsonObject): List<List<String>> {
    val sent =
      obj.list("spec", "metrics").flatMapIndexed { i, metric ->
        // The Job of a metric is shown as any other pod template.
        val asked = (metric.at("provider") as? JsonObject).orEmpty().filterKeys { it != "job" }
        asked.flatMap { (name, provider) -> held(provider, name, listOf("spec", "metrics", "$i", "provider", name)) }
      }
    val used = sent.flatMap { it.values }.flatMap { value -> ARGUMENT.findAll(value).map { it.groupValues[1] }.toList() }.toSet()
    val handed = listOf("strategy", "analyses").flatMap { passed(obj.at("spec", it), listOf("spec", it)) }
    return typed(sent) + arguments(obj.at("spec", ARGS), used, listOf("spec", ARGS)) + handed + told(obj.at("status"), listOf("status"))
  }

  /** The texts of the status under [value], at [path], that name an address with what it was asked: the error of a request that failed. */
  private fun told(value: JsonElement?, path: List<String>): List<List<String>> =
    when (value) {
      is JsonArray -> value.flatMapIndexed { i, inner -> told(inner, path + "$i") }
      is JsonObject -> value.flatMap { (key, inner) -> told(inner, path + key) }
      is JsonPrimitive -> if (value.isString && ASKED.containsMatchIn(value.content)) listOf(path) else emptyList()
      null -> emptyList()
    }

  /** The paths of [fields] whose credential is typed in them, not taken from an argument. */
  private fun typed(fields: List<Held>): List<List<String>> = fields.filter { field -> field.values.any { !BY_ARGUMENT.matches(it) } }.map { it.path }

  /** The values of the arguments [given], at [path], that are [used] for a credential or named as one. */
  private fun arguments(given: JsonElement?, used: Set<String>, path: List<String>): List<List<String>> =
    given.list().mapIndexedNotNull { i, argument ->
      val name = argument.text("name").orEmpty()
      (path + "$i" + "value").takeIf { !argument.text("value").isNullOrEmpty() && (name in used || HeaderNames.mayLetIn(name)) }
    }

  /** The credentials under [value], at [path], in the arguments of the analyses it starts and in the settings of its plugins. */
  private fun passed(value: JsonElement?, path: List<String>): List<List<String>> =
    when (value) {
      is JsonArray -> value.flatMapIndexed { i, inner -> passed(inner, path + "$i") }
      is JsonObject ->
        value.flatMap { (key, inner) ->
          when (key) {
            ARGS -> arguments(inner, emptySet(), path + key)
            "plugin",
            "plugins" -> typed(held(inner, key, path + key))
            else -> passed(inner, path + key)
          }
        }
      else -> emptyList()
    }

  /** The fields under [value], the field [name] at [path]; one that ends in `Ref` says where a credential is. */
  private fun held(value: JsonElement, name: String, path: List<String>): List<Held> =
    when (value) {
      is JsonArray -> value.flatMapIndexed { i, inner -> held(inner, name, path + "$i") }
      is JsonObject -> if (name == HEADERS) headers(value, path) else value.filterKeys { !it.endsWith("Ref") }.flatMap { (key, inner) -> held(inner, key, path + key) }
      is JsonPrimitive -> listOf(Held(path, if (value.isString) secrets(name, value.content) else emptyList())).filter { it.values.isNotEmpty() }
    }

  /** The headers of [value]: one with its name beside it, or each under its name. */
  private fun headers(value: JsonObject, path: List<String>): List<Held> {
    val one = (value.text("key") ?: value.text("name"))?.takeIf { "value" in value }
    val named = if (one != null) listOf(Triple(one, "value", value.text("value"))) else value.map { (key, inner) -> Triple(key, key, inner.text()) }
    return named.filter { (name, _, said) -> !said.isNullOrEmpty() && name.lowercase() !in PLAIN_HEADERS }.map { (_, key, said) -> Held(path + key, listOf(said.orEmpty())) }
  }

  /** What of [text], the value of the field [name], may be a credential: all of it by its name, else the user of an address and what a name in it tells. */
  private fun secrets(name: String, text: String): List<String> =
    if (HeaderNames.mayLetIn(name) && !name.endsWith("url", ignoreCase = true)) listOf(text).filter { it.isNotEmpty() }
    else {
      val named = if (name == "body") MEMBER.findAll(text).map { it.groupValues[1] to it.groupValues[3].ifEmpty { it.groupValues[4] } } else PARAMETER.findAll(text).map { it.groupValues[1] to it.groupValues[2] }
      USER.findAll(text).map { it.groupValues[1] }.toList() + named.filter { (key, value) -> value.isNotEmpty() && HeaderNames.mayLetIn(key) }.map { it.second }
    }
}
