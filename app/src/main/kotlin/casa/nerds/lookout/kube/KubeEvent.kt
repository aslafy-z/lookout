package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The fields of a core/v1 Event that Lookout shows. */
@Serializable
data class KubeEvent(
  val metadata: ObjectMeta,
  val involvedObject: ObjectReference = ObjectReference(),
  val reason: String? = null,
  val message: String? = null,
  val type: String? = null,
  val count: Int? = null,
  val firstTimestamp: String? = null,
  val lastTimestamp: String? = null,
  val eventTime: String? = null,
  val series: EventSeries? = null,
) {
  /** Whether it tells of a trouble. A run of a CronJob started by hand is none: the controller warns of it each time it looks, until the run ends. */
  val isWarning: Boolean
    get() = type == "Warning" && !(reason == "UnexpectedJob" && involvedObject.kind == "CronJob")

  /**
   * The message, without the name the kubelet gives there to the pod the event is about ("in pod
   * web-1_shop(<uid>)", "pod=web-1_shop(<uid>)"): the event names its object already, and the UID fills a line.
   * A command in it is read as that of a container, and an address may stop at its host ([SaidAddresses.of]).
   */
  val said: String
    get() {
      val text = SaidAddresses.of(involvedObject.kind, message?.trim().orEmpty())
      if (involvedObject.kind != "Pod") return text
      val at = text.indexOf("${involvedObject.name}_${involvedObject.namespace}(")
      val end = if (at < 0) -1 else text.indexOf(')', at)
      if (end < 0) return text
      return text.substring(0, at).removeSuffix(" in pod ").removeSuffix(" pod=") + text.substring(end + 1)
    }

  /** How many times this event object says it happened. */
  val occurrences: Int
    get() = maxOf(series?.count ?: 0, count ?: 0, 1)

  /**
   * The newest time this event object reports, falling back to its creation. Read from its text
   * the first time it is asked and kept: every fold of a cluster's events asks each of them
   * several times, and a list that nothing folds costs no reading.
   */
  val lastSeen: Instant? by
    lazy(LazyThreadSafetyMode.PUBLICATION) {
      listOfNotNull(series?.lastObservedTime, lastTimestamp, eventTime, metadata.creationTimestamp)
        .firstNotNullOfOrNull { runCatching { Instant.parse(it) }.getOrNull() }
    }

  /** When this event object says it first happened, falling back to [lastSeen]; kept like it. */
  val firstSeen: Instant? by lazy(LazyThreadSafetyMode.PUBLICATION) { firstTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: lastSeen }
}

@Serializable
data class ObjectMeta(
  val name: String = "",
  val namespace: String? = null,
  val uid: String = "",
  val resourceVersion: String? = null,
  val creationTimestamp: String? = null,
)

@Serializable
data class ObjectReference(
  val kind: String? = null,
  val name: String? = null,
  val namespace: String? = null,
  val uid: String? = null,
  val apiVersion: String? = null,
  /** The part of the object it is about: `spec.containers{web}` for a container of a pod. */
  val fieldPath: String? = null,
) {
  /**
   * The API group of the object where its kind alone does not tell it: null for a built-in kind and for a reference that
   * names no version. Several groups share a kind: a Service of serving.knative.dev is not the core one.
   */
  val group: String?
    get() = apiVersion?.substringBefore('/', "")?.takeIf { it.isNotEmpty() && it != ResourceTypes.forKind(kind.orEmpty())?.group }
}

@Serializable data class EventSeries(val count: Int? = null, val lastObservedTime: String? = null)

@Serializable data class ListMeta(val resourceVersion: String? = null, val `continue`: String? = null)

@Serializable data class EventList(val metadata: ListMeta = ListMeta(), val items: List<KubeEvent> = emptyList())

