package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The credentials among the values of a chart typed in an object of any kind, told by the name of
 * their field. Those of values held as fields (`valuesObject`) are [NamedCredentials]'s. In values
 * held as a text of YAML a word stands for each, so the rest is read and changed as it is, and the
 * editor puts the credential back under the name it had.
 */
internal object ChartValues {

  /** Whether [value], in the field [field] of an object, is the values of a chart held as fields. */
  fun areFields(field: String, value: JsonElement): Boolean = field in FIELDS && value is JsonObject

  /** The paths of the credentials of [values], held as fields, [path] being theirs. */
  fun paths(values: JsonElement, path: List<String>): List<List<String>> =
    when (values) {
      is JsonObject ->
        values.flatMap { (name, value) ->
          if (value !is JsonPrimitive) paths(value, path + name) else if (value != JsonNull && hides(name, value.content)) listOf(path + name) else emptyList()
        }
      is JsonArray -> values.flatMapIndexed { i, item -> paths(item, path + "$i") }
      else -> emptyList()
    }

  /** Whether the [value] of the field [name] of a chart is a credential. Of the names a chart ends with `Key`, most are those of a label or of a field of a Secret. */
  fun hides(name: String, value: String): Boolean =
    ContainerStart.hides(name, value) && (!name.endsWith("key", ignoreCase = true) || KEY.containsMatchIn(name)) && !ELSEWHERE.matches(value)

  /** The paths, as [InlineCredentials.paths] gives them, of the texts of [obj] that hold a credential among the rest. */
  fun textPaths(obj: JsonObject): List<List<String>> = texts(obj, emptyList()).filter { (_, text) -> spots(text).any { !it.isWord } }.map { it.first }

  /**
   * [obj] with its word in place of each credential the texts of [before] hold: [YamlView.HIDDEN],
   * with its number (`<hidden, value 2>`) when [before] holds several. [other] stands for any other
   * one, which is left as it is when null.
   */
  fun hidden(obj: JsonObject, before: JsonObject = obj, other: String? = null): JsonObject = hidden(obj, held(before).map { it.token }.distinct(), other) as JsonObject

  /** [value], an object or a part of one, with [word] in place of each credential of its texts. */
  fun masked(value: JsonElement, word: String): JsonElement = hidden(value, emptyList(), word)

  private fun hidden(value: JsonElement, known: List<ChartToken>, other: String?): JsonElement =
    changed(value) { text ->
      replaced(text) { spot ->
        val at = known.indexOf(spot.token)
        val word = if (spot.isWord) null else if (at < 0) other else if (known.size == 1) YamlView.HIDDEN else "<hidden, value ${at + 1}>"
        word?.let(spot::written)
      }
    }

  /**
   * [edited] with the credential each word stands for put back: the one of that number in the texts
   * of [written], the object the text was made of, when [now] still holds it. Any other word is left
   * as it is, and so is one under another name: a credential is not sent where nobody typed it.
   */
  fun meant(edited: JsonObject, written: JsonObject, now: JsonObject): JsonObject {
    val held = held(written)
    val known = held.map { it.token }.distinct()
    val named = held.mapTo(HashSet()) { it.token to it.name }
    val still = held(now).mapTo(HashSet()) { it.token }
    return changed(edited) { text ->
      replaced(text) { spot ->
        val number = WORD.matchEntire(spot.value)?.groupValues?.get(1)
        val token = if (number == null) null else if (number.isEmpty()) known.singleOrNull() else known.getOrNull((number.toIntOrNull() ?: 0) - 1)
        token?.takeIf { it in still && (it to spot.name) in named && spot.takes(it) }?.let(spot::unmasked)
      }
    } as JsonObject
  }

  /** Whether the text at [path] of an object is one of values with a word left in it, wherever it stands. */
  fun hasWord(path: List<String>, text: String): Boolean = isText(path) && ANY_WORD.containsMatchIn(text)

  /** Whether [text], a YAML being typed that may not parse yet, has a credential among the values of a chart. */
  fun mayShow(text: String): Boolean = HOLDER.containsMatchIn(text) && spots(text).any { !it.isWord }

  /** The credentials in the texts of [obj], in the order of its fields; the same text, kept again in its status, is read once. */
  private fun held(obj: JsonObject): List<ChartSpot> = texts(obj, emptyList()).map { it.second }.distinct().flatMap(::spots).filter { !it.isWord }

