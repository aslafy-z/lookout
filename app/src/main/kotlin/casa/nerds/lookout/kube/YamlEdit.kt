package casa.nerds.lookout.kube

import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.R
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The object on the cluster is not the one the YAML was written from any more: nothing was sent. */
class ObjectChangedException : TxtException(txt(R.string.yaml_object_changed))

/** What a YAML text gave: the object it describes, or where it stops being one. */
sealed interface YamlRead {
  data class Ok(val obj: JsonObject) : YamlRead

  /** [line] counts from 1; null when the parser does not say where it stopped. */
  data class Bad(val line: Int?, val problem: YamlProblem) : YamlRead
}

sealed interface YamlProblem {
  /** Not YAML: [message] is the parser's. */
  data class Syntax(val message: String) : YamlProblem

  /** A character YAML cannot hold: a control character, a surrogate alone or a noncharacter. */
  data class Character(val codePoint: Int) : YamlProblem

  /** The parser stopped without saying where: [message] is its own. */
  data class Unreadable(val message: String) : YamlProblem

  /** Lists or objects nest deeper than the parser goes. */
  data object TooDeep : YamlProblem

  /** The document is a list or a scalar, not the fields of an object. */
  data object NotAnObject : YamlProblem

  /** [field] (`kind`, `metadata.name`) says which object this is: it stays [expected]. */
  data class Identity(val field: String, val expected: String) : YamlProblem
}

/**
 * A whole object edited as YAML: the text an editor opens on, what a text is read back as, and
 * the patch built from it. The fields the API server owns are left out of the text and
 * of every comparison, so the status a controller writes does not count as a change.
 */
object YamlEdit {

  /** Kinds never opened as YAML: the text would show a Secret's values. */
  fun editable(group: String, kind: String): Boolean = !(group.isEmpty() && kind == "Secret")

  /** [obj] without what the API server owns: `status` and the metadata it writes itself. */
  fun clean(obj: JsonObject): JsonObject {
    val metadata = (obj["metadata"] as? JsonObject)?.let { JsonObject(it - SERVER_METADATA) }
    return JsonObject((obj - "status").mapValues { (key, value) -> if (key == "metadata" && metadata != null) metadata else value })
  }

  /** The YAML an editor opens on for [obj]. */
  fun text(obj: JsonObject): String = write(clean(obj))

  /**
   * Reads [text] as the object [base] (cleaned) edited. Server-owned fields typed or pasted in
   * are dropped, as they are from the text an editor opens on.
   */
  fun read(text: String, base: JsonObject): YamlRead =
    parse(text, { it }) { obj, line ->
      for (field in IDENTITY) {
        val keys = field.split('.')
        val expected = base.string(keys)
        if (obj.string(keys) != expected) return@parse YamlRead.Bad(line(field), YamlProblem.Identity(field, expected.orEmpty()))
      }
      YamlRead.Ok(unmasked(obj, base))
    }

  /**
   * [text] read as one object without what the API server owns, given to [ok] with the line a
   * field (`metadata.name`) is on, or the line of the closest field above it that is there; or
   * where the text stops being an object, given to [bad].
   */
  fun <T> parse(text: String, bad: (YamlRead.Bad) -> T, ok: (obj: JsonObject, line: (field: String) -> Int) -> T): T =
    try {
      parseObject(text, bad, ok)
    } catch (_: StackOverflowError) {
      bad(YamlRead.Bad(null, YamlProblem.TooDeep))
    }

