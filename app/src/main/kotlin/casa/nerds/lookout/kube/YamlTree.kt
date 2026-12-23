package casa.nerds.lookout.kube

import it.krzeminski.snakeyaml.engine.kmp.api.LoadSettings
import it.krzeminski.snakeyaml.engine.kmp.events.CollectionStartEvent
import it.krzeminski.snakeyaml.engine.kmp.events.Event
import it.krzeminski.snakeyaml.engine.kmp.events.NodeEvent
import it.krzeminski.snakeyaml.engine.kmp.events.ScalarEvent
import it.krzeminski.snakeyaml.engine.kmp.exceptions.MarkedYamlEngineException
import it.krzeminski.snakeyaml.engine.kmp.parser.ParserImpl
import it.krzeminski.snakeyaml.engine.kmp.scanner.StreamReader
import kotlinx.serialization.DeserializationStrategy

/**
 * A YAML text as a tree that keeps where each node is, [line] and [column] counted from 1. A
 * scalar is its text: YAML does not tell a word from a number or a boolean, its reader does.
 *
 * This file alone knows the library that parses YAML: every kubeconfig, talosconfig, edit and
 * Talos resource is read through it.
 */
sealed interface YamlTree {
  val line: Int
  val column: Int

  /** [plain] is without quotes and not a block: only then may its text be a number or a boolean. */
  data class Scalar(val content: String, override val line: Int, override val column: Int, val plain: Boolean = true) : YamlTree

  data class Null(override val line: Int, override val column: Int) : YamlTree

  data class Sequence(val items: List<YamlTree>, override val line: Int, override val column: Int) : YamlTree

  /** The [entries] in the order they are written. */
  data class Mapping(val entries: List<Pair<Scalar, YamlTree>>, override val line: Int, override val column: Int) : YamlTree {
    /** The value of [key], null when it is not there. */
    operator fun get(key: String): YamlTree? = entries.firstOrNull { it.first.content == key }?.second

    /** The key [key] itself, for its place. */
    fun key(key: String): Scalar? = entries.firstOrNull { it.first.content == key }?.first

    /** The text of the scalar at [key], null when it is absent or something else. */
    fun text(key: String): String? = (get(key) as? Scalar)?.content
  }

  /** [inner] after a tag written before it, such as `!!str`. */
  data class Tagged(val tag: String, val inner: YamlTree, override val line: Int, override val column: Int) : YamlTree

  companion object {
    private val SETTINGS = LoadSettings()

    /** [text] as a tree; a [YamlUnread] says why it is none. A text that nests too deep overflows the stack. */
    fun parse(text: String): YamlTree =
      try {
        YamlEvents(ParserImpl(SETTINGS, StreamReader(SETTINGS, text))).document()
      } catch (e: YamlUnread) {
        throw e
      } catch (e: MarkedYamlEngineException) {
        val at = e.problemMark ?: e.contextMark
        // The sentence for what was being read, then the one for the problem. The parser's own message quotes the text, keys included.
        throw YamlUnread(YamlUnread.Reason.SYNTAX, at?.line?.plus(1), at?.column?.plus(1), listOfNotNull(e.context.takeIf { e.contextMark != null }, hinted(e.problem)).joinToString("\n"), cause = e)
      } catch (e: Exception) {
        // An unsupported %YAML version, a text over the parser's size limit.
        throw YamlUnread(YamlUnread.Reason.OTHER, null, null, e.message?.ifEmpty { null } ?: e.javaClass.name, cause = e)
      }

    /** [text] decoded with [serializer], fields it does not know left out, and its tree. Fails as [parse] does, and on a field that does not fit. */
    fun <T> decode(text: String, serializer: DeserializationStrategy<T>): Pair<T, YamlTree> = parse(text).let { YamlDecoder(it).decodeSerializableValue(serializer) to it }

    /** What a wrong indentation makes the parser say, with what to look at. */
    private val INDENTATION = setOf("mapping values are not allowed here", "expected <block end>, but found '<block sequence start>'", "expected <block end>, but found '<block mapping start>'", "expected '<document start>', but found '<block mapping start>'")

    private fun hinted(said: String): String {
      // The parser names a line break it did not expect by the character itself.
      val problem = said.split(Regex("\\s+")).joinToString(" ")
      return if (problem in INDENTATION) "$problem (is the indentation level of this line or a line nearby incorrect?)" else problem
    }
  }
}

