package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The credentials among the values of a chart typed in an object of any kind, told by the name of
 * their field or of what holds them, or by being a private key. Those that are a field of their own
 * (`valuesObject`) are [NamedCredentials]'s. In a text, all the values as YAML or a file that one of
 * them is, a word stands for each, so the rest is read and changed as it is, and the editor puts the
 * credential back under the name it had. In a kind Lookout does not know, all its fields and texts
 * are read as such values ([NamedCredentials.isUnknown]). So are the variables a Flux Kustomization
 * puts in its manifests, the options an operator adds to a command, what a container runs
 * ([CommandLines]) and the messages that repeat it ([SaidCommands]).
 */
internal object ChartValues {
  /** What a text is read as: the values of a chart, a word of a command or the value of a variable, a message. */
  private enum class Reading {
    VALUES,
    LINE,
    MESSAGE,
  }

  /** The text [said] at [path] of an object. */
  private class Text(val path: List<String>, val said: String, val reading: Reading)

  /** Whether [value], in the field [field] of an object, is the values of a chart held as fields. */
  fun areFields(field: String, value: JsonElement): Boolean = field in FIELDS && value is JsonObject

  /**
   * The paths of the credentials of [values], held as fields, [path] being theirs, and of the words
   * left in place of one. [holder] is the name of what holds [values], a field of it when [direct]
   * and not an item of a list, [whole] whether all of it is a credential, and [byUse] whether it is
   * one by what it is for ([namesCredential]), as its `value` is then.
   */
  fun paths(values: JsonElement, path: List<String>, holder: String = "", direct: Boolean = false, whole: Boolean = false, byUse: Boolean = false): List<List<String>> {
    fun one(value: JsonPrimitive, key: String, named: Boolean): List<List<String>> {
      val hidden = value != JsonNull && (InlineCredentials.isWord(value.content) || isOwn(value.content) && (whole || named || isPrivateKey(value.content)))
      return if (hidden) listOf(path + key) else emptyList()
    }
    return when (values) {
      is JsonObject -> {
        val secret = values.text("kind") == SECRET
        values.flatMap { (name, value) ->
          val named = direct && namesCredential(holder, name)
          if (value is JsonPrimitive) one(value, name, isCredential(name) || name == "value" && (byUse || holdsCredentials(holder)) || named)
          else paths(value, path + name, name, direct = true, whole = whole || name == STRING_DATA || secret && name == DATA, byUse = named)
        }
      }
      is JsonArray -> values.flatMapIndexed { i, item -> if (item is JsonPrimitive) one(item, "$i", holdsCredentials(holder)) else paths(item, path + "$i", holder, whole = whole) }
      else -> emptyList()
    }
  }

  /** Whether the field [name] of a chart is a credential. Of the names a chart ends with `Key`, most are those of a label or of a field of a Secret. */
  fun isCredential(name: String): Boolean = ContainerStart.secret(name) && (!name.endsWith("key", ignoreCase = true) || KEY.containsMatchIn(name))

  /** Whether the items of the list [name] are, `passwords: [a, b]`, and the `value` under it, `DB_PASSWORD: {value: x}`. Those of `imagePullSecrets` are names of Secrets. */
  fun holdsCredentials(name: String): Boolean = (isCredential(name) || name.endsWith("s", ignoreCase = true) && isCredential(name.dropLast(1))) && !PULL_SECRETS.containsMatchIn(name)

  /** Whether the field [name] right under [holder] is one, by what it is for: `tokens: {ci: x}`. Not one that says where they are, `existingSecret`. */
  fun namesCredential(holder: String, name: String): Boolean = BY_USE.containsMatchIn(holder) && !WHERE.containsMatchIn(name) && !ContainerStart.isPlace(name)

  /** Whether [value] is one of its own, and does not say where it comes from. */
  fun isOwn(value: String): Boolean = ContainerStart.isOwn(value) && !ELSEWHERE.matches(value)

  /** Whether [text] has a private key, which is a credential whatever its name. */
  fun isPrivateKey(text: String): Boolean = PRIVATE_KEY.containsMatchIn(text)

  /** The paths, as [InlineCredentials.paths] gives them, of the texts of [obj] that hold a credential among the rest. */
  fun textPaths(obj: JsonObject): List<List<String>> = texts(obj).filter { text -> spots(text.said, text.reading).any { !it.isWord } }.map { it.path }

