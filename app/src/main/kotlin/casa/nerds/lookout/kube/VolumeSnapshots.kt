package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The pages of a VolumeSnapshot and of the VolumeSnapshotContent that holds it. */
object VolumeSnapshots {
  const val GROUP = "snapshot.storage.k8s.io"

  @Suppress("UNUSED_PARAMETER")
  fun snapshot(obj: JsonObject, now: Instant = Instant.now()): KindPage = KindPage()

  @Suppress("UNUSED_PARAMETER")
  fun content(obj: JsonObject): KindPage = KindPage()
}
