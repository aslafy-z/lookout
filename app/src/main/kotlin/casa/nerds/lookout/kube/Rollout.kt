package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.saidFailure
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Where the rollout of a workload stands. [COMPLETE] is also a workload that rolls nothing. */
enum class RolloutPhase {
  RUNNING,
  PAUSED,

  /** The Deployment gave up waiting for its new pods (`ProgressDeadlineExceeded`). */
  FAILED,
  COMPLETE,
}

/**
 * One side of a rollout: the pods of a ReplicaSet or of a revision, or a count of the whole.
 * [name] is the cluster's (a ReplicaSet, a revision); [target] opens it when it is an object. [detail]
 * is null where the summary of the rollout counts the same pods.
 */
data class RolloutSide(val label: Txt, val name: String?, val detail: Txt?, val target: Ref? = null)

/**
 * The rollout of a Deployment, a StatefulSet or a DaemonSet, read from its JSON: [summary] and
 * [done] of [total] are how far it is ([total] null while the controller has not picked up the
 * spec, [summary] while every pod is a new one, which the headline of the page counts), [sides] the new pods against the old ones, [notes] what holds it, and [said] what its
 * conditions say when it is not as expected.
 */
data class Rollout(
  val phase: RolloutPhase,
  val summary: Txt?,
  val done: Int,
  val total: Int?,
  val sides: List<RolloutSide> = emptyList(),
  val notes: List<Txt> = emptyList(),
  val said: Txt? = null,
  /** Every pod is updated and some are not available yet: the end of a rollout that has no condition to tell it. */
  val settling: Boolean = false,
  /** Why a failed rollout stopped, told in the block: [said] cut under Lookout's words, whole in the details. */
  val failure: Notice? = null,
  /** A pod of the revision it brings fails ([RolloutPods]). */
  val failing: Boolean = false,
  /** What a person has to do for it to go on ([RolloutPods]). */
  val care: Txt? = null,
) {
  /** There is something to show: a rollout under way, held or failed. */
  val running: Boolean
    get() = phase != RolloutPhase.COMPLETE

  /** What a block that follows the rollout says of it: one whose last pods are not available yet still rolls out. */
  val told: RolloutPhase
    get() = if (settling) RolloutPhase.RUNNING else phase

  /** How much of it is done, 0 to 1; null while that is not known. */
  val fraction: Float?
    get() = total?.let { if (it <= 0) 1f else (done.toFloat() / it).coerceIn(0f, 1f) }
}

object Rollouts {

  /** The kinds that roll their pods out. */
  val KINDS = setOf("Deployment", "StatefulSet", "DaemonSet")

  /** The rollout of [obj], of [kind]; [replicaSets] are those of a Deployment's namespace. Null for a kind without rollouts. */
  fun of(kind: String, obj: JsonObject, replicaSets: List<JsonObject> = emptyList()): Rollout? =
    when (kind) {
      "Deployment" -> deployment(obj, replicaSets)
      "StatefulSet" -> statefulSet(obj)
      "DaemonSet" -> daemonSet(obj)
      else -> null
    }