  /**
   * [obj] with its word in place of each credential the texts of [before] hold: [YamlView.HIDDEN],
   * with its number (`<hidden, value 2>`) when [before] holds several. [other] stands for any other
   * one, which is left as it is when null.
   */
  fun hidden(obj: JsonObject, before: JsonObject = obj, other: String? = null): JsonObject = hidden(obj, held(before).map { it.token }.distinct(), other) as JsonObject

  /** [value], an object or a part of one, with [word] in place of each credential of its texts. */
  fun masked(value: JsonElement, word: String): JsonElement = hidden(value, emptyList(), word)

  private fun hidden(value: JsonElement, known: List<ChartToken>, other: String?): JsonElement =
    changed(value) { text, reading ->
      replaced(text, reading) { spot ->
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
    val named = held.flatMapTo(HashSet()) { spot -> spot.names.map { spot.token to it } }
    val still = held(now).mapTo(HashSet()) { it.token }
    return changed(edited) { text, reading ->
      replaced(text, reading) { spot ->
        val number = WORD.matchEntire(spot.value)?.groupValues?.get(1)
        val token = if (number == null) null else if (number.isEmpty()) known.singleOrNull() else known.getOrNull((number.toIntOrNull() ?: 0) - 1)
        token?.takeIf { it in still && spot.names.any { name -> (it to name) in named } && spot.takes(it) }?.let(spot::unmasked)
      }
    } as JsonObject
  }

  /** [text], a word of a command or the value of a variable, with [YamlView.HIDDEN] in place of each credential it holds. */
  fun hiddenInLine(text: String): String = replaced(text, Reading.LINE) { it.written(YamlView.HIDDEN) }

  /** [message], of a status or an event, with [YamlView.HIDDEN] in place of each credential of the commands it repeats. */
  fun hiddenInMessage(message: String): String = replaced(message, Reading.MESSAGE) { if (it.isWord) null else it.written(YamlView.HIDDEN) }

  /** Whether [text], one of an object ([textsOf]), has a word left in it, wherever it stands. */
  fun hasWord(text: String): Boolean = ANY_WORD.containsMatchIn(text)

  /** Whether [text], a YAML being typed that may not parse yet, has a credential among the values of a chart, or anywhere in a kind Lookout does not know. */
  fun mayShow(text: String): Boolean = (HOLDER.containsMatchIn(text) || NamedCredentials.mayBeUnknown(text)) && spots(text, Reading.VALUES).any { !it.isWord }

  /**
   * Whether the string at a path of [value], an object or a part of one, is a text that may hold
   * some: the values of a chart, what a container runs, a message, and in a kind Lookout does not know any that a person gives it.
   */
  fun textsOf(value: JsonElement): (List<String>) -> Boolean {
    val reads = readings(value)
    return { path -> reads(path) != null }
  }

  /** What the string at a path of [value] is read as; null when it is not one of [textsOf]. */
  private fun readings(value: JsonElement): (List<String>) -> Reading? {
    val unknown = value is JsonObject && NamedCredentials.isUnknown(value)
    return { path ->
      val typed = if (unknown) path.first() !in TOLD else isText(path)
      when {
        typed -> if (CommandLines.isOne(path)) Reading.LINE else Reading.VALUES
        SaidCommands.isOne(path) -> Reading.MESSAGE
        else -> null
      }
    }
  }

  /** The credentials in the texts of [obj], in the order of its fields; the same text, kept again in its status, is read once. */
  private fun held(obj: JsonObject): List<ChartSpot> = texts(obj).map { it.said to it.reading }.distinct().flatMap { (text, reading) -> spots(text, reading) }.filter { !it.isWord }

  /** The texts of [obj] with their paths, but those that are a credential as a whole ([InlineCredentials.paths]). */
  private fun texts(obj: JsonObject): List<Text> {
    val all = texts(obj, emptyList(), readings(obj)).ifEmpty { return emptyList() }
    val whole = InlineCredentials.paths(obj).toSet()
    return all.filter { it.path !in whole }
  }

  private fun texts(value: JsonElement, path: List<String>, reads: (List<String>) -> Reading?): List<Text> =
    when (value) {
      is JsonObject -> value.flatMap { (key, inner) -> texts(inner, path + key, reads) }
      is JsonArray -> value.flatMapIndexed { i, inner -> texts(inner, path + "$i", reads) }
      is JsonPrimitive -> listOfNotNull((if (value.isString) reads(path) else null)?.takeIf { it != Reading.VALUES || SAYS_ONE.containsMatchIn(value.content) }?.let { Text(path, value.content, it) })
    }

  /** Whether [path] is that of values held as a text, of one of those held as fields, which may be a file, or of what a container runs. A key of a ConfigMap is a name somebody chose. */
  private fun isText(path: List<String>): Boolean = path.lastOrNull() in TEXTS && path.dropLast(1) != listOf(DATA) || path.dropLast(1).any { it in FIELDS } || CommandLines.isOne(path)

  /** [value] with each of its texts as [to] makes it. */
  private fun changed(value: JsonElement, to: (text: String, reading: Reading) -> String): JsonElement {
    val made = HashMap<Pair<String, Reading>, String>()
    val reads = readings(value)
    fun at(inner: JsonElement, path: List<String>): JsonElement =
      when (inner) {
        is JsonObject -> JsonObject(inner.mapValues { at(it.value, path + it.key) })
        is JsonArray -> JsonArray(inner.mapIndexed { i, item -> at(item, path + "$i") })
        is JsonPrimitive -> (if (inner.isString) reads(path) else null)?.let { reading -> JsonPrimitive(made.getOrPut(Pair(inner.content, reading)) { to(inner.content, reading) }) } ?: inner
      }
    return at(value, emptyList())
  }

  private fun replaced(text: String, reading: Reading, to: (ChartSpot) -> String?): String = buildString {
    var from = 0
    for (spot in spots(text, reading)) {
      val new = to(spot) ?: continue
      append(text.substring(from, spot.start)).append(new)
      from = spot.end
    }
    append(text.substring(from))
  }

  private fun spots(text: String, reading: Reading): List<ChartSpot> =
    when (reading) {
      Reading.VALUES -> ChartLines(text).read()
      Reading.LINE -> CommandLines.spots(text, ChartLines(text, CommandLines.kind(text)).read())
      Reading.MESSAGE -> SaidCommands.spots(text) { command -> spots(command, Reading.LINE) }
    }

  /** What a Secret made by a chart is typed under: all of it is a credential, whatever the names in it. */
  const val STRING_DATA = "stringData"

  /** What an object that is a [SECRET] has them under in base64. */
  const val DATA = "data"
  const val SECRET = "Secret"

  /** What the text of a private key has, also where a line is folded. */
  val PRIVATE_KEY = Regex("""PRIVATE[\s\\]+KEY-----""")

  /** The fields of an object that are not typed as part of what it is for; a status says in prose what became of it. */
  private val TOLD = setOf("apiVersion", "kind", "metadata", "status")

  private val FIELDS = setOf("values", "valuesObject", "set", "substitute", "extraArgs")
  private val TEXTS = setOf("values", "valuesContent", "valuesTemplate")

  /** What a text that holds one has: a name before it, or a private key. */
  private val SAYS_ONE = Regex("[:=]|PRIVATE")
  private val HOLDER = Regex("""\b(?:values|valuesObject|valuesContent|valuesTemplate|set|substitute|extraArgs)["']?\s*:""")

  /** The names ending with `key` that hold one: `apiKey`, `tls.key`, `ENCRYPTION_KEY`. */
  private val KEY = Regex("""(?i:(?:access|account|api|app|auth|client|consumer|cookie|deploy|encryption|hmac|jwt|license|master|private|secret|server|service|session|shared|signing|ssh|storage|webhook)[_.-]?key|\.key)$|[A-Z0-9]_KEY$""")

  private val PULL_SECRETS = Regex("""pull[_.-]?secrets?$""", RegexOption.IGNORE_CASE)

  /** What holds credentials by what each is for. `secrets` and `credentials` hold names and switches as often. */
  private val BY_USE = Regex("""passwords$|^tokens$|^api[_.-]?keys$""", RegexOption.IGNORE_CASE)
  private val WHERE = Regex("""[a-z](?:Name|Key|Ref|File|Path)$|[Ee]xisting""")

  /** What says where a credential comes from: a template, a variable. One with a text of its own, a default, is one in clear. */
  private val ELSEWHERE = Regex("""(?:\{\{[^\{\}"'`]*\}\})+|\$\{(?:env:)?[\w.]+\}""")

  private val WORD = Regex("""<hidden(?:, value (\d+))?>""")
  private val ANY_WORD = Regex("""<hidden(?:, [\w. ]*)?>""")
}

/**
 * What is written for a credential: the lines of a [block] without their indent, else the scalar
 * with its [quote]s if it has some. In a text that is itself a scalar it is as written there, with
 * the escapes of the quotes it is [within], the inner one first. A block whose lines are comments
 * is [commented], and has their marks.
 */
internal data class ChartToken(val text: String, val block: Boolean, val quote: Char? = null, val within: String = "", val commented: Boolean = false)

/**
 * A credential of a text, from [start] to [end]: its [value] without quotes, under the [names] that
 * say so, its own or that of what holds it. [flow] is within braces, [indent] that of the lines of a block.
 */
internal data class ChartSpot(
  val names: Set<String>,
  val start: Int,
  val end: Int,
  val token: ChartToken,
  val value: String,
  private val flow: Boolean,
  private val indent: String,
) {
  /** Whether a word is there in place of a credential. */
  val isWord: Boolean
    get() = InlineCredentials.isWord(value)

  /** [word] as it is written here. Within braces a value without quotes ends at a comma. */
  fun written(word: String): String {
    if (token.block) return indent + word
    val quote = (token.quote ?: if (flow) '"' else return word).let { QuotedText.coded(it, token.within) }
    return "$quote$word$quote"
  }

  /** Whether [other] is the same value here as where it was. */
  fun takes(other: ChartToken): Boolean =
    other.block == token.block && other.within == token.within && other.commented == token.commented && (!flow || other.quote != null || TEMPLATE.replace(other.text, "").none { it in ",[]{}" })

  /** What to write here for [other]. */
  fun unmasked(other: ChartToken): String =
    if (other.block && other.within.isEmpty() && !other.commented) other.text.split('\n').joinToString("\n") { if (it.isBlank()) it else indent + it } else other.text

  /** This one, of the text of a longer one, where it is in that: [by] characters further. */
  fun moved(by: Int): ChartSpot = copy(start = start + by, end = end + by)

  /** This one, of the text [said] writes, where it is in what is written, [raw], the quotes around it being [quote]s. */
  fun asWritten(said: QuotedText, raw: String, quote: Char): ChartSpot {
    val from = said.start(start)
    val to = said.end(end - 1)
    val lead = if (indent.isEmpty()) indent else raw.substring(from, said.start(start + indent.length))
    return copy(start = from, end = to, token = token.copy(text = raw.substring(from, to), within = token.within + quote), indent = lead)
  }

  private companion object {
    val TEMPLATE = Regex("""\{\{.*?\}\}""")
  }
}

/**
 * The credentials of a [text] of values, found line by line: such a text may be a template, have
 * anchors or be half typed, which a parser refuses, and what is around them has to stay as it is.
 * [kind] says what its lines are of.
 */
private class ChartLines(private val text: String, private val kind: LineSettings.Kind = LineSettings.Kind.TEXT) {
  private data class Line(val start: Int, val end: Int)

