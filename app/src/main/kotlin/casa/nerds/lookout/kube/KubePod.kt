package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer

/** The fields of a core/v1 Pod that Lookout shows. */
@Serializable
data class KubePod(val metadata: PodMeta = PodMeta(), val spec: PodSpec = PodSpec(), val status: PodStatus = PodStatus()) {
  /** As the Restarts column of kubectl counts them: those of the init containers while the pod is at them, then those of its regular containers and sidecars. */
  val restarts: Int
    get() = (if (status.conditions.any { it.type == "Initialized" && it.status == "False" }) status.initContainerStatuses else readinessStatuses).sumOf { it.restartCount }

  /**
   * The most telling reason a container of this pod is not running, if any: a regular one's,
   * else that of an init container or a sidecar. A pod asked to go
   * has none: its containers stop because of the deletion, which Now tells when it lasts. Nor
   * has one that was [replaced]. One that is [lost] says so, however its containers ended.
   */
  val problem: String?
    get() {
      if (metadata.deletionTimestamp != null || replaced) return null
      if (lost) return status.reason
      failure(status.containerStatuses)?.let { return it }
      // Once every regular container has ended, the kubelet stops the sidecars: how they end says nothing.
      val ended = status.containerStatuses.isNotEmpty() && status.containerStatuses.all { it.state.terminated != null }
      return if (ended) null else failure(status.initContainerStatuses)
    }

  private fun failure(statuses: List<ContainerStatus>): String? =
    statuses.firstNotNullOfOrNull { it.state.waiting?.reason?.takeIf { r -> r in FAILING_WAIT_REASONS } }
      ?: statuses.firstNotNullOfOrNull { c -> c.state.terminated?.takeIf { it.failed }?.let { it.reason ?: "Error" } }

  /**
   * Ended for good under a ReplicaSet (its node shut down, or evicted it), which runs another in
   * its place at once: the API server keeps it listed for days, and it is no trouble. Where no
   * other can run, the one that is missing or fails to start tells it.
   */
  val replaced: Boolean
    get() = status.phase == "Failed" && metadata.ownedByReplicaSet

  /** Put out by its node, which evicted it or shut down, and owned by nothing that would run another: what it did stops until someone makes it again. */
  val lost: Boolean
    get() = status.phase == "Failed" && (status.reason == EVICTED || status.reason == SHUTDOWN) && metadata.ownerReferences.isEmpty()

  /** When its last container ended, else when it stopped being ready; null while it says neither. */
  val endedAt: Instant?
    get() =
      (status.containerStatuses.mapNotNull { it.state.terminated?.finishedAt }.maxOrNull() ?: status.conditions.firstOrNull { it.type == "Ready" && it.status == "False" }?.lastTransitionTime)
        ?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /**
   * On a node and not asked to go, but with containers not started yet and nothing failing:
   * the waiting reason ("ContainerCreating", "Init:0/2"), or "Pending". Null otherwise.
   */
  val starting: String?
    get() {
      if (status.phase != "Pending" || spec.nodeName == null || metadata.deletionTimestamp != null || problem != null) return null
      return status.containerStatuses.firstNotNullOfOrNull { it.state.waiting?.reason } ?: "Pending"
    }

  /**
   * Since when a running pod with nothing failing has had containers that are not ready, from
   * its Ready condition; null when it is ready, not running, failing or asked to go, or when
   * the condition carries no time (a line of the pod table does not).
   */
  val notReadySince: Instant?
    get() {
      if (status.phase != "Running" || problem != null || metadata.deletionTimestamp != null) return null
      val ready = status.conditions.firstOrNull { it.type == "Ready" }?.takeIf { it.status == "False" } ?: return null
      return ready.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
    }

  /** Whether its scheduler found no node for it, or failed as it looked for one. */
  val isUnschedulable: Boolean
    get() = status.phase == "Pending" && status.conditions.any { it.type == "PodScheduled" && it.status == "False" && it.reason != GATED }

  /**
   * The scheduler this pod waits for, which wrote nothing on it: none of that name runs, or it has
   * not come to it yet, or it chose a node and waits for a volume to be made there. Null once the
   * pod has a node, planned or not, or a word on why it has none, while [gates] hold it, and for a
   * pod that is not read whole, which names no scheduler.
   */
  val unseenBy: String?
    get() =
      spec.schedulerName.takeIf {
        status.phase == "Pending" && spec.nodeName == null && status.nominatedNodeName.isNullOrEmpty() && metadata.deletionTimestamp == null && spec.schedulingGates.isEmpty() &&
          status.conditions.none { it.type == "PodScheduled" && it.reason != GATED }
      }

