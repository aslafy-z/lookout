package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The revision a workload is at: its [number], and when it [came] when that is known. */
data class CurrentRevision(val number: Long, val came: Instant?)

/** The revisions of a workload that rolls out, as the objects that keep them tell: ReplicaSets for a Deployment, ControllerRevisions for a StatefulSet or a DaemonSet. */
object Revisions {

  /** The revision [workload] of [kind] is at, from the [holders] of its namespace; null when it cannot be told. */
  fun current(kind: String, workload: JsonObject, holders: List<JsonObject>): CurrentRevision? =
    (if (kind == "Deployment") WorkloadWrites.revision(workload) else WorkloadWrites.history(kind, workload, holders)?.first)?.let { CurrentRevision(it, null) }
}