  /**
   * A key of [item] that starts at [column], for the items and the fields under it, each an item of
   * its list when [listed]; [whole] when all it holds is a credential, [byUse] when it is one by what
   * it is for, as its `value` is then.
   */
  private class Holder(val column: Int, val name: String, val whole: Boolean, val item: Item, val listed: Boolean = false, val byUse: Boolean = false) {
    /** The same key for an object in its list. */
    fun ofItem() = Holder(column, name, whole, item, listed = true)
  }

  /** The key [name] of [item], [above] being what holds it. */
  private fun held(column: Int, name: String, item: Item, above: Holder?) =
    Holder(column, name, whole = name == ChartValues.STRING_DATA || above?.whole == true, item, byUse = above != null && !above.listed && ChartValues.namesCredential(above.name, name))

  /** An object of the text whose keys start at [column], for one that has a `name` and a `value`, [inList] when it is an item of one; within braces, what they open, under [holder]. */
  private class Item(val column: Int, val holder: Holder? = null, val isList: Boolean = false, val inList: Boolean = false) {
    var name: Scalar? = null
    var value: Scalar? = null
    var isSecret = false

    /** What it has under `data`, by its name, until its kind says whether these are credentials. */
    val data = mutableListOf<Pair<String, Scalar>>()
  }