  /** The scheduling gates that keep the scheduler from this pod until who set them takes them off (a queue lets it in); empty once it may look for a node. */
  val gates: List<String>
    get() = if (status.phase == "Pending" && metadata.deletionTimestamp == null) spec.schedulingGates.map { it.name } else emptyList()

  val unschedulableMessage: String?
    get() = status.conditions.firstOrNull { it.type == "PodScheduled" && it.status == "False" }?.message

  /**
   * Running with its containers ready, yet not ready itself: a readiness gate keeps it out of its
   * Services, as a cloud load balancer that does not find it healthy ([closedGate] says which one),
   * or its machine stopped answering, which leaves its containers as they were last told.
   */
  val heldOut: Boolean
    get() = status.phase == "Running" && metadata.deletionTimestamp == null && status.conditions.any { it.type == "Ready" && it.status == "False" } && readyContainers.let { (ready, of) -> of > 0 && ready == of }

  /** The first readiness gate not met of a pod that is [heldOut]; null when none is, and for a pod made of its line of the pod table, which does not name it. */
  val closedGate: ClosedGate?
    get() =
      if (!heldOut) null
      else
        spec.readinessGates.firstNotNullOfOrNull { gate ->
          val condition = status.conditions.firstOrNull { it.type == gate.conditionType }
          if (condition?.status == "True") null else ClosedGate(gate.conditionType, condition?.message?.trim()?.ifEmpty { null } ?: condition?.reason?.ifEmpty { null })
        }

  /** Whether a container of it is not ready, or a readiness gate not met. */
  val unready: Boolean
    get() = status.containerStatuses.any { !it.ready } || heldOut

  /** The workload that owns this pod: a Deployment through its ReplicaSet, or the direct owner. */
  val workload: WorkloadRef
    get() {
      val owner = metadata.ownerReferences.firstOrNull { it.controller == true } ?: metadata.ownerReferences.firstOrNull()
      val ns = metadata.namespace.orEmpty()
      if (owner == null) return WorkloadRef("Pod", ns, metadata.name)
      val hash = metadata.labels["pod-template-hash"]
      if (owner.kind == "ReplicaSet" && hash != null && owner.name.endsWith("-$hash")) {
        return WorkloadRef("Deployment", ns, owner.name.removeSuffix("-$hash"))
      }
      return WorkloadRef(owner.kind, ns, owner.name)
    }

  /** Whether [ref] owns this pod: its [workload], or its controller itself (a ReplicaSet of a Deployment). The selectors of two workloads can overlap. */
  fun belongsTo(ref: WorkloadRef): Boolean = workload == ref || metadata.ownerReferences.any { it.controller == true && it.kind == ref.kind && it.name == ref.name }

  /**
   * The statuses of the containers Kubernetes counts in the pod's readiness: its regular
   * containers, then its sidecars. A plain init container has ended before the pod can be ready.
   */
  private val readinessStatuses: List<ContainerStatus>
    get() {
      val sidecars = spec.sidecars.toSet()
      return status.containerStatuses + status.initContainerStatuses.filter { it.name in sidecars }
    }

  /** How many of the containers counted in readiness are ready, and of how many; the spec counts those the kubelet has not reported yet. */
  val readyContainers: Pair<Int, Int>
    get() = readinessStatuses.let { s -> s.count { it.ready } to s.size.coerceAtLeast(spec.containers.size + spec.sidecars.size) }

  /** The containers a command can run in right now: the regular ones, then the sidecars. A plain init container is never one. */
  val runningContainers: List<String>
    get() = readinessStatuses.filter { it.state.running != null }.map { it.name }

  val startedAt: Instant?
    get() = (status.startTime ?: metadata.creationTimestamp)?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /**
   * About when its containers started to fail, to compare pods in trouble by; it is told nowhere. The API says when a
   * container last ended, not since when it does: this is as long before as the kubelet takes over that many restarts,
   * and not before the pod was made. A pod that ran well for weeks is so in trouble since its first crash.
   */
  val failingSince: Instant?
    get() {
      fun instant(text: String?) = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
      val made = instant(metadata.creationTimestamp)
      val last = (status.containerStatuses + status.initContainerStatuses).mapNotNull { instant((it.state.terminated ?: it.lastState.terminated)?.finishedAt) }.maxOrNull() ?: return made
      val first = last - pauses(restarts)
      return if (made == null || made < first) first else made
    }

