package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Which of its pods a workload replaces when its pod template changes, and how many at a time, as its controller counts them. */
object PodTurns {
  /** How many pods may be [missing] while they are replaced, and how many may run [onTop] of those wanted. */
  internal class Step(val missing: Int, val onTop: Int)

  /** What becomes of the pods of [workload]; null for a [kind] that replaces none, or when their number is not known. */
  fun of(kind: String, workload: JsonObject): Txt? {
    if (kind !in KubeWrites.RESTARTABLE) return null
    val type = strategy(kind, workload).text("type")
    val pods = wanted(kind, workload)
    return when {
      workload.text("spec", "paused") == "true" -> txt(R.string.write_turns_paused)
      type == "OnDelete" -> txt(R.string.write_turns_on_delete)
      pods == null -> null
      pods <= 0 -> txt(R.string.write_turns_none)
      // Of a Deployment, or of a StatefulSet since Kubernetes 1.38.
      type == "Recreate" -> plural(R.plurals.write_turns_all, pods, pods)
      else -> step(kind, workload, pods)?.let { fromPartition(kind, workload, pods, it) ?: rolling(pods, it) }
    }
  }

  /** What becomes of the pods of [live] once it is [edited], a text without its status; null when its pod template stays the same. */
  fun ofEdit(kind: String, live: JsonObject, edited: JsonObject): Txt? =
    if (live.at("spec", "template") == edited.at("spec", "template")) null else of(kind, JsonObject(edited + ("status" to (live["status"] ?: JsonObject(emptyMap())))))

  /**
   * How the rolling update of [workload] goes over its [pods]. A share of a Deployment is rounded down
   * for those that may be missing and up for those on top; a DaemonSet rounds both up. A StatefulSet
   * stops them one at a time, or as many as its `maxUnavailable` where the cluster has it.
   */
  internal fun step(kind: String, workload: JsonObject, pods: Int): Step? {
    val rolling = strategy(kind, workload).at("rollingUpdate")
    fun share(field: String, default: String, round: (Double) -> Double) = QuotaRoom.share(rolling.text(field) ?: default, pods, round)
    return when (kind) {
      "StatefulSet" -> Step((share("maxUnavailable", "1", ::floor) ?: return null).coerceAtLeast(1), 0)
      "DaemonSet" -> turn(share("maxUnavailable", "1", ::ceil), share("maxSurge", "0", ::ceil))
      else -> turn(share("maxUnavailable", QuotaRoom.SHARE, ::floor), share("maxSurge", QuotaRoom.SHARE, ::ceil))
    }
  }

  /** One pod may be missing when none may be and none may run on top: the update would not move. */
  private fun turn(missing: Int?, onTop: Int?): Step? = if (missing == null || onTop == null) null else Step(if (missing == 0 && onTop == 0) 1 else missing, onTop)

  private fun rolling(pods: Int, step: Step): Txt =
    when {
      step.missing >= pods -> plural(R.plurals.write_turns_all, pods, pods)
      pods == 1 -> txt(R.string.write_turns_new_first)
      else -> txt(R.string.write_turns, pods, minOf(step.missing + step.onTop, pods))
    }

  /** The pods of a StatefulSet its `partition` leaves to replace: those from that place up, counted from its first ordinal. Null without one. */
  private fun fromPartition(kind: String, workload: JsonObject, pods: Int, step: Step): Txt? {
    val partition = strategy(kind, workload).text("rollingUpdate", "partition")?.toIntOrNull()?.takeIf { kind == "StatefulSet" && it > 0 } ?: return null
    val first = workload.text("metadata", "name").orEmpty() + "-" + ((workload.text("spec", "ordinals", "start")?.toIntOrNull() ?: 0) + partition)
    val some = pods - partition
    return when {
      some <= 0 -> txt(R.string.write_turns_partition_none, first)
      some == 1 -> txt(R.string.write_turns_partition_one, pods, first)
      else -> txt(R.string.write_turns_partition, some, pods, first, minOf(step.missing, some))
    }
  }

  /** How many pods [workload] has: a DaemonSet has one for each node it is wanted on, which only its status tells. */
  private fun wanted(kind: String, workload: JsonObject): Int? = if (kind == "DaemonSet") workload.text("status", "desiredNumberScheduled")?.toIntOrNull() else QuotaRoom.replicas(workload)

  private fun strategy(kind: String, workload: JsonObject): JsonElement? = workload.at("spec", if (kind == "Deployment") "strategy" else "updateStrategy")
}