  /** The items and the keys that go on, the deepest last. */
  private class Open {
    val items = ArrayDeque<Item>()
    val holders = ArrayDeque<Holder>()

    /** Those that start further than [column] end there, and with [another] key at that column the one before it. */
    fun close(column: Int, another: Boolean) {
      while (items.isNotEmpty() && items.last().column > column) {
        val _ = items.removeLast()
      }
      while (holders.isNotEmpty() && holders.last().column.let { it > column || another && it == column }) {
        val _ = holders.removeLast()
      }
    }

    fun holder(column: Int): Holder? = holders.lastOrNull { it.column <= column }
  }

  private class Scalar(val start: Int, val end: Int, val token: ChartToken, val value: String, val flow: Boolean = false, val indent: String = "") {
    /** Whether the quote it starts with, if any, closes. */
    val isQuoted: Boolean
      get() = token.quote != null && token.text.length > 1 && token.text.last() == token.quote
  }

  /** A [spot], told by its text alone when [byText]. */
  private class Found(val spot: ChartSpot, val byText: Boolean)

  private val lines: List<Line> = buildList {
    var from = 0
    while (from <= text.length) {
      val to = text.indexOf('\n', from).let { if (it < 0) text.length else it }
      add(Line(from, to))
      from = to + 1
    }
  }
  private val found = mutableListOf<Found>()
  private val open = Open()

