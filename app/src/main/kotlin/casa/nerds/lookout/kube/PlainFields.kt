package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The page of an object of a kind Lookout has no page for: what it holds, field by field, as the
 * page of a Talos resource lists its spec.
 */
object PlainFields {
  /**
   * The fields of [obj] as the page of its kind: those of its spec, or its own when it has some
   * next to a spec or none. Null when it holds nothing more than its metadata and its status.
   * A word stands for its credentials ([InlineCredentials]) and for the logins of addresses, but a
   * field with a row of its own, in a kind Lookout does not know, is hidden there until Show.
   */
  fun page(obj: JsonObject): KindPage? {
    val alone = obj["spec"] is JsonObject && (obj - TOLD).size == 1
    val unknown = NamedCredentials.isUnknown(obj)
    val own = JsonObject(LoginWords.hidden(ChartValues.hidden(InlineCredentials.replaced(obj) { path, value -> if (unknown && path.size == (if (alone) 2 else 1)) value else JsonPrimitive(YamlView.HIDDEN) })) - TOLD)
    val spec = own["spec"] as? JsonObject
    val rows = YamlFields.of(YamlView.plain(filled(if (alone && spec != null) spec else own))).map(::row)
    return if (rows.isEmpty()) null else KindPage(listTitle = txt(if (alone) R.string.object_spec else R.string.list_fields), values = rows, plain = true)
  }

  /** [fields] without those that say nothing. An empty object or list stays: an empty selector takes everything. */
  private fun filled(fields: JsonObject) = JsonObject(fields.filterValues { it != JsonNull && (it as? JsonPrimitive)?.content != "" })

  private fun row(field: YamlField): KeyValue {
    field.folded?.let { return it }
    val value = field.value.orEmpty()
    val lines = value.lines().size
    // The word that stands for a credential is no secret by itself. A text that has one among the rest can hold another.
    val hidden = !InlineCredentials.isWord(value) && ChartValues.isOwn(value) && (ChartValues.isCredential(field.key) || ChartValues.isPrivateKey(value))
    return KeyValue(field.key, value, detail = plural(R.plurals.page_bytes_lines, lines, value.toByteArray().size, lines), hidden = hidden)
  }

  /** What the page reads for its header, its state, its labels and its conditions. */
  private val TOLD = setOf("apiVersion", "kind", "metadata", "status")
}
