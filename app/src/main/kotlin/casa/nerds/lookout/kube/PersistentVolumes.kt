package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The page of a PersistentVolume. */
object PersistentVolumes {
  /** What [volume] holds, where it is and what becomes of it when its claim is deleted. */
  @Suppress("UNUSED_PARAMETER") fun page(volume: JsonObject): KindPage = KindPage()
}