  /** Those of the lines that are comments. */
  private val commented = Open()

  /** Where the last value read whole ends, within braces or quotes: the lines before it are done. */
  private var past = 0

  /** In order, none within another: a key under a block that is a credential goes with it. */
  fun read(): List<ChartSpot> {
    lines.indices.forEach(::line)
    val spots =
      found
        .groupBy { it.spot.start to it.spot.end }
        .values
        .map { same -> Found(same.first().spot.copy(names = same.flatMapTo(mutableSetOf()) { it.spot.names }.let { if (it.size > 1) it - "value" else it }), same.all { it.byText }) }
        .sortedWith(compareBy({ it.spot.start }, { -it.spot.end }))
    val all = mutableListOf<ChartSpot>()
    for (one in spots) if ((all.isEmpty() || one.spot.start >= all.last().end) && !(one.byText && closer(one.spot, spots))) all += one.spot
    return all
  }

  /** Whether each private key within [spot], a longer text, is one of [spots] by itself. */
  private fun closer(spot: ChartSpot, spots: List<Found>): Boolean {
    val within = spots.map { it.spot }.filter { it !== spot && it.start >= spot.start && it.end <= spot.end }
    return ChartValues.PRIVATE_KEY.findAll(text.substring(spot.start, spot.end)).all { key -> within.any { spot.start + key.range.first in it.start until it.end } }
  }