  private fun texts(value: JsonElement, path: List<String>): List<Pair<List<String>, String>> =
    when (value) {
      is JsonObject -> value.flatMap { (key, inner) -> texts(inner, path + key) }
      is JsonArray -> value.flatMapIndexed { i, inner -> texts(inner, path + "$i") }
      is JsonPrimitive -> if (value.isString && isText(path)) listOf(path to value.content) else emptyList()
    }

  /** A key of a ConfigMap is a name somebody chose. */
  private fun isText(path: List<String>): Boolean = path.lastOrNull() in TEXTS && path.dropLast(1) != listOf("data")

  /** [value] with each of its texts as [to] makes it. */
  private fun changed(value: JsonElement, to: (String) -> String): JsonElement {
    val made = HashMap<String, String>()
    fun at(inner: JsonElement, path: List<String>): JsonElement =
      when (inner) {
        is JsonObject -> JsonObject(inner.mapValues { at(it.value, path + it.key) })
        is JsonArray -> JsonArray(inner.mapIndexed { i, item -> at(item, path + "$i") })
        is JsonPrimitive -> if (inner.isString && isText(path)) JsonPrimitive(made.getOrPut(inner.content) { to(inner.content) }) else inner
      }
    return at(value, emptyList())
  }

  private fun replaced(text: String, to: (ChartSpot) -> String?): String = buildString {
    var from = 0
    for (spot in spots(text)) {
      val new = to(spot) ?: continue
      append(text.substring(from, spot.start)).append(new)
      from = spot.end
    }
    append(text.substring(from))
  }

  private fun spots(text: String): List<ChartSpot> = ChartLines(text).read()

  private val FIELDS = setOf("values", "valuesObject", "set")
  private val TEXTS = setOf("values", "valuesContent", "valuesTemplate")
  private val HOLDER = Regex("""\b(?:values|valuesObject|valuesContent|valuesTemplate|set)["']?\s*:""")

  /** The names ending with `key` that hold one: `apiKey`, `tls.key`, `ENCRYPTION_KEY`. */
  private val KEY = Regex("""(?i:(?:api|access|account|auth|client|encryption|license|master|private|secret|shared|signing|ssh|storage|webhook)[_.-]?key|\.key)$|[A-Z0-9]_KEY$""")

  /** What says where a credential comes from: a template, a variable. */
  private val ELSEWHERE = Regex("""\{\{.*\}\}|\$\{[\w.:=-]+\}""")

  private val WORD = Regex("""<hidden(?:, value (\d+))?>""")
  private val ANY_WORD = Regex("""<hidden(?:, [\w. ]*)?>""")
}

/** What is written for a credential: the lines of a [block] without their indent, else the scalar with its quotes. */
internal data class ChartToken(val text: String, val block: Boolean)

/** A credential of a text, from [start] to [end], under [name]: its [value] without quotes. [flow] is within braces, [indent] that of the lines of a block. */
internal class ChartSpot(val name: String, val start: Int, val end: Int, val token: ChartToken, val value: String, private val flow: Boolean, private val indent: String) {
  /** Whether a word is there in place of a credential. */
  val isWord: Boolean = InlineCredentials.isWord(value)

  /** [word] as it is written here. Within braces a value without quotes ends at a comma. */
  fun written(word: String): String {
    val quote = token.text.first()
    return if (token.block) indent + word else if (quote == '"' || quote == '\'') "$quote$word$quote" else if (flow) "\"$word\"" else word
  }

  /** Whether [other] is the same value here as where it was. */
  fun takes(other: ChartToken): Boolean = other.block == token.block && (!flow || other.text.first() in "\"'" || other.text.none { it in ",[]{}" })

  /** What to write here for [other]. */
  fun unmasked(other: ChartToken): String = if (other.block) other.text.split('\n').joinToString("\n") { if (it.isBlank()) it else indent + it } else other.text
}

/**
 * The credentials of a [text] of values, found line by line: such a text may be a template, have
 * anchors or be half typed, which a parser refuses, and what is around them has to stay as it is.
 */
private class ChartLines(private val text: String) {
  private data class Line(val start: Int, val end: Int)

  /** An object of the text whose keys start at [column], for the item of a list that has a `name` and a `value`. */
  private class Item(val column: Int) {
    var name: Scalar? = null
    var value: Scalar? = null
  }

  private class Scalar(val start: Int, val end: Int, val token: ChartToken, val value: String, val flow: Boolean = false, val indent: String = "")

