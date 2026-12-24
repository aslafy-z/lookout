package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** The page of a VolumeAttachment: a volume on its way to a node, there, or on its way out. */
object VolumeAttachments {
  const val KIND = "VolumeAttachment"

  /**
   * Where the volume of [obj] is, with the last error of the driver, which it clears once it
   * attached or detached the volume. Null for an object that is no VolumeAttachment, which the
   * items of a list do not say: only its spec names an attacher and a node.
   */
  fun state(obj: JsonObject): ObjectState? {
    if (obj.text("spec", "attacher") == null || obj.text("spec", "nodeName") == null) return null
    val stays = obj.text("status", "detachError", "message")?.ifEmpty { null }
    val refused = obj.text("status", "attachError", "message")?.ifEmpty { null }
    return when {
      stays != null -> ObjectState(txt(R.string.state_not_detached), raw(stays), PageHealth.FAIL)
      obj.text("status", "attached") == "true" -> ObjectState(txt(R.string.state_attached), null, null)
      refused != null -> ObjectState(txt(R.string.state_not_attached), raw(refused), PageHealth.FAIL)
      else -> ObjectState(txt(R.string.state_attaching), null, PageHealth.PENDING)
    }
  }

  fun page(obj: JsonObject): KindPage {
    val state = state(obj)
    return KindPage(
      rows = listOfNotNull(obj.text("spec", "attacher")?.let { row(R.string.label_driver, it) }),
      headline = state?.headline,
      problem = state?.problem,
      health = state?.health,
      links =
        listOfNotNull(
          obj.text("spec", "source", "persistentVolumeName")?.let { txt(R.string.link_volume) to Ref("PersistentVolume", null, it) },
          obj.text("spec", "nodeName")?.let { txt(R.string.link_node) to Ref("Node", null, it) },
        ),
    )
  }
}