  private fun line(i: Int) {
    val (start, end) = lines[i]
    if (start < past) return
    val said = text.substring(start, end)
    if (DOCUMENT.matches(said)) listOf(open, commented).forEach { it.close(-1, another = false) }
    val key = KEY.find(said)
    val match = key ?: MARKS.find(said)
    val mark = match?.groupValues?.get(1).orEmpty()
    val at = start + match?.value.orEmpty().length
    val comment = '#' in mark
    val within = if (comment) commented else open
    val dash = mark.indexOf('-')
    if (dash >= 0) within.close(dash, another = false)
    // A template is a value of its own, not braces, where a value stands.
    val opens = at < end && text[at] in "{[" && !(text.startsWith("{{", at) && (key != null || dash >= 0))
    val first = mark.length - mark.trimStart(' ').length
    if (key == null) {
      val holder = within.holder(if (dash >= 0) dash else mark.length - 1) ?: if (comment) open.holder(if (dash >= 0) first else first - 1) else null
      if (opens) return opened(at, end, if (dash >= 0) holder?.ofItem() else holder)
      val scalar = if (dash < 0) null else scalar(i, at, if (comment) i else under(i, mark.lastIndexOf('-')))
      if (scalar == null) {
        assigned(at, end)
        return braces(start, end)
      }
      take(Item(mark.length), null, scalar, holder)
      return inside(scalar, at)
    }
    val column = mark.length
    within.close(column, another = true)
    val item = within.items.lastOrNull()?.takeIf { it.column == column } ?: Item(column, inList = dash >= 0).also(within.items::addLast)
    val above = (within.holder(column - 1) ?: if (comment) open.holder(first - 1) else null).let { if (item.inList) it?.ofItem() else it }
    val name = key.groupValues[2].trim('"', '\'')
    val holder = held(column, name, item, above)
    if (opens) return opened(at, end, holder)
    within.holders.addLast(holder)
    val scalar = scalar(i, at, if (comment) i else under(i, column)) ?: (if (comment) commentedBlock(i, at, column) else null) ?: return remark(at)
    take(item, name, scalar, above)
    inside(scalar, at)
  }

  /** What is within a [scalar] whose value starts at [at], and in the comment that ends its line. The lines of one between quotes are done, whatever column they start at. */
  private fun inside(scalar: Scalar, at: Int) {
    contents(scalar)
    if (scalar.isQuoted && '\n' in scalar.token.text) past = scalar.end
    remark(if (scalar.token.block) at else scalar.end)
  }

  /** What is within a [scalar] on its own: a JSON, a `NAME=value`, or between quotes any text. The lines of a block are read as those around them. */
  private fun contents(scalar: Scalar) {
    val written = scalar.token.text
    val quote = scalar.token.quote
    if (scalar.token.block) return
    if (quote == null || !scalar.isQuoted) {
      if (!scalar.flow) assigned(scalar.start, scalar.end)
      return braces(scalar.start, scalar.end)
    }
    if (written.none { it in ":=" }) return
    val raw = written.substring(1, written.length - 1)
    val said = QuotedText(raw, quote)
    for (spot in ChartLines(said.text, kind).read()) found += Found(spot.asWritten(said, raw, quote).moved(scalar.start + 1), byText = false)
  }

  /** What is set from [start] on, up to [end] or the end of the line ([LineSettings]). */
  private fun assigned(start: Int, end: Int) {
    val line = text.substring(start, end).substringBefore('\n').trimEnd()
    for (set in LineSettings.credentials(line, kind)) inline(start + set.start, start + set.end)?.let { add(setOf(set.name), it) }
  }

  /** What is in the comment that ends the line of a value, read from [at] on: where it ends, or the mark of a block. */
  private fun remark(at: Int) {
    val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
    val from = (maxOf(at, 1) until end).firstOrNull { text[it] == '#' && text[it - 1] in " \t" } ?: return
    if (text.substring(at, from).any { it !in " \t|>+-0123456789" }) return
    for (spot in ChartLines(text.substring(from, end), kind).read()) found += Found(spot.moved(from), byText = false)
  }

  /** The block of a key at [column] of line [i] that is a comment: the comments under it that start further. Null when its value, at [at], is none. */
  private fun commentedBlock(i: Int, at: Int, column: Int): Scalar? {
    if (!BLOCK.matches(text.substring(at, lines[i].end))) return null
    var start: Int? = null
    var end = 0
    for (line in lines.drop(i + 1)) {
      val said = text.substring(line.start, line.end)
      val mark = MARKS.find(said)?.groupValues?.get(1).orEmpty()
      if ('#' !in mark) break
      if (said.all { it == '#' || it.isWhitespace() }) continue
      val first = mark.indexOf('-').let { if (it < 0) mark.length else it }
      if (first <= column) break
      if (start == null) start = line.start + first
      end = line.end
    }
    val from = start ?: return null
    val written = text.substring(from, end).trimEnd()
    return Scalar(from, from + written.length, ChartToken(written, block = true, commented = true), written)
  }

  /** What is within the braces or brackets opened at [at] under [holder], over as many lines as they take; on that line alone, up to [end], when they do not close. */
  private fun opened(at: Int, end: Int, holder: Holder?) {
    val before = found.size
    val closed = flow(at, text.length, holder)
    if (closed != null) {
      past = closed
      remark(closed)
    } else {
      found.subList(before, found.size).clear()
      braces(at, end, holder)
    }
  }