  private fun deployment(obj: JsonObject, replicaSets: List<JsonObject>): Rollout {
    val namespace = obj.text("metadata", "namespace")
    val desired = obj.int("spec", "replicas") ?: 1
    val updated = obj.int("status", "updatedReplicas") ?: 0
    val observed = observed(obj)
    val uid = obj.text("metadata", "uid")
    val revision = obj.text("metadata", "annotations", WorkloadWrites.REVISION)
    val owned = replicaSets.filter { rs -> uid != null && (rs.at("metadata", "ownerReferences") as? JsonArray).orEmpty().any { it.text("uid") == uid } }
    val new = owned.firstOrNull { revision != null && it.text("metadata", "annotations", WorkloadWrites.REVISION) == revision }
    val old = owned.filter { it !== new && (it.int("status", "replicas") ?: 0) > 0 }.sortedByDescending { it.text("metadata", "annotations", WorkloadWrites.REVISION)?.toLongOrNull() }
    val conditions = (obj.at("status", "conditions") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val progressing = conditions.firstOrNull { it.text("type") == "Progressing" }
    val reason = progressing?.text("reason")
    val rolling = !observed || updated < desired || old.isNotEmpty() || (obj.int("status", "replicas") ?: 0) > updated || (progressing != null && reason != "NewReplicaSetAvailable")
    val phase =
      when {
        reason == "ProgressDeadlineExceeded" -> RolloutPhase.FAILED
        obj.text("spec", "paused") == "true" -> RolloutPhase.PAUSED
        rolling -> RolloutPhase.RUNNING
        else -> RolloutPhase.COMPLETE
      }
    val ready = (new?.int("status", "readyReplicas") ?: if (new == null) updated else 0).coerceAtMost(desired)
    fun side(label: Int, rs: JsonObject, of: Int, counted: Boolean = false): RolloutSide? {
      val name = rs.text("metadata", "name") ?: return null
      return RolloutSide(txt(label), name, if (counted) null else txt(R.string.object_ready_of, rs.int("status", "readyReplicas") ?: 0, of), Ref("ReplicaSet", namespace, name))
    }
    // What is as expected says nothing: a condition speaks when it is not True, and pausing is the title of the block.
    val telling =
      conditions
        .filter { c ->
          when (c.text("type")) {
            "Progressing" -> c.text("status") != "True" && c.text("reason") !in PAUSE_REASONS
            "Available" -> c.text("status") == "False"
            "ReplicaFailure" -> c.text("status") == "True"
            else -> false
          }
        }
        .sortedBy { if (it.text("type") == "Progressing") 0 else 1 }
    fun words(c: JsonObject): Txt? = listOfNotNull(c.text("reason"), c.text("message")).joinToString(": ").ifEmpty { null }?.let(::raw)
    val said = telling.mapNotNull(::words).takeIf { it.isNotEmpty() }?.joined("\n")
    // A Deployment fails a rollout only past its progress deadline, 10 min unless its spec says.
    val deadline = Duration.ofSeconds((obj.int("spec", "progressDeadlineSeconds") ?: 600).toLong())
    // The title is what the condition of the deadline says: under it comes only why no pod is made. Every condition is in its details.
    val refused = telling.firstOrNull { it.text("type") == "ReplicaFailure" }?.let { c -> c.text("message")?.ifEmpty { null }?.let { raw(Replicas.cause(it)) } ?: words(c) }
    val failure = said?.takeIf { phase == RolloutPhase.FAILED }?.let { saidFailure(txt(R.string.rollout_deadline, ObjectFacts.age(deadline)), it, body = refused, scope = Scope.SECTION) }
    return Rollout(
      phase,
      txt(R.string.rollout_new_ready, ready, desired).takeUnless { observed && old.isEmpty() && (obj.int("status", "replicas") ?: 0) <= updated },
      ready,
      desired.takeIf { observed },
      listOfNotNull(new?.let { rs -> (rs.int("spec", "replicas") ?: 0).let { side(R.string.rollout_side_new, rs, it, counted = old.isEmpty() && it == desired) } }) + old.mapNotNull { side(R.string.rollout_side_old, it, it.int("status", "replicas") ?: 0) },
      listOfNotNull(txt(R.string.rollout_not_observed).takeIf { !observed }, new?.let { uncounted(obj, it.int("status", "readyReplicas"), it.int("status", "availableReplicas")) }),
      said,
      failure = failure,
    )
  }

  private fun statefulSet(obj: JsonObject): Rollout {
    val desired = obj.int("spec", "replicas") ?: 1
    val strategy = obj.at("spec", "updateStrategy")
    val onDelete = strategy?.text("type") == "OnDelete"
    val partition = if (onDelete) 0 else strategy?.int("rollingUpdate", "partition") ?: 0
    // The pods a rollout reaches: those at or above the partition.
    val reach = (desired - partition).coerceAtLeast(0)
    val updated = obj.int("status", "updatedReplicas") ?: 0
    val current = obj.text("status", "currentRevision")
    val update = obj.text("status", "updateRevision")
    val observed = observed(obj)
    // Under OnDelete the controller never makes the update revision the current one: the pods on it tell when it is done.
    val differ = current != null && update != null && current != update && !(onDelete && updated >= reach)
    val rolling = !observed || updated < reach || (differ && partition == 0)
    return Rollout(
      if (rolling) RolloutPhase.RUNNING else RolloutPhase.COMPLETE,
      txt(R.string.rollout_updated, updated.coerceAtMost(reach), reach),
      updated.coerceAtMost(reach),
      reach.takeIf { observed },
      listOfNotNull(
        update?.let { RolloutSide(txt(R.string.rollout_side_update), it, plural(R.plurals.fleet_pods, updated, updated)) },
        current?.takeIf { differ }?.let { RolloutSide(txt(R.string.rollout_side_current), it, (obj.int("status", "currentReplicas") ?: 0).let { n -> plural(R.plurals.fleet_pods, n, n) }) },
      ),
      listOfNotNull(
        txt(R.string.rollout_not_observed).takeIf { !observed },
        txt(R.string.rollout_partition, partition).takeIf { partition > 0 },
        txt(R.string.rollout_on_delete).takeIf { onDelete },
        uncounted(obj, obj.int("status", "readyReplicas"), obj.int("status", "availableReplicas")),
      ),
    )
  }

  private fun daemonSet(obj: JsonObject): Rollout {
    val desired = obj.int("status", "desiredNumberScheduled") ?: 0
    val updated = obj.int("status", "updatedNumberScheduled") ?: 0
    val available = obj.int("status", "numberAvailable") ?: 0
    val observed = observed(obj)
    val rolling = !observed || updated < desired
    return Rollout(
      if (rolling) RolloutPhase.RUNNING else RolloutPhase.COMPLETE,
      txt(R.string.rollout_updated, updated.coerceAtMost(desired), desired),
      updated.coerceAtMost(desired),
      desired.takeIf { observed },
      listOf(RolloutSide(txt(R.string.rollout_side_available), null, txt(R.string.rollout_count_of, available, desired))),
      listOfNotNull(
        txt(R.string.rollout_not_observed).takeIf { !observed },
        txt(R.string.rollout_on_delete).takeIf { obj.text("spec", "updateStrategy", "type") == "OnDelete" },
        uncounted(obj, obj.int("status", "numberReady"), available),
      ),
      settling = !rolling && available < desired,
    )
  }

  /** Why a rollout waits while pods are [ready] and not all [available]: [obj] asks each to stay ready for a while first. */
  private fun uncounted(obj: JsonObject, ready: Int?, available: Int?): Txt? {
    val asked = obj.int("spec", "minReadySeconds")?.takeIf { it > 0 && (available ?: 0) < (ready ?: 0) } ?: return null
    return txt(R.string.rollout_min_ready, ObjectFacts.age(Duration.ofSeconds(asked.toLong())))
  }

  /** Whether the controller has seen the spec as it is; an object that tells no generation is taken as seen. */
  private fun observed(obj: JsonObject): Boolean {
    val generation = obj.text("metadata", "generation") ?: return true
    return obj.text("status", "observedGeneration") == generation
  }

  /** The reasons of a Progressing condition that only say the Deployment was paused or resumed. */
  private val PAUSE_REASONS = setOf("DeploymentPaused", "DeploymentResumed")

  private fun JsonElement.int(vararg keys: String): Int? = text(*keys)?.toIntOrNull()
}