  private val lines: List<Line> = buildList {
    var from = 0
    while (from <= text.length) {
      val to = text.indexOf('\n', from).let { if (it < 0) text.length else it }
      add(Line(from, to))
      from = to + 1
    }
  }
  private val spots = mutableListOf<ChartSpot>()

  /** The items that go on, the deepest last; those of the lines that are comments apart. */
  private val open = ArrayDeque<Item>()
  private val commented = ArrayDeque<Item>()

  /** Where the last braces read whole end: the lines before it are done. */
  private var past = 0

  /** In order, none within another: a key under a block that is a credential goes with it. */
  fun read(): List<ChartSpot> {
    lines.indices.forEach(::line)
    val all = mutableListOf<ChartSpot>()
    for (spot in spots.sortedWith(compareBy({ it.start }, { -it.end }))) if (all.isEmpty() || spot.start >= all.last().end) all += spot
    return all
  }

  private fun line(i: Int) {
    val (start, end) = lines[i]
    if (start < past) return
    val said = text.substring(start, end)
    val key = KEY.find(said)
    val at = start + (key ?: MARKS.find(said))?.value.orEmpty().length
    if (at < end && text[at] in "{[") return opened(at, end)
    if (key == null) return braces(start, end)
    val (before, written) = key.destructured
    val column = before.length
    val comment = '#' in before
    val items = if (comment) commented else open
    while (items.isNotEmpty() && (items.last().column > column || (items.last().column == column && '-' in before))) {
      val _ = items.removeLast()
    }
    val scalar = scalar(i, at, if (comment) i else under(i, column)) ?: return
    val item = items.lastOrNull()?.takeIf { it.column == column } ?: Item(column).also(items::addLast)
    take(item, written.trim('"', '\''), scalar)
    if (!scalar.token.block) braces(scalar.start, scalar.end)
  }

  /** What is within the braces or brackets opened at [at], over as many lines as they take; on that line alone, up to [end], when they do not close. */
  private fun opened(at: Int, end: Int) {
    val before = spots.size
    val closed = flow(at, text.length)
    if (closed != null) {
      past = closed
    } else {
      spots.subList(before, spots.size).clear()
      braces(at, end)
    }
  }

  /** What is within braces from [start] to [end]: a JSON in a value, or a line that is not YAML. */
  private fun braces(start: Int, end: Int) {
    var at = text.indexOf('{', start)
    while (at in start until end) at = flow(at, end)?.let { text.indexOf('{', it) } ?: return
  }

  /** Reads what the brace or bracket at [start] opens, and gives where it ends; null when it does not before [end]. */
  private fun flow(start: Int, end: Int): Int? {
    val items = ArrayDeque<Item>()
    var key: String? = null
    var at = start
    while (at < end) {
      val c = text[at]
      when {
        c == '{' || c == '[' -> items.addLast(Item(0))
        c == '}' || c == ']' -> {
          val _ = items.removeLast()
          if (items.isEmpty()) return at + 1
        }
        c == ',' || c == ':' || c.isWhitespace() -> Unit
        c == '#' && text[at - 1].isWhitespace() -> at = text.indexOf('\n', at).takeIf { it in 0 until end } ?: end
        else -> {
          val scalar = inline(at, if (c == '"' || c == '\'') closing(at, end) ?: end else plainEnd(at, end), flow = true)
          at = scalar?.end ?: end
          val next = (at until end).firstOrNull { !text[it].isWhitespace() }
          if (next != null && text[next] == ':') key = scalar?.value else if (key != null && scalar != null) take(items.last(), key, scalar)
          continue
        }
      }
      if (c in "{}[],") key = null
      at++
    }
    return null
  }

  /** Where the scalar without quotes that starts at [at] ends within braces. */
  private fun plainEnd(at: Int, end: Int): Int =
    (at + 1 until end).firstOrNull { i ->
      when (text[i]) {
        ',', '[', ']', '{', '}' -> true
        ':' -> i + 1 == end || text[i + 1].isWhitespace() || text[i + 1] in ",[]{}"
        '#' -> text[i - 1].isWhitespace()
        else -> false
      }
    } ?: end