  private fun <T> parseObject(text: String, bad: (YamlRead.Bad) -> T, ok: (obj: JsonObject, line: (field: String) -> Int) -> T): T {
    refused(text)?.let { (line, codePoint) -> return bad(YamlRead.Bad(line, YamlProblem.Character(codePoint))) }
    val root =
      try {
        Yaml.default.parseToYamlNode(text)
      } catch (e: YamlException) {
        return bad(YamlRead.Bad(e.line.coerceIn(1, lineCount(text)), YamlProblem.Syntax(e.message.lineSequence().first().trim().removeSuffix("."))))
      } catch (e: Exception) {
        // What the parser throws past kaml: an unsupported %YAML version, a text over its size limit.
        return bad(YamlRead.Bad(null, YamlProblem.Unreadable(e.message?.lineSequence()?.first()?.trim()?.removeSuffix(".")?.ifEmpty { null } ?: e.javaClass.name)))
      }
    if (root !is YamlMap) return bad(YamlRead.Bad(root.location.line.coerceAtLeast(1), YamlProblem.NotAnObject))
    val obj = clean(root.json(text.split('\n')) as JsonObject)
    return ok(obj) { field ->
      val keys = field.split('.')
      (keys.indices.reversed().firstNotNullOfOrNull { root.node(keys.take(it + 1)) } ?: root).location.line.coerceAtLeast(1)
    }
  }

  /**
   * The patch that turns the object into [edited], given [now], the object as the cluster holds
   * it: only the fields that differ ([ObjectEdits.change]). Refused when what can be edited of
   * [now] is not [base] any more, the object the text was written from. The patch is held to the
   * `resourceVersion` of [now], so the API server refuses it too if the object changes before
   * the request lands.
   */
  fun patch(now: JsonObject, base: JsonObject, edited: JsonObject): ObjectEdits.Patch {
    checkTxt(!ObjectEdits.secret(now)) { txt(R.string.yaml_no_secret) }
    if (clean(now) != base) throw ObjectChangedException()
    return ObjectEdits.change(now, edited)
  }

  /** What changes from [before] to [after], both as the API server gave them, as lines of the YAML the editor shows. */
  fun diff(before: JsonObject, after: JsonObject): List<DiffLine> =
    LineDiff.of(YamlWrite.text(masked(clean(before), clean(before))), YamlWrite.text(masked(clean(after), clean(before))))

  /** [obj] as the YAML [read] gives back unchanged; the credentials a VMUser holds in clear are written as a word ([holdsCredentials]). */
  fun write(obj: JsonObject): String = YamlWrite.text(masked(obj, obj))

  /**
   * Whether [obj] is a VictoriaMetrics VMUser, whose spec may hold a password or a bearer token
   * in clear, and its last-applied annotation a copy of them. The editor shows each as
   * [YamlView.HIDDEN] and [read] puts the value back where that word is left as it was.
   */
  fun holdsCredentials(obj: JsonObject): Boolean =
    (obj["kind"] as? JsonPrimitive)?.contentOrNull == "VMUser" && (obj["apiVersion"] as? JsonPrimitive)?.contentOrNull.orEmpty().startsWith("operator.victoriametrics.com/")

  /** The paths, as a JSON Patch writes them, of what [holdsCredentials] hides. */
  val CREDENTIAL_PATHS = setOf("spec/password", "spec/bearerToken", "metadata/annotations/" + YamlView.LAST_APPLIED.replace("/", "~1"))

  /** [obj] with each credential replaced by [YamlView.HIDDEN], or by [HIDDEN_NEW] where it is not what [before] holds. */
  private fun masked(obj: JsonObject, before: JsonObject): JsonObject {
    if (!holdsCredentials(obj)) return obj
    fun word(now: JsonElement?, was: JsonElement?) = JsonPrimitive(if (now == was) YamlView.HIDDEN else HIDDEN_NEW)
    return JsonObject(
      obj.mapValues { (key, value) ->
        when {
          key == "spec" && value is JsonObject -> JsonObject(value.mapValues { (k, v) -> if (k in USER_CREDENTIALS && v is JsonPrimitive && v != JsonNull) word(v, (before["spec"] as? JsonObject)?.get(k)) else v })
          key == "metadata" && value is JsonObject -> {
            val annotations = value["annotations"] as? JsonObject
            val applied = annotations?.get(YamlView.LAST_APPLIED)
            if (annotations == null || applied == null) value
            else JsonObject(value + ("annotations" to JsonObject(annotations + (YamlView.LAST_APPLIED to word(applied, ((before["metadata"] as? JsonObject)?.get("annotations") as? JsonObject)?.get(YamlView.LAST_APPLIED))))))
          }
          else -> value
        }
      }
    )
  }