/** The tree the parser's [events] tell of, one document and no more. An anchor or an alias is refused: a few lines of them can stand for a tree without end. */
private class YamlEvents(private val events: Iterator<Event>) {

  fun document(): YamlTree {
    expect(events.next(), Event.ID.StreamStart)
    val start = events.next()
    if (start.eventId == Event.ID.StreamEnd) throw YamlUnread(YamlUnread.Reason.EMPTY, 1, 1, "The YAML document is empty.")
    expect(start, Event.ID.DocumentStart)
    val root = node(events.next(), "")
    expect(events.next(), Event.ID.DocumentEnd)
    expect(events.next(), Event.ID.StreamEnd)
    return root
  }

  /** The node that starts with [event], at [path]. */
  private fun node(event: Event, path: String): YamlTree {
    val line = event.line
    val column = event.column
    if (event.eventId == Event.ID.Alias) throw anchored(event, path)
    val node =
      when (event.eventId) {
        Event.ID.Scalar -> (event as ScalarEvent).let { if (it.plain && it.value in NULLS) YamlTree.Null(line, column) else YamlTree.Scalar(it.value, line, column, it.plain) }
        Event.ID.SequenceStart -> YamlTree.Sequence(sequence(path), line, column)
        Event.ID.MappingStart -> YamlTree.Mapping(mapping(path), line, column)
        else -> throw syntax("Unexpected ${event.eventId}", event)
      }
    if ((event as NodeEvent).anchor != null) throw anchored(event, path)
    val tag = if (event is ScalarEvent) event.tag else (event as CollectionStartEvent).tag
    return if (tag == null) node else YamlTree.Tagged(tag, node, line, column)
  }

  private fun sequence(path: String): List<YamlTree> = buildList {
    while (true) {
      val event = events.next()
      if (event.eventId == Event.ID.SequenceEnd) return@buildList
      add(node(event, "$path[$size]"))
    }
  }

  private fun mapping(path: String): List<Pair<YamlTree.Scalar, YamlTree>> {
    val entries = LinkedHashMap<String, Pair<YamlTree.Scalar, YamlTree>>()
    var again: YamlUnread? = null
    while (true) {
      val event = events.next()
      if (event.eventId == Event.ID.MappingEnd) break
      val key = key(event)
      val at = path.child(key.content)
      val value = node(events.next(), at)
      val first = entries.putIfAbsent(key.content, key to value)?.first ?: continue
      again = again ?: YamlUnread(YamlUnread.Reason.FIELD, key.line, key.column, "Duplicate key '${key.content}'. It was previously given at line ${first.line}, column ${first.column}.", at)
    }
    // Told once the mapping is read whole: a text that is no YAML further down says so first.
    again?.let { throw it }
    return entries.values.toList()
  }

  private fun key(event: Event): YamlTree.Scalar {
    if (event !is ScalarEvent || event.tag != null || event.plain && (event.value == "null" || event.value == "~"))
      throw syntax("Property name must not be a list, map, null or tagged value. (To use 'null' as a property name, enclose it in quotes.)", event)
    return YamlTree.Scalar(event.value, event.line, event.column, event.plain)
  }

  private fun expect(event: Event, id: Event.ID) {
    if (event.eventId != id) throw syntax("Unexpected ${event.eventId}, expected $id", event)
  }

  private fun syntax(said: String, event: Event) = YamlUnread(YamlUnread.Reason.SYNTAX, event.line, event.column, said)

  private fun anchored(event: Event, path: String) = YamlUnread(YamlUnread.Reason.FIELD, event.line, event.column, "Parsing anchors and aliases is disabled.", path)

  private val Event.line: Int
    get() = startMark!!.line + 1

  private val Event.column: Int
    get() = startMark!!.column + 1

  private companion object {
    /** What a plain scalar holds when it says null. */
    val NULLS = setOf("", "~", "null")
  }
}

/** This path, a field [name] further. */
internal fun String.child(name: String): String = if (isEmpty()) name else "$this.$name"

/**
 * Why a YAML text could not be read: its [reason], where when that is known, and what the parser
 * [said]. [field] is the field missing, or the path of the one that does not fit.
 */
class YamlUnread(val reason: Reason, val line: Int?, val column: Int?, val said: String, val field: String? = null, cause: Throwable? = null) : Exception(said, cause) {
  enum class Reason {
    EMPTY,
    SYNTAX,

    /** A field the reader needs is not there. */
    MISSING,

    /** A field that does not fit, or one written twice. */
    FIELD,

    /** The parser stopped without saying where. */
    OTHER,
  }
}