  companion object {
    /** Why a pod its node put out ended, as its status and its line of the pod table say it. */
    const val EVICTED = "Evicted"

    /** Why a pod its node stopped as it shut down ended, as its status says it: its line of the pod table says how its containers did. */
    const val SHUTDOWN = "Terminated"

    /** Why a pod has no node while its scheduling gates keep it from the scheduler, until a queue lets it go: it waits as planned. */
    const val GATED = "SchedulingGated"

    /** Why a container waits once its `postStart` hook failed, which stopped it, until the kubelet holds its next start back. */
    const val HOOK_FAILED = "PostStartHookError"

    val FAILING_WAIT_REASONS =
      setOf("CrashLoopBackOff", "CreateContainerConfigError", "CreateContainerError", "RunContainerError", HOOK_FAILED) + Reason.IMAGE_REASONS

    /** The restarts the kubelet makes 10 s, 20 s, 40 s, 80 s and 160 s apart, before one every 5 min. */
    private const val GROWING = 5

    /** How long the kubelet waits in all over [restarts] of a container that keeps failing. */
    private fun pauses(restarts: Int): Duration =
      Duration.ofSeconds(10L * ((1 shl restarts.coerceIn(0, GROWING)) - 1)) + Duration.ofMinutes(5L * (restarts - GROWING).coerceAtLeast(0))
  }
}

@Serializable data class WorkloadRef(val kind: String, val namespace: String, val name: String)

@Serializable
data class PodMeta(
  val name: String = "",
  val namespace: String? = null,
  val uid: String = "",
  val labels: Map<String, String> = emptyMap(),
  val ownerReferences: List<OwnerReference> = emptyList(),
  val creationTimestamp: String? = null,
  /** Set once the pod is asked to go: the time its grace period ends. */
  val deletionTimestamp: String? = null,
  /** The seconds the pod was given to stop when it was asked to go. */
  val deletionGracePeriodSeconds: Long? = null,
  /** What must be done before the API server lets a deleted pod go, each named by who does it. */
  val finalizers: List<String> = emptyList(),
  /** The annotations Lookout reads of a pod, the others left out ([KeptPodAnnotations]). */
  @Serializable(with = KeptPodAnnotations::class) val annotations: Map<String, String> = emptyMap(),
) {
  val ownedByReplicaSet: Boolean
    get() = ownerReferences.any { it.controller == true && it.kind == "ReplicaSet" }
}

/**
 * Keeps of a pod's annotations only those Lookout reads: annotations can be long (a last
 * applied configuration), and every pod of a cluster is read.
 */
object KeptPodAnnotations : JsonTransformingSerializer<Map<String, String>>(MapSerializer(String.serializer(), String.serializer())) {
  private val KEPT = setOf(PodLogs.DEFAULT_CONTAINER)

  override fun transformDeserialize(element: JsonElement): JsonElement = JsonObject((element as? JsonObject).orEmpty().filter { (k, v) -> k in KEPT && v is JsonPrimitive && v.isString })
}

@Serializable
data class OwnerReference(val kind: String = "", val name: String = "", val uid: String = "", val controller: Boolean? = null)

@Serializable
data class PodSpec(
  val nodeName: String? = null,
  /** Always (the default), OnFailure or Never. */
  val restartPolicy: String? = null,
  val containers: List<ContainerSpec> = emptyList(),
  val initContainers: List<ContainerSpec> = emptyList(),
  /** Requests and limits set for the pod as a whole, which then stand for its containers'. */
  val resources: ResourceBounds = ResourceBounds(),
  /** What its runtime class takes for each pod, on top of its containers. */
  val overhead: Map<String, String> = emptyMap(),
  val volumes: List<Volume> = emptyList(),
  val ephemeralContainers: List<EphemeralContainerSpec> = emptyList(),
  val serviceAccountName: String? = null,
  val imagePullSecrets: List<NamedRef> = emptyList(),
  val schedulingGates: List<NamedRef> = emptyList(),
  val readinessGates: List<ReadinessGate> = emptyList(),
  /** The API server writes it on every pod: null on one made of its line of the pod table. */
  val schedulerName: String? = null,
  val nodeSelector: Map<String, String> = emptyMap(),
  val affinity: JsonObject? = null,
  val topologySpreadConstraints: List<JsonObject> = emptyList(),
) {
  /** The init containers that keep running next to the others. */
  val sidecars: List<String>
    get() = initContainers.filter { it.restartPolicy == "Always" }.map { it.name }
}

/** A condition that must be True, next to the containers, for the pod to be ready. */
@Serializable data class ReadinessGate(val conditionType: String = "")

/** A [ReadinessGate] that is not met, by the [type] of its condition, and what that condition [says]. */
@Serializable data class ClosedGate(val type: String, val says: String? = null)

@Serializable data class EphemeralContainerSpec(val name: String = "", val image: String = "", val targetContainerName: String? = null)

