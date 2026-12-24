package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the pods of a workload tell of its rollout, which its status leaves out: the pod its controller waits
 * for before it changes any ([waitsFor]), and whether one of the revision it brings is [failing].
 */
data class RolloutPods(val waitsFor: Ref?, val failing: Boolean, val unready: Txt? = null) {

  /** [rollout] with what its pods tell, while it is under way. */
  fun on(rollout: Rollout): Rollout =
    when {
      rollout.told != RolloutPhase.RUNNING -> rollout
      waitsFor == null -> rollout.copy(failing = failing)
      else ->
        rollout.copy(
          failing = failing,
          sides = rollout.sides + RolloutSide(txt(R.string.rollout_side_waits), waitsFor.name, txt(R.string.endpoint_not_ready), waitsFor),
          care = txt(R.string.rollout_waits_care),
        )
    }

  companion object {
    /** Those of [obj], a workload of [kind], from its [pods] and the [revisions] of its namespace: ReplicaSets for a Deployment, ControllerRevisions for a DaemonSet. */
    @Suppress("UNUSED_PARAMETER")
    fun of(kind: String, obj: JsonObject, revisions: List<JsonObject>, pods: List<KubePod>, now: Instant, events: Collection<KubeEvent> = emptyList()): RolloutPods {
      val (label, new) = newest(kind, obj, revisions)
      return RolloutPods(if (kind == "StatefulSet") held(obj, pods, new, now) else null, new != null && pods.any { it.metadata.labels[label] == new && it.problem != null })
    }

    /** The label that tells the revision of a pod, and what it holds on those of the revision a rollout brings. */
    private fun newest(kind: String, obj: JsonObject, revisions: List<JsonObject>): Pair<String, String?> {
      val label = if (kind == "Deployment") WorkloadWrites.HASH else REVISION
      if (kind == "StatefulSet") return label to obj.text("status", "updateRevision")
      val owned = Revisions.owned(kind, obj, revisions)
      val number = Revisions.number(kind, obj, owned)
      return label to owned.firstOrNull { it.first == number }?.second?.text("metadata", "labels", label)
    }

    /**
     * The pod the StatefulSet [obj] waits for though only its deletion lets the set go on. With its pods in
     * order (OrderedReady) the controller stops at the first that is not running and ready, before it
     * compares any with the [new] revision: one of another revision that cannot get ready is then never
     * replaced. Null for a pod that starts or goes, and for one that would come back on its old revision,
     * under the partition.
     */
    private fun held(obj: JsonObject, pods: List<KubePod>, new: String?, now: Instant): Ref? {
      if (new == null || obj.text("spec", "podManagementPolicy") == "Parallel" || obj.text("spec", "updateStrategy", "type") == "OnDelete") return null
      val from = (obj.int("spec", "ordinals", "start") ?: 0) + (obj.int("spec", "updateStrategy", "rollingUpdate", "partition") ?: 0)
      val (ordinal, pod) = pods.mapNotNull { p -> p.metadata.name.substringAfterLast('-').toIntOrNull()?.let { it to p } }.sortedBy { it.first }.firstOrNull { !it.second.runs } ?: return null
      if (ordinal < from || pod.metadata.deletionTimestamp != null || pod.metadata.labels[REVISION].let { it == null || it == new }) return null
      val health = ObjectStates.pod(pod, emptyList(), now).health
      return Ref("Pod", pod.metadata.namespace, pod.metadata.name).takeIf { health == PageHealth.FAIL || health == PageHealth.WARN }
    }

    private val KubePod.runs: Boolean
      get() = status.phase == "Running" && metadata.deletionTimestamp == null && status.conditions.any { it.type == "Ready" && it.status == "True" }

    private fun JsonElement.int(vararg keys: String): Int? = text(*keys)?.toIntOrNull()

    private const val REVISION = "controller-revision-hash"
  }
}
