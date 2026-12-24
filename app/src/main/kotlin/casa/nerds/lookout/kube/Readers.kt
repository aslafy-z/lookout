package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The workloads whose pods read a ConfigMap or a Secret, and whether a change of it has reached them. */
object Readers {
  @Suppress("UNUSED_PARAMETER") fun list(obj: JsonObject, kind: String, pods: List<JsonObject>): EntryList? = null
}