  /** [edited] with each credential the editor showed as [YamlView.HIDDEN] and left so put back as [base] holds it. */
  private fun unmasked(edited: JsonObject, base: JsonObject): JsonObject {
    if (!holdsCredentials(base)) return edited
    fun hidden(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull == YamlView.HIDDEN
    return JsonObject(
      edited.mapValues { (key, value) ->
        when {
          key == "spec" && value is JsonObject ->
            JsonObject(value.mapValues { (k, v) -> if (k in USER_CREDENTIALS && hidden(v)) (base["spec"] as? JsonObject)?.get(k) ?: v else v })
          key == "metadata" && value is JsonObject -> {
            val annotations = value["annotations"] as? JsonObject
            val was = ((base["metadata"] as? JsonObject)?.get("annotations") as? JsonObject)?.get(YamlView.LAST_APPLIED)
            if (annotations == null || was == null || !hidden(annotations[YamlView.LAST_APPLIED])) value
            else JsonObject(value + ("annotations" to JsonObject(annotations + (YamlView.LAST_APPLIED to was))))
          }
          else -> value
        }
      }
    )
  }

  private val USER_CREDENTIALS = setOf("password", "bearerToken")
  private const val HIDDEN_NEW = "<hidden, new value>"

  /** What a scalar written without quotes is when it is not a string: null, a boolean or a number. */
  private fun typed(s: String): JsonElement? =
    when {
      s.isEmpty() || s == "~" || s == "null" || s == "Null" || s == "NULL" -> JsonNull
      s == "true" || s == "True" || s == "TRUE" -> JsonPrimitive(true)
      s == "false" || s == "False" || s == "FALSE" -> JsonPrimitive(false)
      NUMBER.matches(s) -> KubeClient.json.parseToJsonElement(s)
      else -> null
    }

  private fun YamlNode.json(lines: List<String>): JsonElement =
    when (this) {
      is YamlMap -> JsonObject(entries.entries.associate { (key, value) -> key.content to value.json(lines) })
      is YamlList -> JsonArray(items.map { it.json(lines) })
      is YamlNull -> JsonNull
      is YamlTaggedNode -> innerNode.json(lines)
      is YamlScalar -> {
        // A scalar that starts with a quote or a block marker is a string whatever it holds.
        val start = lines.getOrNull(location.line - 1)?.getOrNull(location.column - 1)
        if (start != null && start in "\"'|>") JsonPrimitive(content) else typed(content) ?: JsonPrimitive(content)
      }
    }

  private fun YamlMap.node(keys: List<String>): YamlNode? {
    var current: YamlNode = this
    for (k in keys) current = (current as? YamlMap)?.entries?.entries?.firstOrNull { it.key.content == k }?.value ?: return null
    return current
  }

  private fun JsonObject.string(keys: List<String>): String? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return (current as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
  }

  private fun lineCount(text: String) = text.count { it == '\n' } + 1

  /**
   * The line and code point of the first character of [text] outside YAML's printable set
   * (YAML 1.2, 5.1): the parser throws on most of them and turns a surrogate alone into `?`.
   * Imported configs are checked with it too ([ConfigYaml.read]).
   */
  internal fun refused(text: String): Pair<Int, Int>? {
    var line = 1
    var i = 0
    while (i < text.length) {
      val c = text.codePointAt(i)
      if (c == '\n'.code) line++ else if (!printable(c)) return line to c
      i += Character.charCount(c)
    }
    return null
  }

  private fun printable(c: Int) = c == 0x9 || c == 0xA || c == 0xD || c in 0x20..0x7E || c == 0x85 || c in 0xA0..0xD7FF || c in 0xE000..0xFFFD || c in 0x10000..0x10FFFF

  private val SERVER_METADATA = setOf("managedFields", "resourceVersion", "uid", "generation", "creationTimestamp", "selfLink", "deletionTimestamp", "deletionGracePeriodSeconds")
  private val IDENTITY = listOf("apiVersion", "kind", "metadata.name", "metadata.namespace")
  private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?")
}