/** The fields of a core/v1 Node that Lookout shows. */
@Serializable
data class KubeNode(val metadata: NodeMeta = NodeMeta(), val spec: NodeSpec = NodeSpec(), val status: NodeStatus = NodeStatus()) {
  /** Where the machine is reached: its internal address, or its external one on a cloud that gives no other. */
  val address: String?
    get() = (status.addresses.firstOrNull { it.type == "InternalIP" } ?: status.addresses.firstOrNull { it.type == "ExternalIP" })?.address

  val isControlPlane: Boolean
    get() = NodePools.controlPlane(metadata.labels) || spec.taints.any { it.key in NodePools.CONTROL_PLANE_KEYS }

  val isReady: Boolean
    get() = status.conditions.any { it.type == "Ready" && it.status == "True" }

  /** Since when it is not ready; null when it is, or when its condition does not say. */
  val notReadySince: Instant?
    get() = status.conditions.firstOrNull { it.type == "Ready" && it.status != "True" }?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /**
   * Since when this node is joining the cluster at [now]: it was made less than [JOINING] ago and was never ready, as its
   * kubelet registers it before the network of the cluster has started on it. Null for any other.
   */
  fun joiningSince(now: Instant): Instant? {
    val made = instant(metadata.creationTimestamp)?.takeIf { now.isBefore(it + JOINING) } ?: return null
    val ready = status.conditions.firstOrNull { it.type == "Ready" }?.takeIf { it.status == "False" } ?: return null
    // Its condition is as old as the node: one that was ready and is no more has a later one.
    return made.takeIf { instant(ready.lastTransitionTime)?.isAfter(made + REGISTERING) != true }
  }

  /** Its kubelet stopped answering: what the API server asks of it waits until it is back. */
  val isSilent: Boolean
    get() = status.conditions.any { it.type == "Ready" && it.status == SILENT }

  val runsTalos: Boolean
    get() = status.nodeInfo.osImage.startsWith("Talos")

  /** The pressure conditions the kubelet reports as true: MemoryPressure, DiskPressure, PIDPressure. */
  val pressures: List<String>
    get() = status.conditions.filter { it.status == "True" && it.type in PRESSURES }.map { it.type }

  /**
   * What the node has reported against itself for [REPORTED] at [now], beside [pressures] and Ready, the newest first: the
   * network, the node problem detector (KernelDeadlock, ReadonlyFilesystem) and the agent of a cloud (StorageReady=False)
   * write there. Judged as on the page of the machine ([ConditionReadings]); a condition that is Unknown is none.
   */
  fun problems(now: Instant): List<ConditionReading> =
    ConditionReadings.of(status.conditions.filter { it.type != "Ready" && it.type !in PRESSURES && it.status == ObjectFacts.wrongOfNode(it.type) }.map(ObjectFacts::ofNode))
      .filter { it.verdict <= Verdict.LOOK && it.since?.isAfter(now - REPORTED) != true }

  /**
   * Since when it is cordoned: the time of the taint the node controller adds, else the time
   * `spec.unschedulable` was written. Null when it is not cordoned, or when the cluster tells
   * neither.
   */
  val cordonedSince: Instant?
    get() {
      if (!spec.unschedulable) return null
      val at = spec.taints.firstOrNull { it.key == UNSCHEDULABLE_TAINT }?.timeAdded ?: metadata.writes.unschedulable.ifEmpty { null }
      return at?.let { runCatching { Instant.parse(it) }.getOrNull() }
    }

  /**
   * The taint that keeps new pods off this node until something of its own has started: the cloud that sets it up, the
   * network, a storage driver, whatever a cluster autoscaler is told of. That one takes it away itself. Null without one.
   */
  private val startupTaint: NodeTaint?
    get() = spec.taints.firstOrNull { it.effect in CLOSING && (it.key in STARTUP_TAINTS || it.key.endsWith(AGENT_TAINT) || STARTUP_PREFIXES.any(it.key::startsWith)) }

