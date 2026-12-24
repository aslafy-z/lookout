package casa.nerds.lookout.kube

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.builtins.MapSerializer

/** What was read of an answer, [unread] items of which could not be. */
interface Partial {
  val unread: Int
}

/** The [items] of an answer that could be read, next to [unread] others that could not. */
class Kept<T>(private val items: List<T>, override val unread: Int) : AbstractList<T>(), RandomAccess, Partial {
  override val size: Int
    get() = items.size

  override fun get(index: Int): T = items[index]

  companion object {
    /** How many items of the answer [read] comes from could not be read; of a pair, its second is what was read. */
    fun unread(read: Any?): Int = ((if (read is Pair<*, *>) read.second else read) as? Partial)?.unread ?: 0

    /** [items] worked out of [from], with what could not be read of it. */
    fun <T> of(items: List<T>, from: List<List<*>>): List<T> = from.sumOf { unread(it) }.let { if (it == 0) items else Kept(items, it) }
  }
}

/**
 * Reads a JSON list item by item, so one that does not fit costs that item alone: the others
 * come as [Kept]. A list of which nothing fits fails as a whole, with what its first item says.
 */
@OptIn(ExperimentalSerializationApi::class)
class KeptItems<T>(private val item: KSerializer<T>) : KSerializer<List<T>> {
  private val whole = ListSerializer(item)

  override val descriptor: SerialDescriptor = SerialDescriptor("casa.nerds.lookout.Kept", whole.descriptor)

  override fun serialize(encoder: Encoder, value: List<T>) = whole.serialize(encoder, value)

  override fun deserialize(decoder: Decoder): List<T> {
    val json = (decoder as? JsonDecoder)?.json ?: return whole.deserialize(decoder)
    val items = ArrayList<T>()
    var unread = 0
    var first: IllegalArgumentException? = null
    val list = decoder.beginStructure(whole.descriptor)
    while (true) {
      val index = list.decodeElementIndex(whole.descriptor)
      if (index == CompositeDecoder.DECODE_DONE) break
      // An answer that is no JSON at all fails here, as a whole.
      val raw = list.decodeSerializableElement(whole.descriptor, index, JsonElement.serializer())
      try {
        items += json.decodeFromJsonElement(item, raw)
      } catch (e: IllegalArgumentException) {
        unread++
        if (first == null) first = e
      }
    }
    list.endStructure(whole.descriptor)
    if (items.isEmpty()) first?.let { throw it }
    return if (unread == 0) items else Kept(items, unread)
  }
}

/** Labels as a store or an Alertmanager answers them: one that holds no text (null, a list) is left out, the others stay. */
object Labels : KSerializer<Map<String, String>> {
  private val whole = MapSerializer(String.serializer(), String.serializer())

  override val descriptor: SerialDescriptor = whole.descriptor

  override fun serialize(encoder: Encoder, value: Map<String, String>) = whole.serialize(encoder, value)

  override fun deserialize(decoder: Decoder): Map<String, String> {
    if (decoder !is JsonDecoder) return whole.deserialize(decoder)
    val labels = decoder.decodeJsonElement() as? JsonObject ?: return emptyMap()
    return labels.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { k to it.content } }.toMap()
  }
}