/** [restartPolicy] is "Always" on an init container that keeps running next to the others (a sidecar). */
@Serializable
data class ContainerSpec(val name: String = "", val image: String = "", val resources: ResourceBounds = ResourceBounds(), val restartPolicy: String? = null, val ports: List<ContainerPort> = emptyList())

/** A port a container says it opens; it may open others without a word. [hostPort] is the one it takes on its machine, 0 for none, on [hostIP] or on every address of it. */
@Serializable data class ContainerPort(val containerPort: Int = 0, val protocol: String = "TCP", val hostPort: Int = 0, val hostIP: String = "")

/** Quantities by resource name ("cpu", "memory"), as written in the spec ("250m", "128Mi"). */
@Serializable data class ResourceBounds(val requests: Map<String, String> = emptyMap(), val limits: Map<String, String> = emptyMap())

@Serializable data class Volume(val name: String = "", val persistentVolumeClaim: ClaimRef? = null, val configMap: NamedRef? = null, val secret: SecretRef? = null)

@Serializable data class ClaimRef(val claimName: String = "")

@Serializable data class NamedRef(val name: String = "")

@Serializable data class SecretRef(val secretName: String = "")

@Serializable
data class PodStatus(
  val phase: String? = null,
  val reason: String? = null,
  val message: String? = null,
  val podIP: String? = null,
  val startTime: String? = null,
  /** The node the scheduler makes room on for this pod, by stopping pods of a lower priority there. */
  val nominatedNodeName: String? = null,
  val conditions: List<PodCondition> = emptyList(),
  val containerStatuses: List<ContainerStatus> = emptyList(),
  /** Init containers, sidecars among them, in the order of the spec. */
  val initContainerStatuses: List<ContainerStatus> = emptyList(),
  val ephemeralContainerStatuses: List<ContainerStatus> = emptyList(),
)

@Serializable
data class PodCondition(val type: String = "", val status: String = "", val reason: String? = null, val message: String? = null, val lastTransitionTime: String? = null)

@Serializable
data class ContainerStatus(
  val name: String = "",
  val ready: Boolean = false,
  val restartCount: Int = 0,
  val image: String = "",
  /** The image as the runtime pulled it: `repo@sha256:…` for one pulled from a registry. */
  val imageID: String = "",
  val state: ContainerState = ContainerState(),
  val lastState: ContainerState = ContainerState(),
  /** The devices it was given (a GPU), by the resource or the claim that asked for them, from Kubernetes 1.36 on. */
  val allocatedResourcesStatus: List<DeviceStatus> = emptyList(),
) {
  /** Runs, or did once: one that waits for its machine, a volume or its image has not. */
  val ran: Boolean
    get() = restartCount > 0 || state.running != null || state.terminated != null || lastState.terminated != null

  /** Ended its work, as the container of a finished Job does. */
  val completed: Boolean
    get() = state.terminated?.failed == false

  /** Cannot start, or ended in failure. */
  val failing: Boolean
    get() = state.waiting?.reason in KubePod.FAILING_WAIT_REASONS || state.terminated?.failed == true
}

/** The devices a container has for one resource of its spec: [name] is "nvidia.com/gpu", or "claim:gpu/request" for one of a ResourceClaim. */
@Serializable data class DeviceStatus(val name: String = "", val resources: List<DeviceHealth> = emptyList())

/**
 * How one device does: Healthy, Unhealthy, or Unknown, which is also what a driver that tells nothing gets. [resourceID] is
 * the id its device plugin gives it, or `driver/pool/device` for one of a claim; [message] is the driver's.
 */
@Serializable
data class DeviceHealth(val resourceID: String = "", val health: String = "", val message: String? = null) {
  val unhealthy: Boolean
    get() = health == "Unhealthy"
}

@Serializable
data class ContainerState(val waiting: StateWaiting? = null, val running: StateRunning? = null, val terminated: StateTerminated? = null)

@Serializable data class StateWaiting(val reason: String? = null, val message: String? = null)

@Serializable data class StateRunning(val startedAt: String? = null)

@Serializable
data class StateTerminated(val reason: String? = null, val exitCode: Int = 0, val message: String? = null, val startedAt: String? = null, val finishedAt: String? = null) {
  /**
   * Ended in failure: a nonzero exit code, or a reason other than Completed (OOMKilled,
   * ContainerStatusUnknown), which the kubelet can give with a zero exit code too.
   */
  val failed: Boolean
    get() = exitCode != 0 || (reason != null && reason != "Completed")
}

@Serializable data class PodList(val metadata: ListMeta = ListMeta(), val items: List<KubePod> = emptyList())
