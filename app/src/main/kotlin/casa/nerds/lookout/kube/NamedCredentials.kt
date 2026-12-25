package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Logins
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The credentials an object of any kind holds in an item of a list that has a `name` and a `value`,
 * told by the name: a variable of a container, a parameter of a chart, a header a route asks for.
 * Its page hides the same ones ([ContainerStart.hides], [HeaderNames]). So are those of the values
 * of a chart held as fields ([ChartValues]).
 */
internal object NamedCredentials {

  /** Their paths in [value], as [InlineCredentials.paths] gives them, [path] being that of [value]. */
  fun paths(value: JsonElement?, path: List<String> = emptyList()): List<List<String>> =
    when (value) {
      is JsonObject -> value.flatMap { (key, inner) -> (if (ChartValues.areFields(key, inner)) ChartValues.paths(inner, path + key) else emptyList()) + paths(inner, path + key) }
      is JsonArray -> {
        val asked = path.takeLast(2).any { ASKED.containsMatchIn(it) }
        value.flatMapIndexed { i, item -> (if (holds(item, asked)) listOf(path + "$i" + "value") else emptyList()) + paths(item, path + "$i") }
      }
      else -> emptyList()
    }

  /** Whether [text], a YAML being typed that may not parse yet, has a credential beside its name, in either order. */
  fun isIn(text: String): Boolean {
    val asked = ASKED.containsMatchIn(text)
    fun shows(name: String, value: String) = !InlineCredentials.isWord(value) && (ContainerStart.hides(name, value) || asked && HeaderNames.mayLetIn(name))
    return VALUE_AFTER.findAll(text).any { shows(it.groupValues[1], it.groupValues[2]) } || VALUE_BEFORE.findAll(text).any { shows(it.groupValues[2], it.groupValues[1]) }
  }

  /** [body], a request as JSON, with [JsonPatch.MASK] in place of its credentials, and without the logins of its addresses. */
  fun hidden(body: String): String {
    val read = if ("\"value" in body || "\"set\"" in body) runCatching { Json.parseToJsonElement(body) }.getOrNull() else null
    val masked = read?.let { ChartValues.masked(paths(it).fold(it) { held, path -> InlineCredentials.changed(held, path, JsonPrimitive(JsonPatch.MASK)) }, JsonPatch.MASK) }
    // Its own layout, a line for each operation of a patch, where there is nothing to hide.
    return Logins.hidden(if (masked == null || masked == read) body else masked.toString())
  }

  private fun holds(item: JsonElement, asked: Boolean): Boolean {
    val name = item.text("name") ?: return false
    val value = item.text("value").orEmpty()
    return if (asked) value.isNotEmpty() && HeaderNames.mayLetIn(name) else ContainerStart.hides(name, value)
  }

  /** The names of the lists, or of what holds them, that say what a request has: its headers and its query parameters. */
  private val ASKED = Regex("header|queryParam", RegexOption.IGNORE_CASE)

  /** What may stand between the two in an item of a list: comments, and a few plain fields such as `type: Exact`. */
  private const val BETWEEN = """(?:#[^\n]*\n\s*|["']?\w+["']?\s*:[^\n,\{\}\[\]]*[\n,]\s*){0,4}?"""
  private val VALUE_AFTER = Regex("""\bname["']?\s*:\s*["']?([\w.-]+)["']?\s*,?\s*$BETWEEN["']?value["']?\s*:\s*["']?([^\s"',}]+)""")
  private val VALUE_BEFORE = Regex("""\bvalue["']?\s*:\s*["']?([^\s"',}]+)[^\n\}]*?[\n,]\s*$BETWEEN["']?name["']?\s*:\s*["']?([\w.-]+)""")
}
