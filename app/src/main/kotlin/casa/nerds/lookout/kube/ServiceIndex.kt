package casa.nerds.lookout.kube

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The Services of the search index, with the addresses they answer on: their metadata and the
 * Cluster-IP and External-IP columns of their Table lines, without the objects. A server that does
 * not serve Tables answers the plain list, which the Accept header allows: the addresses are then
 * read from the objects.
 */
internal object ServiceIndex {
  const val QUERY = "?includeObject=Metadata&resourceVersion=0"

  /** An address, not what a column says without one (`None`, `<pending>`), nor the name an ExternalName stands for. */
  private val ADDRESS = Regex("""\d{1,3}(\.\d{1,3}){3}|[0-9a-fA-F.]*:[0-9a-fA-F:.]*""")

  fun parse(text: String): List<IndexedObject> {
    val table = KubeClient.json.decodeFromString(Table.serializer(), text)
    val columns = table.columnDefinitions.map { it.name.orEmpty() }
    val told = listOf("Cluster-IP", "External-IP").map(columns::indexOf)
    val rows = table.rows.mapNotNull { row -> row.source?.let { source -> indexed(source.metadata, told.flatMap { at -> (row.cells.getOrNull(at) as? JsonPrimitive)?.contentOrNull.orEmpty().split(',') }) } }
    return rows + table.items.map { service -> indexed(service.metadata, listOfNotNull(service.spec.clusterIP) + service.spec.clusterIPs + service.spec.externalIPs + service.status.loadBalancer.ingress.mapNotNull { it.ip }) }
  }

  private fun indexed(meta: PodMeta, addresses: List<String>) =
    IndexedObject("Service", meta.namespace, meta.name, meta.labels, addresses = addresses.map(String::trim).filter(ADDRESS::matches).distinct(), uid = meta.uid, owners = meta.ownerReferences.map { it.uid })

  @Serializable private class Table(val columnDefinitions: List<Column> = emptyList(), val rows: List<Row> = emptyList(), val items: List<Item> = emptyList())

  @Serializable private class Column(val name: String? = null)

  @Serializable private class Row(val cells: List<JsonElement> = emptyList(), @SerialName("object") val source: Source? = null)

  @Serializable private class Source(val metadata: PodMeta = PodMeta())

  @Serializable private class Item(val metadata: PodMeta = PodMeta(), val spec: Spec = Spec(), val status: Status = Status())

  @Serializable private class Spec(val clusterIP: String? = null, val clusterIPs: List<String> = emptyList(), val externalIPs: List<String> = emptyList())

  @Serializable private class Status(val loadBalancer: Balancer = Balancer())

  @Serializable private class Balancer(val ingress: List<Ingress> = emptyList())

  @Serializable private class Ingress(val ip: String? = null)
}
