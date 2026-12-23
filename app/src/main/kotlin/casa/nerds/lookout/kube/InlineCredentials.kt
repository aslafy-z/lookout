package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The fields of the kinds Lookout knows that may hold a credential in clear, typed into the
 * object rather than kept in a Secret it names, as the module of each integration tells them
 * ([IntegrationModules.credentials]), whether it is found or turned off or not. The copy of the
 * object `kubectl apply` keeps in an annotation holds them too.
 * A Secret is not one of them: its values are hidden as a whole ([YamlView]).
 */
object InlineCredentials {

  /** The paths, as keys from the object's root, of the fields of [obj] that may hold a credential; empty for most kinds. */
  fun paths(obj: JsonObject): List<List<String>> {
    val group = (obj["apiVersion"] as? JsonPrimitive)?.contentOrNull.orEmpty().substringBefore('/', "")
    val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    return IntegrationModules.credentials(group, kind, obj)
  }

  /** Whether [obj] is of a kind whose fields may hold a credential in clear. */
  fun holds(obj: JsonObject): Boolean = paths(obj).isNotEmpty()

  /** Whether [text], a YAML being typed that may not parse yet, names a kind that may hold a credential, a Secret included, at any depth. */
  fun named(text: String): Boolean = NAMED.containsMatchIn(text)

  /** The paths of the credentials [obj] sets. */
  fun held(obj: JsonObject): List<List<String>> = paths(obj).filter { path -> at(obj, path).let { it is JsonPrimitive && it != JsonNull } }

  /** [obj] without the credentials it sets ([held]). */
  fun without(obj: JsonObject): JsonObject = held(obj).fold(obj) { o, path -> removed(o, path) }

  /** Whether the field `spec.<field>` of [obj] may hold a credential. */
  fun isSpecField(obj: JsonObject, field: String): Boolean = listOf("spec", field) in paths(obj)

  /** The paths of [obj]'s credentials as a JSON Patch writes them, the last-applied annotation included. */
  fun pointers(obj: JsonObject): Set<String> =
    if (!holds(obj)) emptySet() else (paths(obj) + listOf(APPLIED)).mapTo(mutableSetOf()) { path -> path.joinToString("/") { it.replace("~", "~0").replace("/", "~1") } }

  /** [obj] with each credential that is set replaced by what [word] gives for it, the last-applied annotation included. */
  fun replaced(obj: JsonObject, word: (path: List<String>, value: JsonElement) -> JsonElement): JsonObject =
    (paths(obj) + listOf(APPLIED)).fold(obj) { o, path -> at(o, path)?.takeIf { it is JsonPrimitive && it != JsonNull }?.let { with(o, path, word(path, it)) } ?: o }

  /** What [obj] holds at [path]; null when it holds nothing there. */
  fun at(obj: JsonObject, path: List<String>): JsonElement? {
    var current: JsonElement = obj
    for (key in path) current = (current as? JsonObject)?.get(key) ?: return null
    return current
  }

  private fun removed(obj: JsonObject, path: List<String>): JsonObject {
    val key = path.first()
    if (path.size == 1) return JsonObject(obj - key)
    val inner = obj[key] as? JsonObject ?: return obj
    return JsonObject(obj + (key to removed(inner, path.drop(1))))
  }

  /** [obj] with [value] at [path], whose objects exist already. */
  private fun with(obj: JsonObject, path: List<String>, value: JsonElement): JsonObject {
    val key = path.first()
    if (path.size == 1) return JsonObject(obj + (key to value))
    val inner = obj[key] as? JsonObject ?: return obj
    return JsonObject(obj + (key to with(inner, path.drop(1), value)))
  }

  private val NAMED by lazy { Regex("""\bkind["']?\s*:\s*["']?(${(IntegrationModules.sensitive + "Secret").joinToString("|")})\b""") }

  private val APPLIED = listOf("metadata", "annotations", YamlView.LAST_APPLIED)
}
