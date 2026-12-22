package casa.nerds.lookout.kube

import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.MalformedYamlException
import com.charleskorn.kaml.MissingRequiredPropertyException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.charleskorn.kaml.YamlScalar
import com.charleskorn.kaml.YamlTaggedNode
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy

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

  data class Scalar(val content: String, override val line: Int, override val column: Int) : YamlTree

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
    private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false))

    /** [text] as a tree; a [YamlUnread] says why it is none. A text that nests too deep overflows the stack. */
    fun parse(text: String): YamlTree = told { of(yaml.parseToYamlNode(text)) }

    /** [text] decoded with [serializer], fields it does not know left out, and its tree. Fails as [parse] does, and on a field that does not fit. */
    fun <T> decode(text: String, serializer: DeserializationStrategy<T>): Pair<T, YamlTree> = told {
      val node = yaml.parseToYamlNode(text)
      yaml.decodeFromYamlNode(serializer, node) to of(node)
    }

    /** [value] as YAML. */
    fun <T> encode(serializer: SerializationStrategy<T>, value: T): String = yaml.encodeToString(serializer, value)

    private fun <T> told(read: () -> T): T =
      try {
        read()
      } catch (e: EmptyYamlDocumentException) {
        throw YamlUnread(YamlUnread.Reason.EMPTY, e.line, e.column, e.message, cause = e)
      } catch (e: MalformedYamlException) {
        throw YamlUnread(YamlUnread.Reason.SYNTAX, e.line, e.column, e.message, cause = e)
      } catch (e: YamlException) {
        // A missing field of an entry in a list comes wrapped in the failure of that entry.
        val missing = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<MissingRequiredPropertyException>().firstOrNull()
        if (missing != null) throw YamlUnread(YamlUnread.Reason.MISSING, e.line, e.column, missing.message, missing.propertyName, e)
        throw YamlUnread(YamlUnread.Reason.FIELD, e.line, e.column, e.message, e.path.toHumanReadableString(), e)
      } catch (e: Exception) {
        // What the parser under the library throws: an unsupported %YAML version, a text over its size limit.
        throw YamlUnread(YamlUnread.Reason.OTHER, null, null, e.message?.ifEmpty { null } ?: e.javaClass.name, cause = e)
      }

    private fun of(node: YamlNode): YamlTree {
      val line = node.location.line
      val column = node.location.column
      return when (node) {
        is YamlScalar -> Scalar(node.content, line, column)
        is YamlNull -> Null(line, column)
        is YamlList -> Sequence(node.items.map(::of), line, column)
        is YamlMap -> Mapping(node.entries.map { (key, value) -> Scalar(key.content, key.location.line, key.location.column) to of(value) }, line, column)
        is YamlTaggedNode -> Tagged(node.tag, of(node.innerNode), line, column)
      }
    }
  }
}

/**
 * Why a YAML text could not be read: its [reason], where when that is known, and what the parser
 * [said]. [field] is the field missing, or the path of the one that does not fit.
 */
class YamlUnread(val reason: Reason, val line: Int?, val column: Int?, val said: String, val field: String? = null, cause: Throwable) : Exception(said, cause) {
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
