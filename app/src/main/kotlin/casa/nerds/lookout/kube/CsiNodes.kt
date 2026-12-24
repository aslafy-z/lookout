package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The page of a CSINode: the storage drivers of a node, and how many volumes each can attach there. */
object CsiNodes {
  const val GROUP = "storage.k8s.io"
  const val KIND = "CSINode"

  /** [attachments] are the VolumeAttachments of the cluster; null when they could not be read. */
  @Suppress("UNUSED_PARAMETER") fun page(obj: JsonObject, attachments: List<JsonObject>?): KindPage = KindPage()

  @Suppress("UNUSED_PARAMETER") suspend fun read(client: KubeClient, obj: JsonObject): KindPage = page(obj, null)
}
