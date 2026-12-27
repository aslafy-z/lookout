package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.text.Logins
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The fields of the kinds Lookout knows that may hold a credential in clear, typed into the
 * object rather than kept in a Secret it names, as the module of each integration tells them
 * ([IntegrationModules.credentials]), whether it is found or turned off or not. The status of
 * those kinds may repeat one, in the address of a request that failed. In any kind, the values
 * whose name says that they are one ([NamedCredentials]), at any depth in a kind it does not know. The copy of the object
 * `kubectl apply` keeps in an annotation holds them too. Those within a longer text, the values of
 * a chart ([ChartValues]), a command ([CommandLines]) or an address ([LoginWords]), have a word of their own.
 * A Secret is not one of them: its values are hidden as a whole ([YamlView]).
 */
object InlineCredentials {

  /** The paths, as keys from the object's root and the index of an item in a list, of the fields of [obj] that may hold a credential; empty for most kinds. */
  fun paths(obj: JsonObject): List<List<String>> {
    val group = obj.text("apiVersion").orEmpty().substringBefore('/', "")
    val kind = obj.text("kind").orEmpty()
    val told = if (kind in IntegrationModules.sensitive) SaidAddresses.paths(obj.at("status"), listOf("status")) else emptyList()
    return (IntegrationModules.credentials(group, kind, obj) + told + NamedCredentials.of(obj)).distinct()
  }

  /** Whether a field of [obj] may hold a credential in clear, or one of the copy of it `kubectl apply` keeps, which may be of an earlier time. */
  fun holds(obj: JsonObject): Boolean = holdsOwn(obj) || copyHolds(obj)

  private fun holdsOwn(obj: JsonObject): Boolean = paths(obj).isNotEmpty() || ChartValues.textPaths(obj).isNotEmpty()

  /** A copy that cannot be read counts as one that does, for a kind known to hold some. */
  private fun copyHolds(obj: JsonObject): Boolean {
    val copy = (at(obj, APPLIED) as? JsonPrimitive)?.contentOrNull ?: return false
    val read = runCatching { Json.parseToJsonElement(copy) as? JsonObject }.getOrNull() ?: return obj.text("kind") in IntegrationModules.sensitive
    return holdsOwn(read)
  }

  /** Whether [text], a YAML being typed that may not parse yet, names a kind that may hold a credential, a Secret included, at any depth. */
  fun named(text: String): Boolean = NAMED.containsMatchIn(text)

  /** Whether [text], a YAML being typed, may show a credential: by the kind it names, by the name of a value, or in the login of an address. */
  fun mayShow(text: String): Boolean = named(text) || Logins.isIn(text) || NamedCredentials.isIn(text) || CommandLines.isIn(text) || ChartValues.mayShow(text)

  /** The paths of the credentials [obj] sets. */
  fun held(obj: JsonObject): List<List<String>> = paths(obj).filter { path -> at(obj, path).let { it is JsonPrimitive && it != JsonNull } }

  /** [obj] without the credentials it sets ([held]), but those of a name ([NamedCredentials]): the API server takes a variable without its value as an empty one. */
  fun without(obj: JsonObject): JsonObject = (held(obj) - NamedCredentials.of(obj).toSet()).fold(obj) { o, path -> changed(o, path, null) as JsonObject }

  /** Whether the field `spec.<field>` of [obj] may hold a credential, or holds a text with one: the values of a chart, or an address with a login. */
  fun isSpecField(obj: JsonObject, field: String): Boolean = listOf("spec", field) in paths(obj) + ChartValues.textPaths(obj) || obj.text("spec", field)?.let(Logins::isIn) == true

  /** The paths of what a copy of [obj] leaves to be set: the credentials it sets, and its texts that hold one or the login of an address. */
  fun unset(obj: JsonObject): List<List<String>> = YamlEdit.clean(obj).let { held(it) + ChartValues.textPaths(it) + LoginWords.paths(it) }.distinct().filter { it != APPLIED }

  /** The paths of [obj]'s credentials as a JSON Patch writes them, the last-applied annotation included. */
  fun pointers(obj: JsonObject): Set<String> =
    if (!holds(obj)) emptySet() else (paths(obj) + ChartValues.textPaths(obj) + listOf(APPLIED)).mapTo(mutableSetOf()) { path -> path.joinToString("/") { it.replace("~", "~0").replace("/", "~1") } }

  /** [obj] with each credential that is set replaced by what [word] gives for it, the last-applied annotation included. */
  fun replaced(obj: JsonObject, word: (path: List<String>, value: JsonElement) -> JsonElement): JsonObject =
    (paths(obj) + listOf(APPLIED)).fold(obj) { o, path -> at(o, path)?.takeIf { it is JsonPrimitive && it != JsonNull }?.let { changed(o, path, word(path, it)) as JsonObject } ?: o }

  /** What [obj] holds at [path]; null when it holds nothing there. */
  fun at(obj: JsonObject, path: List<String>): JsonElement? {
    var current: JsonElement = obj
    for (key in path) current = inside(current, key) ?: return null
    return current
  }