  /** Keeps [scalar], the value of [name] in [item], when that name says it is a credential, or the `name` beside it. */
  private fun take(item: Item, name: String, scalar: Scalar) {
    if (NONE.matches(scalar.token.text)) return
    if (name == "name") item.name = scalar
    if (name == "value") item.value = scalar
    val said = item.name
    val value = item.value
    if ((name == "name" || name == "value") && said != null && value != null && ContainerStart.hides(said.value, value.value)) add(said.value, value)
    if (ChartValues.hides(name, scalar.value)) add(name, scalar)
  }

  private fun add(name: String, scalar: Scalar) {
    spots += ChartSpot(name, scalar.start, scalar.end, scalar.token, scalar.value, scalar.flow, scalar.indent)
  }

  /** The scalar that starts at [at] on line [i] and may go on to line [last]; null for a list or an object under it, or for nothing. */
  private fun scalar(i: Int, at: Int, last: Int): Scalar? {
    val rest = text.substring(at, lines[i].end)
    return when {
      BLOCK.matches(rest) -> if (last > i) block(i + 1, last) else null
      rest.isBlank() || rest[0] == '#' -> if (last > i && startsText(i + 1)) block(i + 1, last) else null
      rest[0] in "\"'" -> inline(at, closing(at, lines[last].end) ?: lines[i].end)
      last > i -> inline(at, lines[last].end)
      else -> inline(at, at + (COMMENT.find(rest)?.range?.first ?: rest.length))
    }
  }

  private fun inline(start: Int, end: Int, flow: Boolean = false): Scalar? {
    val written = text.substring(start, end).trimEnd()
    if (written.isEmpty()) return null
    val quoted = written.length > 1 && written.first() in "\"'" && written.last() == written.first()
    return Scalar(start, start + written.length, ChartToken(written, block = false), if (quoted) written.substring(1, written.length - 1) else written, flow)
  }

  /** The text of the lines from [from] to [last], the last one with something on it. */
  private fun block(from: Int, last: Int): Scalar {
    val first = (from..last).first { !isBlank(it) }
    val indent = " ".repeat((first..last).filterNot(::isBlank).minOf(::indentOf))
    val written = text.substring(lines[first].start, lines[last].end)
    val token = ChartToken(written.split('\n').joinToString("\n") { if (it.isBlank()) it else it.removePrefix(indent) }, block = true)
    return Scalar(lines[first].start, lines[last].end, token, token.text.trim(), indent = indent)
  }

  /** The last line that belongs to a key at [column] of line [i]: those under it start further. */
  private fun under(i: Int, column: Int): Int {
    var last = i
    for (j in i + 1 until lines.size) if (!isBlank(j)) if (indentOf(j) > column) last = j else break
    return last
  }

  /** Whether the first line from [from] on with something on it is the text of a value, not a key or an item. */
  private fun startsText(from: Int): Boolean {
    val said = (from until lines.size).firstOrNull { !isBlank(it) }?.let { text.substring(lines[it].start, lines[it].end) } ?: return false
    return KEY.find(said) == null && said.trimStart().let { it[0] !in "#{[" && !it.startsWith("- ") }
  }

  /** Where the quote opened at [at] closes, after it; null when it does not before [limit]. */
  private fun closing(at: Int, limit: Int): Int? {
    val quote = text[at]
    var i = at + 1
    while (i < limit) {
      if (quote == '"' && text[i] == '\\') i++ else if (text[i] == quote) if (quote == '\'' && i + 1 < limit && text[i + 1] == quote) i++ else return i + 1
      i++
    }
    return null
  }

  private fun isBlank(i: Int): Boolean = (lines[i].start until lines[i].end).all { text[it].isWhitespace() }

  private fun indentOf(i: Int): Int = (lines[i].start until lines[i].end).takeWhile { text[it] == ' ' }.size

  private companion object {
    private const val START = """^([ ]*(?:#+[ ]*)?(?:-[ ]+)*)"""

    /** The marks of a comment and of an item at the start of a line. */
    val MARKS = Regex(START)

    /** A key after them, up to its value: past its anchor and its type. */
    val KEY = Regex(START + """("[^"]+"|'[^']+'|[\w./-]+)[ ]*:(?=\s|$)[ \t]*(?:[&!]\S*(?:[ \t]+|$))*""")

    val BLOCK = Regex("""[|>][-+\d]{0,2}\s*(?:#.*)?""")
    val COMMENT = Regex("""\s+#""")

    /** What holds nothing of its own, without quotes: an alias, a null. */
    val NONE = Regex("""\*[\w./-]+|~|null""")
  }
}
