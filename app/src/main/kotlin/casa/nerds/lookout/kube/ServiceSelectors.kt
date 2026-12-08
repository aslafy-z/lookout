package casa.nerds.lookout.kube

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A Service by the pods it sends traffic to: its name and its selector, empty when it has none. */
data class ServiceSelector(val name: String, val selector: Map<String, String>)

/**
 * The Services of a namespace from their Table lines, without the objects: the Selector column
 * prints `key=value` pairs joined by commas (neither a label key nor a value holds `,` or `=`),
 * or `<none>`. A server that does not serve Tables answers the plain list, which the Accept
 * header allows: its Services are read from their objects.
 */
object ServiceSelectors {
  fun parse(text: String): List<ServiceSelector> {
    val table = KubeClient.json.decodeFromString(Table.serializer(), text)
    if (table.columnDefinitions.isEmpty()) return table.items.mapNotNull { item -> item.metadata.name?.let { ServiceSelector(it, item.spec.selector) } }
    val columns = table.columnDefinitions.map { it.name.orEmpty() }
    val name = columns.indexOf("Name")
    val selector = columns.indexOf("Selector")
    return table.rows.mapNotNull { row ->
      fun cell(index: Int) = (row.cells.getOrNull(index) as? JsonPrimitive)?.contentOrNull
      val service = cell(name) ?: return@mapNotNull null
      ServiceSelector(service, selectorOf(cell(selector)))
    }
  }

  /** The names of the [services] whose selector [podLabels] satisfy; a Service without a selector picks no pod. */
  fun matching(services: List<ServiceSelector>, podLabels: Map<String, String>): List<String> =
    services.filter { s -> s.selector.isNotEmpty() && s.selector.all { podLabels[it.key] == it.value } }.map { it.name }

  private fun selectorOf(printed: String?): Map<String, String> =
    if (printed.isNullOrEmpty() || printed == "<none>") emptyMap()
    else printed.split(',').mapNotNull { pair -> pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

  @Serializable private class Table(val columnDefinitions: List<Column> = emptyList(), val rows: List<Row> = emptyList(), val items: List<Item> = emptyList())

  @Serializable private class Column(val name: String? = null)

  @Serializable private class Row(val cells: List<JsonElement> = emptyList())

  @Serializable private class Item(val metadata: Meta = Meta(), val spec: Spec = Spec())

  @Serializable private class Meta(val name: String? = null)

  @Serializable private class Spec(val selector: Map<String, String> = emptyMap())
}
