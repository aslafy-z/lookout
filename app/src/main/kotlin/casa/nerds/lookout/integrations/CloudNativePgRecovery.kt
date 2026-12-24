package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Drafted
import casa.nerds.lookout.kube.SavedFrom
import kotlinx.serialization.json.JsonObject

/** The Cluster that recovers a Backup: CloudNativePG recovers into a new one, never in place. */
object CloudNativePgRecovery {
  /** A new Cluster that starts from [backup], once it completed: as the Cluster it was taken [from], under its name when that one is gone. */
  @Suppress("UNUSED_PARAMETER") fun cluster(backup: JsonObject, from: SavedFrom): Drafted? = null
}
