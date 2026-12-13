package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The schemas of an OpenAPI v3 document (`/openapi/v3/apis/<group>/<version>`), by name, each
 * parsed only when asked. A group's document is large (1.6 MB for the core group) and a kind
 * needs a part of it: one pass over the text finds where each schema starts and ends, and only
 * the schemas a kind reaches are turned into JSON objects.
 */
class OpenApiIndex private constructor(private val text: String, private val spans: Map<String, IntRange>) {

  /** The names of every schema of the document, in its order. */
  val names: Set<String>
    get() = spans.keys

  private val parsed = HashMap<String, JsonObject?>()

  /** The schema named [name], parsed on the first ask; null when the document has none by that name. Reads of several kinds may share one index. */
  fun schema(name: String): JsonObject? =
    synchronized(parsed) {
      parsed.getOrPut(name) { spans[name]?.let { runCatching { KubeClient.json.parseToJsonElement(text.substring(it.first, it.last + 1)).jsonObject }.getOrNull() } }
    }

  /** Whether the text of the schema [name] holds [needle], without parsing it. */
  fun mentions(name: String, needle: String): Boolean = spans[name]?.let { text.regionIndexOf(needle, it) } == true

  private fun String.regionIndexOf(needle: String, range: IntRange): Boolean {
    val at = indexOf(needle, range.first)
    return at >= 0 && at + needle.length - 1 <= range.last
  }

  companion object {
    /** The index of [text], an OpenAPI v3 document; null when it is not one (no `components.schemas`, or not JSON). */
    fun of(text: String): OpenApiIndex? =
      try {
        val spans = LinkedHashMap<String, IntRange>()
        val scan = Scan(text)
        var found = false
        scan.members { top ->
          if (top != "components") return@members false
          scan.members { part ->
            if (part != "schemas") return@members false
            found = true
            scan.members { name ->
              val start = scan.at
              scan.skip()
              spans[name] = start until scan.at
              true
            }
            true
          }
          true
        }
        if (found) OpenApiIndex(text, spans) else null
      } catch (e: IllegalStateException) {
        null
      } catch (e: IndexOutOfBoundsException) {
        null
      }
  }

  /** A cursor over JSON text that steps over values without building them. */
  private class Scan(private val s: String) {
    var at = 0
      private set

    private fun blanks() {
      while (at < s.length && s[at].isWhitespace()) at++
    }

    private fun expect(c: Char) {
      blanks()
      check(s[at] == c) { "expected $c at $at" }
      at++
    }

    /** Steps over a string at the cursor and gives its content. */
    private fun string(): String {
      expect('"')
      val start = at
      var escaped = false
      while (true) {
        val c = s[at]
        if (c == '\\') {
          escaped = true
          at += 2
          continue
        }
        if (c == '"') break
        at++
      }
      val raw = s.substring(start, at)
      at++
      return if (escaped) (KubeClient.json.parseToJsonElement("\"$raw\"") as JsonPrimitive).content else raw
    }

    /**
     * Steps over the members of the object at the cursor; [visit] is given each key with the
     * cursor on its value, and steps over that value itself when it returns true.
     */
    fun members(visit: (String) -> Boolean) {
      expect('{')
      blanks()
      if (s[at] == '}') {
        at++
        return
      }
      while (true) {
        val key = string()
        expect(':')
        blanks()
        if (!visit(key)) skip()
        blanks()
        when (s[at]) {
          ',' -> at++
          '}' -> {
            at++
            return
          }
          else -> error("expected , or } at $at")
        }
        blanks()
      }
    }

    /** Steps over the value at the cursor, whatever it holds. */
    fun skip() {
      blanks()
      when (s[at]) {
        '"' -> string()
        '{', '[' -> {
          var depth = 0
          while (true) {
            when (s[at]) {
              '"' -> {
                string()
                continue
              }
              '{', '[' -> depth++
              '}', ']' -> depth--
            }
            at++
            if (depth == 0) return
          }
        }
        else -> {
          while (at < s.length && s[at] !in ",}] \t\r\n") at++
        }
      }
    }
  }
}
