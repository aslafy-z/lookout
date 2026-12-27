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
 * Its page hides the same ones ([ContainerStart.hides], [HeaderNames]). So are the word of a command
 * after a flag that asks for one ([CommandLines.asked]), those of the values
 * of a chart held as fields ([ChartValues]), and, in an object of a kind Lookout does not know, any
 * field told by the same names: there is no page, and no list of its credentials, to say which they are.
 */
internal object NamedCredentials {

  /** Their paths in [obj], a whole object, as [InlineCredentials.paths] gives them. */
  fun of(obj: JsonObject): List<List<String>> =
    paths(obj) + if (isUnknown(obj)) ChartValues.paths(JsonObject(obj - NOT_OWN), emptyList()).filterNot { isCount(it.last(), InlineCredentials.at(obj, it)) } else emptyList()

  /** Whether [obj] is a whole object, of a kind Lookout has no designed code for. */
  fun isUnknown(obj: JsonObject): Boolean {
    val version = obj.text("apiVersion") ?: return false
    val kind = obj.text("kind") ?: return false
    return !isKnown(version.substringBefore('/', ""), kind)
  }

  /** Whether [text], a YAML being typed that may not parse yet, is of such a kind, or of none so far. */
  fun mayBeUnknown(text: String): Boolean {
    val groups = API_VERSION.findAll(text).map { it.groupValues[1].substringBefore('/', "") }.toSet()
    val kinds = KIND.findAll(text).map { it.groupValues[1] }.toSet()
    return kinds.isEmpty() || kinds.any { kind -> groups.none { isKnown(it, kind) } }
  }

  /** The schema of a CustomResourceDefinition has fields of any name, and none of their values. What an event says is a message ([SaidCommands]). */
  private fun isKnown(group: String, kind: String): Boolean =
    KnownVersions.of(group, kind) != null || ResourceTypes.forKind(kind)?.group == group || group == Deletes.CRD_GROUP || kind == "Event" && group in EVENT_GROUPS

  /** Whether [value] is how many passed: `pass: 3`, in the summary of a report. */
  private fun isCount(name: String, value: JsonElement?): Boolean = name.equals("pass", ignoreCase = true) && value is JsonPrimitive && !value.isString

  /** Their paths in [value], as [InlineCredentials.paths] gives them, [path] being that of [value]. */
  fun paths(value: JsonElement?, path: List<String> = emptyList()): List<List<String>> =
    when (value) {
      is JsonObject ->
        CommandLines.asked(value, path) + value.flatMap { (key, inner) -> (if (ChartValues.areFields(key, inner)) ChartValues.paths(inner, path + key) else emptyList()) + paths(inner, path + key) }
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
    val read = if (HOLDS.any { it in body }) runCatching { Json.parseToJsonElement(body) }.getOrNull() else null
    val masked = read?.let { ChartValues.masked((if (it is JsonObject) of(it) else paths(it)).fold(it) { held, path -> InlineCredentials.changed(held, path, JsonPrimitive(JsonPatch.MASK)) }, JsonPatch.MASK) }
    // Its own layout, a line for each operation of a patch, where there is nothing to hide.
    return Logins.hidden(if (masked == null || masked == read) body else masked.toString())
  }

  private fun holds(item: JsonElement, asked: Boolean): Boolean {
    val name = item.text("name") ?: return false
    val value = item.text("value").orEmpty()
    return if (asked) value.isNotEmpty() && HeaderNames.mayLetIn(name) else ContainerStart.hides(name, value)
  }

  /** What a request that may have one has: an item with a `value`, the values of a chart, what a container runs, or an object whole. */
  private val HOLDS = listOf("\"value", "\"set\"", "\"substitute\"", "\"extraArgs\"", "\"command\"", "\"args\"", "\"apiVersion\"")

  /** The fields every object has, whose names are not its kind's. */
  private val NOT_OWN = setOf("apiVersion", "kind", "metadata")

  /** The kind of an object and its version in a text, not those of what a field names in a block. */
  private val API_VERSION = Regex("""(?m)(?:^|[\{,]\s*)["']?apiVersion["']?\s*:\s*["']?([\w./-]+)""")
  private val KIND = Regex("""(?m)(?:^|[\{,]\s*)["']?kind["']?\s*:\s*["']?(\w+)""")

  /** The names of the lists, or of what holds them, that say what a request has: its headers and its query parameters. */
  private val ASKED = Regex("header|queryParam", RegexOption.IGNORE_CASE)

  /** What may stand between the two in an item of a list: comments, and a few plain fields such as `type: Exact`. */
  private const val BETWEEN = """(?:#[^\n]*\n\s*|["']?\w+["']?\s*:[^\n,\{\}\[\]]*[\n,]\s*){0,4}?"""
  private val VALUE_AFTER = Regex("""\bname["']?\s*:\s*["']?([\w.-]+)["']?\s*,?\s*$BETWEEN["']?value["']?\s*:\s*["']?([^\s"',}]+)""")
  private val VALUE_BEFORE = Regex("""\bvalue["']?\s*:\s*["']?([^\s"',}]+)[^\n\}]*?[\n,]\s*$BETWEEN["']?name["']?\s*:\s*["']?([\w.-]+)""")

  /** The groups of the API that serve events. */
  private val EVENT_GROUPS = setOf("", "events.k8s.io")
}