  /** [path] as a person reads it: `spec.triggers[0].metadata.password`. */
  fun text(path: List<String>): String = path.joinToString(".").replace(INDEX, "[$1]")

  /**
   * The word that stands for [value], at [path] of a text, when [obj] holds it: [YamlView.HIDDEN],
   * with the place of its item when it is in a list (`item 1.2` for the second item of a list in
   * the first of another), so [meant] finds it again once items were moved, added or removed. Null
   * when [obj] holds no such value there, nor in another item.
   */
  fun word(obj: JsonObject, path: List<String>, value: JsonElement): String? {
    if (place(obj, path).isEmpty()) return YamlView.HIDDEN.takeIf { at(obj, path) == value }
    val holder = alike(obj, path).sortedBy { it != path }.firstOrNull { at(obj, it) == value } ?: return null
    return "<hidden, item ${place(obj, holder)}>"
  }

  /**
   * What the word [value] stands for at [path] of a text written from [obj], sent to change [now];
   * null when it is no such word, or for a value [now] does not hold. The place of an item is the
   * one it had in [obj]: in a newer object another may have taken it. In a list the word has to
   * name its item, as the one at [path] may have come from another place.
   */
  fun meant(obj: JsonObject, now: JsonObject, path: List<String>, value: JsonElement): JsonElement? {
    val said = WORD.matchEntire((value as? JsonPrimitive)?.contentOrNull.orEmpty())?.groupValues?.get(1) ?: return null
    if (said.isEmpty()) return if ((path == APPLIED || path in paths(obj)) && place(obj, path).isEmpty() && place(now, path).isEmpty()) at(now, path) else null
    return alike(obj, path).firstOrNull { place(obj, it) == said }?.let { at(obj, it) }?.takeIf { word(now, path, it) != null }
  }

  /** Whether [text] is a word a text shown here has in place of a credential, or the start of one: YAML ends a value at its comma within braces. */
  fun isWord(text: String): Boolean = ANY_WORD.matches(text.trim())

  /**
   * The path of the first field of [obj] left with the word for a credential, or with a text
   * that has one ([ChartValues], [LoginWords]): copied from another text, or put under another
   * key or name. Not where [before] holds that word itself.
   */
  fun onlyWord(obj: JsonObject, before: JsonObject? = null): List<String>? =
    words(obj, emptyList(), ChartValues.textsOf(obj)).firstOrNull { it != APPLIED && (before == null || at(before, it) != at(obj, it)) }

  private fun words(value: JsonElement, path: List<String>, reads: (List<String>) -> Boolean): List<List<String>> =
    when (value) {
      is JsonObject -> value.flatMap { (key, inner) -> words(inner, path + key, reads) }
      is JsonArray -> value.flatMapIndexed { i, inner -> words(inner, path + "$i", reads) }
      is JsonPrimitive -> value.contentOrNull.orEmpty().let { if (isWord(it) || LoginWords.isIn(it) || reads(path) && ChartValues.hasWord(it)) listOf(path) else emptyList() }
    }

  /** The place, from 1, of [path] in each list of [obj] it goes through, `1.2`; empty when it goes through none. */
  private fun place(obj: JsonObject, path: List<String>): String =
    path.indices.filter { at(obj, path.take(it)) is JsonArray }.mapNotNull { path[it].toIntOrNull()?.plus(1) }.joinToString(".")

  /** The paths of [obj]'s credentials that are the same field as [path], in any item of the lists they go through. */
  private fun alike(obj: JsonObject, path: List<String>): List<List<String>> =
    paths(obj).filter { held -> held.size == path.size && held.indices.all { held[it] == path[it] || at(obj, held.take(it)) is JsonArray } }

  private fun inside(value: JsonElement, key: String): JsonElement? =
    when (value) {
      is JsonObject -> value[key]
      is JsonArray -> key.toIntOrNull()?.let { value.getOrNull(it) }
      else -> null
    }

  /** [value] with [to] in the field at [path], or without that field when it is null; unchanged where the path does not lead. */
  fun changed(value: JsonElement, path: List<String>, to: JsonElement?): JsonElement {
    val key = path.first()
    val new = if (path.size == 1) to else changed(inside(value, key) ?: return value, path.drop(1), to)
    return when (value) {
      is JsonObject -> JsonObject(if (new == null) value - key else value + (key to new))
      is JsonArray -> JsonArray(value.mapIndexed { i, item -> if ("$i" == key && new != null) new else item })
      else -> value
    }
  }

  private val NAMED by lazy { Regex("""\bkind["']?\s*:\s*["']?(${(IntegrationModules.sensitive + "Secret").joinToString("|")})\b""") }

  /** The word an editor writes for a credential, and the place of the item that holds it. */
  private val WORD = Regex("<hidden(?:, item ([\\d.]+))?>")
  private val ANY_WORD = Regex("<hidden(?:, [\\w. ]*)?>?")

  /** The index of an item within a path. */
  private val INDEX = Regex("\\.(\\d+)(?=\\.|$)")

  private val APPLIED = listOf("metadata", "annotations", YamlView.LAST_APPLIED)
}
