package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.io.IOException
import kotlinx.serialization.json.JsonObject

/** The page of a CSINode: the storage drivers of a node, and how many volumes each can attach there. */
object CsiNodes {
  const val GROUP = "storage.k8s.io"
  const val KIND = "CSINode"

  private val ATTACHMENTS = KubeClient.collection("/apis/$GROUP/v1", "volumeattachments", null)

  /** [attachments] are the VolumeAttachments of the cluster; null when they could not be read. */
  fun page(obj: JsonObject, attachments: List<JsonObject>?): KindPage {
    val node = obj.text("metadata", "name")
    val held =
      attachments
        .orEmpty()
        .filter { it.text("spec", "nodeName") == node && it.text("status", "attached") == "true" }
        .groupingBy { it.text("spec", "attacher") }
        .eachCount()
    return KindPage(
      listTitle = txt(R.string.list_storage_drivers),
      entries =
        obj.list("spec", "drivers").map { driver ->
          val name = driver.text("name").orEmpty()
          val count = held[name] ?: 0
          val most = driver.text("allocatable", "count")?.toIntOrNull()
          val topology = driver.list("topologyKeys").mapNotNull { it.text() }
          Entry(
            name,
            said(count, most),
            facts = listOfNotNull(topology.takeIf { it.isNotEmpty() }?.let { row(R.string.label_topology, it.joinToString()) }),
            look = most != null && count >= most,
          )
        },
      empty = txt(R.string.csi_node_no_driver),
    )
  }

  private fun said(held: Int, most: Int?): Txt? =
    when {
      held > 0 && most != null -> txt(R.string.csi_node_attached_of, held, most)
      held > 0 -> plural(R.plurals.csi_node_attached, held, held)
      most != null -> plural(R.plurals.csi_node_most, most, most)
      else -> null
    }

  /** [page] with what is attached to the node, from one list of the VolumeAttachments. */
  suspend fun read(client: KubeClient, obj: JsonObject): KindPage =
    page(
      obj,
      try {
        client.raw(ATTACHMENTS).list("items").mapNotNull { it as? JsonObject }
      } catch (_: IOException) {
        null
      },
    )
}
