package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The page of a VolumeAttachment: a volume on its way to a node, there, or on its way out. */
object VolumeAttachments {
  const val KIND = "VolumeAttachment"

  @Suppress("UNUSED_PARAMETER")
  fun state(obj: JsonObject): ObjectState? = null

  @Suppress("UNUSED_PARAMETER")
  fun page(obj: JsonObject): KindPage = KindPage()
}
