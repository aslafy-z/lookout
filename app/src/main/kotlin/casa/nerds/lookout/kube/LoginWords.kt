package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Login
import casa.nerds.lookout.text.Logins
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The logins of the addresses an object of any kind holds ([Logins]), in a text made of it: a word
 * stands for each, so the rest is read and changed as it is, and the editor puts the login back
 * for the host it is for. A field that is a credential as a whole is [InlineCredentials]'s.
 */
internal object LoginWords {

  /** The logins [obj] holds, each once, in the order of its fields. */
  fun of(obj: JsonObject): List<String> = held(obj).map { it.value }.distinct()

  private fun held(obj: JsonObject): Set<Login> = texts(obj, emptyList()).flatMapTo(LinkedHashSet()) { (_, text) -> Logins.all(text) }

  /** The paths, as [InlineCredentials.paths] gives them, of the texts of [obj] that hold a login. */
  fun paths(obj: JsonObject): List<List<String>> = texts(obj, emptyList()).filter { (_, text) -> Logins.isIn(text) }.map { it.first }

  /**
   * [obj] with its word in place of each login [before] holds: [YamlView.HIDDEN], with its number
   * (`<hidden, login 2>`) when [before] holds several. [other] stands for any other login, which
   * is left as it is when null.
   */
  fun hidden(obj: JsonObject, before: JsonObject = obj, other: String? = null): JsonObject {
    val known = of(before)
    return changed(obj) { text -> Logins.replaced(text) { word(known, it) ?: other ?: it } } as JsonObject
  }

  /**
   * [edited] with the login each word stands for put back: the one of that number in [written], the
   * object the text was made of, when [now] still holds it. Any other word is left as it is, and so
   * is one before a host its login is not for: a login is not sent to a host nobody typed it for.
   */
  fun meant(edited: JsonObject, written: JsonObject, now: JsonObject): JsonObject {
    val known = of(written)
    val hosts = held(written)
    val still = of(now)
    return changed(edited) { text ->
      if (!isIn(text)) return@changed text
      WORD.replace(text) { word ->
        val number = word.groupValues[1]
        val login = if (number.isEmpty()) known.singleOrNull() else known.getOrNull((number.toIntOrNull() ?: 0) - 1)
        login?.takeIf { it in still && Login(it, Logins.host(text, word.range.last + 2)) in hosts } ?: word.value
      }
    } as JsonObject
  }

  /** Whether an address in [text] has a word in place of its login. */
  fun isIn(text: String): Boolean = "://<hidden" in text && ANY.containsMatchIn(text)

  private fun word(known: List<String>, login: String): String? {
    val at = known.indexOf(login)
    return if (at < 0) null else if (known.size == 1) YamlView.HIDDEN else "<hidden, login ${at + 1}>"
  }

  private fun texts(value: JsonElement, path: List<String>): List<Pair<List<String>, String>> =
    when (value) {
      is JsonObject -> value.flatMap { (key, inner) -> texts(inner, path + key) }
      is JsonArray -> value.flatMapIndexed { i, inner -> texts(inner, path + "$i") }
      is JsonPrimitive -> if (value.isString && "://" in value.content) listOf(path to value.content) else emptyList()
    }

  private fun changed(value: JsonElement, to: (String) -> String): JsonElement =
    when (value) {
      is JsonObject -> JsonObject(value.mapValues { changed(it.value, to) })
      is JsonArray -> JsonArray(value.map { changed(it, to) })
      is JsonPrimitive -> if (value.isString && "://" in value.content) JsonPrimitive(to(value.content)) else value
    }

  private val WORD = Regex("""(?<=://)<hidden(?:, login (\d+))?>(?=@)""")
  private val ANY = Regex("""://<hidden[^>]*>@""")
}