  /** What is within braces from [start] to [end]: a JSON in a value, or a line that is not YAML. */
  private fun braces(start: Int, end: Int, holder: Holder? = null) {
    var at = text.indexOf('{', start)
    while (at in start until end) at = flow(at, end, holder)?.let { text.indexOf('{', it) } ?: return
  }

  /** Reads what the brace or bracket at [start] opens under [holder], and gives where it ends; null when it does not before [end]. */
  private fun flow(start: Int, end: Int, holder: Holder?): Int? {
    val items = ArrayDeque<Item>()
    var key: String? = null
    var at = start
    while (at < end) {
      val c = text[at]
      val item = items.lastOrNull()
      val template = if (item != null && (key != null || item.isList) && text.startsWith("{{", at)) text.indexOf("}}", at).takeIf { it in 0 until end } else null
      when {
        template == null && (c == '{' || c == '[') -> {
          val above = if (item == null) holder else if (key == null) item.holder.let { if (item.isList) it?.ofItem() else it } else held(0, key, item, item.holder)
          items.addLast(Item(0, above, isList = c == '['))
        }
        c == '}' || c == ']' -> {
          val _ = items.removeLast()
          if (items.isEmpty()) return at + 1
        }
        c == ',' || c == ':' || c.isWhitespace() -> Unit
        c == '#' && text[at - 1].isWhitespace() -> at = text.indexOf('\n', at).takeIf { it in 0 until end } ?: end
        else -> {
          val to = if (template != null) plainEnd(template + 1, end) else if (c == '"' || c == '\'') QuotedText.closing(text, at, end) ?: end else plainEnd(at, end)
          val scalar = inline(at, to, flow = true)
          at = scalar?.end ?: end
          val next = (at until end).firstOrNull { !text[it].isWhitespace() }
          when {
            scalar == null || item == null -> Unit
            template == null && next != null && text[next] == ':' -> key = scalar.value
            else -> {
              if (key != null || item.isList) take(item, key, scalar, item.holder)
              contents(scalar)
            }
          }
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

  /**
   * Keeps [scalar], the value of [name] in [item] or an item of a list when that is null, under
   * [holder], when a name says it is a credential, or it is a private key; the `name` beside it too.
   */
  private fun take(item: Item, name: String?, scalar: Scalar, holder: Holder?) {
    if (!scalar.token.block && NONE.matches(scalar.token.text)) return
    val isWord = InlineCredentials.isWord(scalar.value)
    if (name == "kind" && scalar.value == ChartValues.SECRET) {
      item.isSecret = true
      for ((of, kept) in item.data) add(setOf(of), kept)
    }
    if (holder != null && name != null && holder.name == ChartValues.DATA && ChartValues.isOwn(scalar.value)) {
      if (holder.item.isSecret) add(setOf(name), scalar) else holder.item.data += name to scalar
    }
    if (holder?.whole == true) {
      if (isWord || ChartValues.isOwn(scalar.value)) add(setOf(name ?: holder.name), scalar)
      return
    }
    if (name == "name" && '\n' !in scalar.token.text) item.name = scalar
    if (name == "value") item.value = scalar
    val beside = item.name?.value?.takeIf { name == "value" }
    val names = buildMap<String, Boolean> {
      if (name != null) this[name] = ChartValues.isCredential(name)
      if (holder != null && (name == null || name == "value")) this[holder.name] = ChartValues.holdsCredentials(holder.name) || name != null && holder.byUse
      if (holder != null && name != null && !holder.listed && ChartValues.namesCredential(holder.name, name)) this[holder.name] = true
      if (beside != null) this[beside] = ContainerStart.secret(beside)
      // An argument within braces is hidden as a whole.
      val sets = scalar.flow && scalar.token.quote == null && LineSettings.credentials(scalar.value).any { !InlineCredentials.isWord(scalar.value.substring(it.start, it.end)) }
      if (sets) this[name ?: holder?.name.orEmpty()] = true
    }
    val telling = names.filterValues { it }.keys
    when {
      isWord -> add(names.keys, scalar)
      !ChartValues.isOwn(scalar.value) -> Unit
      telling.isNotEmpty() -> add(telling, scalar)
      ChartValues.isPrivateKey(scalar.value) -> add(names.keys, scalar, byText = true)
    }
    val value = item.value ?: return
    if (name == "name" && (InlineCredentials.isWord(value.value) || ContainerStart.secret(scalar.value) && ChartValues.isOwn(value.value))) add(setOf(scalar.value), value)
  }

  private fun add(names: Set<String>, scalar: Scalar, byText: Boolean = false) {
    found += Found(ChartSpot(names.ifEmpty { setOf("") }, scalar.start, scalar.end, scalar.token, scalar.value, scalar.flow, scalar.indent), byText)
  }

  /** The scalar that starts at [at] on line [i] and may go on to line [last]; null for a list or an object under it, or for nothing. */
  private fun scalar(i: Int, at: Int, last: Int): Scalar? {
    val end = lines[i].end
    val rest = text.substring(at, end)
    return when {
      BLOCK.matches(rest) -> if (last > i) block(i + 1, last) else null
      rest.isBlank() || rest[0] == '#' -> if (last > i && startsText(i + 1)) below(i + 1, last) else null
      rest[0] in "\"'" -> inline(at, quoted(at, if (last == i && '#' in text.substring(lines[i].start, at)) end else text.length) ?: end)
      else -> {
        val to = (i + 1..last).firstOrNull { startsWith(it, '#') }?.minus(1) ?: last
        inline(at, if (to > i) lines[to].end else at + (COMMENT.find(rest)?.range?.first ?: rest.length))
      }
    }
  }

  /** The value that is on the lines from [from] to [last], under its key. */
  private fun below(from: Int, last: Int): Scalar? {
    val at = (from..last).first { !isBlank(it) }.let { lines[it].start + indentOf(it) }
    val end = if (text[at] in "\"'") quoted(at, text.length) else null
    return if (end == null) block(from, last) else inline(at, end)
  }

  /** Where the quote opened at [at] closes, which may be on a line that starts at any column; null when it does not before [limit], or when more than a comment follows on that line. */
  private fun quoted(at: Int, limit: Int): Int? =
    QuotedText.closing(text, at, limit)?.takeIf { end -> TAIL.matches(text.substring(end, text.indexOf('\n', end).let { if (it < 0) text.length else it })) }

  private fun inline(start: Int, end: Int, flow: Boolean = false): Scalar? {
    val written = text.substring(start, end).trimEnd()
    if (written.isEmpty()) return null
    val quote = written.first().takeIf { it in "\"'" }
    val closed = quote != null && written.length > 1 && written.last() == quote
    return Scalar(start, start + written.length, ChartToken(written, block = false, quote), if (closed) written.substring(1, written.length - 1) else written, flow)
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

  private fun startsWith(i: Int, c: Char): Boolean = (lines[i].start until lines[i].end).firstOrNull { !text[it].isWhitespace() }?.let { text[it] == c } == true

  private fun isBlank(i: Int): Boolean = (lines[i].start until lines[i].end).all { text[it].isWhitespace() }

  private fun indentOf(i: Int): Int = (lines[i].start until lines[i].end).takeWhile { text[it] == ' ' }.size

  private companion object {
    private const val START = """^([ ]*(?:#+[ ]*)?(?:-[ ]+)*)"""

    /** The marks of a comment and of an item at the start of a line. */
    val MARKS = Regex(START)

    /** A key after them, up to its value: past its anchor and its type. */
    val KEY = Regex(START + """("[^"]+"|'[^']+'|[\w./-]+)[ ]*:(?=\s|$)[ \t]*(?:[&!]\S*(?:[ \t]+|$))*""")

    /** What starts another document: nothing before it goes on. */
    val DOCUMENT = Regex("""---(?:\s.*)?""")

    val BLOCK = Regex("""[|>][-+\d]{0,2}\s*(?:#.*)?""")
    val COMMENT = Regex("""\s+#""")

    /** What may follow a closed quote on its line. */
    val TAIL = Regex("""\s*(?:\s#.*)?""")

    /** What holds nothing of its own, without quotes: an alias, a null. */
    val NONE = Regex("""\*[\w./-]+|~|null""")
  }
}
