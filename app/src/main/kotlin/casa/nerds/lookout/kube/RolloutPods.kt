package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.Causes
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the pods of a workload tell of its rollout, which its status leaves out: the pod its controller waits
 * for before it changes any ([waitsFor]), whether one of the revision it brings is [failing], and what the
 * kubelet last said of one that is not ready yet, or the readiness gate that keeps it out ([unready]).
 */
data class RolloutPods(val waitsFor: Ref?, val failing: Boolean, val unready: Txt? = null) {

  /** [rollout] with what its pods tell, while it is under way; once it failed, why they are not ready only. */
  fun on(rollout: Rollout): Rollout {
    val notes = rollout.notes + listOfNotNull(unready)
    return when {
      rollout.told == RolloutPhase.FAILED -> rollout.copy(notes = notes)
      rollout.told != RolloutPhase.RUNNING -> rollout
      waitsFor == null -> rollout.copy(failing = failing, notes = notes)
      else ->
        rollout.copy(
          failing = failing,
          notes = notes,
          sides = rollout.sides + RolloutSide(txt(R.string.rollout_side_waits), waitsFor.name, txt(R.string.endpoint_not_ready), waitsFor),
          care = txt(R.string.rollout_waits_care),
        )
    }
  }

  companion object {
    /** Those of [obj], a workload of [kind], from its [pods], the [events] about them and the [revisions] of its namespace: ReplicaSets for a Deployment, ControllerRevisions for a DaemonSet. */
    fun of(kind: String, obj: JsonObject, revisions: List<JsonObject>, pods: List<KubePod>, now: Instant, events: Collection<KubeEvent> = emptyList()): RolloutPods {
      val (label, new) = newest(kind, obj, revisions)
      val brought = if (new == null) emptyList() else pods.filter { it.metadata.labels[label] == new }
      return RolloutPods(if (kind == "StatefulSet") held(obj, pods, new, now) else null, brought.any { it.problem != null }, unready(brought, events) ?: heldOut(brought, now))
    }

    /**
     * The last warning about one of [pods] that starts, or runs and is not ready: from its first minute,
     * as whoever watches a rollout asks why before the pod counts as trouble. Of a pod that runs it is what
     * its probe answers: what kept it from starting is over.
     */
    private fun unready(pods: List<KubePod>, events: Collection<KubeEvent>): Txt? {
      val last =
        pods
          .filter { it.starting != null || it.notReadySince != null }
          .flatMap { p -> events.filter { it.isWarning && it.involvedObject.uid == p.metadata.uid && if (p.starting != null) it.reason != UNSCHEDULED else it.reason == UNHEALTHY } }
          .maxByOrNull { it.lastSeen ?: Instant.MIN } ?: return null
      return raw(Causes.of(EventFold.words(last)).take(ObjectFacts.READABLE))
    }

    /** The readiness gate one of [pods] waits for with its containers ready, until the problem of the page tells it ([ObjectStates.lasting]). */
    private fun heldOut(pods: List<KubePod>, now: Instant): Txt? =
      pods.filter { p -> p.notReadySince?.let { Duration.between(it, now) <= Attention.NOT_READY_GRACE } == true }.firstNotNullOfOrNull { it.closedGate }?.let(PodTrouble::gate)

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
    private const val UNHEALTHY = "Unhealthy"
    private const val UNSCHEDULED = "FailedScheduling"
  }
}
