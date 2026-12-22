package casa.nerds.lookout.kube

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.MissingFieldException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encoding.AbstractDecoder
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule

/**
 * Gives a serializer the values of a [YamlTree], and tells the line and the path of the one that
 * does not fit ([YamlUnread]). A field the serializer does not know is left out; one written null
 * counts as not there when it has a default, as `users: null` of `kubectl config view`.
 */
@OptIn(ExperimentalSerializationApi::class)
internal open class YamlDecoder(protected var at: YamlTree, protected var path: String = "") : AbstractDecoder() {
  override val serializersModule: SerializersModule = EmptySerializersModule()

  /** The value at hand, without the tags written before it. */
  private val value: YamlTree
    get() = generateSequence(at) { (it as? YamlTree.Tagged)?.inner }.last()

  override fun <T> decodeSerializableValue(deserializer: DeserializationStrategy<T>): T {
    val from = at
    return try {
      super.decodeSerializableValue(deserializer)
    } catch (e: MissingFieldException) {
      val field = e.missingFields.first()
      throw YamlUnread(YamlUnread.Reason.MISSING, from.line, from.column, "Property '$field' is required but it is missing.", field, e)
    }
  }

  override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder {
    val node = value
    return when (descriptor.kind) {
      StructureKind.LIST -> Items(node as? YamlTree.Sequence ?: expected("a list"), path)
      StructureKind.MAP -> Entries(node as? YamlTree.Mapping ?: expected("a map"), path)
      else -> Fields(node as? YamlTree.Mapping ?: expected("an object"), path)
    }
  }

  override fun decodeElementIndex(descriptor: SerialDescriptor): Int = CompositeDecoder.DECODE_DONE

  override fun decodeNotNullMark(): Boolean = value !is YamlTree.Null

  override fun decodeString(): String = scalar()

  override fun decodeBoolean(): Boolean =
    when (val text = scalar()) {
      "true", "True", "TRUE" -> true
      "false", "False", "FALSE" -> false
      else -> unfit("Value '$text' is not a valid boolean, permitted choices are: true or false")
    }

  override fun decodeInt(): Int = whole(String::toIntOrNull, "integer")

  override fun decodeLong(): Long = whole(String::toLongOrNull, "long")

  override fun decodeDouble(): Double =
    when (val text = scalar()) {
      ".inf", ".Inf", ".INF" -> Double.POSITIVE_INFINITY
      "-.inf", "-.Inf", "-.INF" -> Double.NEGATIVE_INFINITY
      ".nan", ".NaN", ".NAN" -> Double.NaN
      else -> text.toDoubleOrNull() ?: unfit("Value '$text' is not a valid floating point value.")
    }

  override fun decodeFloat(): Float = decodeDouble().toFloat()

  override fun decodeEnum(enumDescriptor: SerialDescriptor): Int =
    scalar().let { text -> enumDescriptor.getElementIndex(text).takeIf { it != CompositeDecoder.UNKNOWN_NAME } ?: unfit("Value '$text' is not a valid option.") }

  private fun scalar(): String = (value as? YamlTree.Scalar)?.content ?: expected("a value")

  private fun <T : Any> whole(read: String.(Int) -> T?, name: String): T {
    val text = scalar()
    val sign = if (text.startsWith("-")) "-" else ""
    val digits = text.removePrefix("-")
    return when {
      digits.startsWith("0x") -> (sign + digits.drop(2)).read(16)
      digits.startsWith("0o") -> (sign + digits.drop(2)).read(8)
      else -> text.read(10)
    } ?: unfit("Value '$text' is not a valid $name value.")
  }

  private fun expected(what: String): Nothing =
    unfit(
      when (value) {
        is YamlTree.Null -> "Unexpected null or empty value for non-null field."
        is YamlTree.Mapping -> "Expected $what, but got a map"
        is YamlTree.Sequence -> "Expected $what, but got a list"
        else -> "Expected $what, but got a scalar value"
      }
    )

  private fun unfit(said: String): Nothing = throw YamlUnread(YamlUnread.Reason.FIELD, at.line, at.column, said, path.ifEmpty { "<root>" })

  private class Fields(private val map: YamlTree.Mapping, private val of: String) : YamlDecoder(map, of) {
    private var next = 0

    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
      while (next < map.entries.size) {
        val (key, value) = map.entries[next++]
        val index = descriptor.getElementIndex(key.content)
        if (index == CompositeDecoder.UNKNOWN_NAME) continue
        if (value is YamlTree.Null && descriptor.isElementOptional(index) && !descriptor.getElementDescriptor(index).isNullable) continue
        at = value
        path = of.child(key.content)
        return index
      }
      return CompositeDecoder.DECODE_DONE
    }
  }

  private class Items(private val list: YamlTree.Sequence, private val of: String) : YamlDecoder(list, of) {
    private var next = 0

    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
      if (next == list.items.size) return CompositeDecoder.DECODE_DONE
      at = list.items[next]
      path = "$of[$next]"
      return next++
    }
  }

  /** The keys and the values by turns, as a map is decoded. */
  private class Entries(private val map: YamlTree.Mapping, private val of: String) : YamlDecoder(map, of) {
    private var next = 0

    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
      val (key, value) = map.entries.getOrNull(next / 2) ?: return CompositeDecoder.DECODE_DONE
      at = if (next % 2 == 0) key else value
      path = of.child(key.content)
      return next++
    }
  }
}