  /**
   * What still closes this ready node to new pods past [Attention.TAINT_GRACE]: a startup taint that nothing took away.
   * Null when none does, when the cluster does not date it, and for a cordoned node, which is closed anyway.
   */
  fun leftClosed(now: Instant): LeftClosed? {
    val taint = startupTaint?.takeIf { !spec.unschedulable } ?: return null
    val put = instant(taint.timeAdded ?: metadata.writes.taints) ?: return null
    val ready = status.conditions.firstOrNull { it.type == "Ready" && it.status == "True" } ?: return null
    // At the least: it may have closed the node before it was ready.
    val since = maxOf(put, instant(ready.lastTransitionTime) ?: put)
    return LeftClosed(taint.key, since).takeIf { Duration.between(since, now) > Attention.TAINT_GRACE }
  }

  companion object {
    /** How long a node may report a problem before it is told: one that comes and goes, or that its cluster repairs, is over by then. */
    private val REPORTED = Duration.ofMinutes(5)

    /** How long the network and the drivers of a new node take to start, their images to pull included. */
    private val JOINING = Duration.ofMinutes(5)

    /** How long after a node is made its kubelet writes its first conditions, at the most. */
    private val REGISTERING = Duration.ofSeconds(30)
    private val CLOSING = setOf("NoSchedule", "NoExecute")
    private val STARTUP_TAINTS = setOf("node.cloudprovider.kubernetes.io/uninitialized", "node.kubernetes.io/network-unavailable", "karpenter.sh/unregistered", "cni.istio.io/not-ready")

    /** How the taint of a network or a storage driver ends, after its own domain. */
    private const val AGENT_TAINT = "/agent-not-ready"
    private val STARTUP_PREFIXES = listOf("startup-taint.cluster-autoscaler.kubernetes.io/", "readiness.k8s.io/")
    val PRESSURES = setOf("MemoryPressure", "DiskPressure", "PIDPressure")
    const val UNSCHEDULABLE_TAINT = "node.kubernetes.io/unschedulable"

    /** The status of the Ready condition of a node whose kubelet stopped answering. */
    const val SILENT = "Unknown"
  }
}

@Serializable
data class NodeMeta(
  val name: String = "",
  val labels: Map<String, String> = emptyMap(),
  val annotations: Map<String, String> = emptyMap(),
  /** The one thing kept of the managed fields. */
  @SerialName("managedFields") @Serializable(with = NodeWritesOnly::class) val writes: NodeWrites = NodeWrites(),
  val creationTimestamp: String? = null,
)

@Serializable data class NodeSpec(val unschedulable: Boolean = false, val taints: List<NodeTaint> = emptyList(), val providerID: String = "")

/** The startup [taint] that closes a ready node to new pods [since] then, at the least. */
data class LeftClosed(val taint: String, val since: Instant)

@Serializable
data class NodeTaint(val key: String = "", val effect: String = "", val timeAdded: String? = null, val value: String = "") {
  /** Whether it keeps a new pod off its node, unless the pod tolerates it. */
  val keepsOff: Boolean
    get() = effect == "NoSchedule" || effect == "NoExecute"

  /** As `kubectl taint` writes it: "dedicated=gpu:NoSchedule". */
  val written: String
    get() = key + (if (value.isEmpty()) "" else "=$value") + ":$effect"
}

@Serializable
data class NodeStatus(
  val addresses: List<NodeAddress> = emptyList(),
  val conditions: List<NodeCondition> = emptyList(),
  val nodeInfo: NodeSystemInfo = NodeSystemInfo(),
  /** What the scheduler may place: cpu ("11950m"), memory ("62Gi"), pods ("110"). */
  val allocatable: Map<String, String> = emptyMap(),
  /** What the machine has, before what is kept for the system: cpu ("12"), memory ("64Gi"). */
  val capacity: Map<String, String> = emptyMap(),
)

@Serializable data class NodeSystemInfo(val osImage: String = "", val kubeletVersion: String = "", val bootID: String = "")

@Serializable data class NodeAddress(val type: String = "", val address: String = "")

@Serializable data class NodeCondition(val type: String = "", val status: String = "", val lastTransitionTime: String? = null, val reason: String? = null, val message: String? = null)

@Serializable data class NodeList(val items: List<KubeNode> = emptyList())
