package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
/**
 * Names one problem from poll to poll: the object, the kind of trouble it is in ([reasonClass],
 * one of the constants of [ReasonClass]), and the [part] of it, for an object that may be listed
 * twice in one class. No two items of Now share one: it is the key of their line and of a snooze.
 */
data class ItemId(val kind: String, val namespace: String, val name: String, val reasonClass: String, val part: String = "") {
  val key: String
    get() = "$kind|$namespace|$name|$reasonClass" + if (part.isEmpty()) "" else "|$part"

  companion object {
    /** A backup schedule that does not run, apart from the runs of it that failed. */
    const val TIMING = "timing"
  }
}

object ReasonClass {
  const val FAILING = "failing"
  const val FAILED_RUNS = "failed-runs"
  const val UNSCHEDULABLE = "unschedulable"
  const val NOT_READY = "not-ready"
  const val PRESSURE = "pressure"
  const val CORDONED = "cordoned"
  const val CLOSED = "closed"
  const val STUCK_DELETION = "stuck-deletion"
  const val STUCK_STARTING = "stuck-starting"
  const val EVICTED = "evicted"
  const val RESTARTS = "restarts"
  const val PODS_NOT_READY = "pods-not-ready"
  const val SHORT = "short"
  const val CLAIM = "claim"
  const val VOLUME = "volume"
  const val ALERT = "alert"
  const val CERTIFICATE = "certificate"
  const val DATABASE = "database"
  const val ALERT_RULES = "alert-rules"
  const val KUBECONFIG_CERTIFICATE = "kubeconfig-certificate"
  const val SERVER_CERTIFICATE = "server-certificate"
  const val CLOCK = "clock"
  const val WEBHOOK = "webhook"
  const val API = "api"
  const val DNS = "dns"
  const val CONTROL = "control"
  const val STUCK_NAMESPACE = "stuck-namespace"
  const val AUTOSCALER = "autoscaler"
  const val ADDRESS = "address"
  const val SIGNING_REQUEST = "signing-request"
  const val OBJECT = "object"
}

/** The values of [AttentionItem.trouble] that are not the cluster's own words. */
object Reason {
  const val CRASH = "crash"
  const val JOB = "job"
  const val IMAGE = "image"
  const val CONFIG = "config"
  const val EVICTED = "evicted"
  const val SHUTDOWN = "shutdown"
  const val FAILING = "failing"
  const val EXPIRING = "expiring"
  const val ISSUER = "issuer"
  const val STORE = "store"
  const val STALE = "stale"
  const val DEGRADED = "degraded"
  const val PENDING = "pending"
  const val LOST = "lost"
  const val LEAVING = "leaving"
  const val LEFT = "left"
  const val UNREAD = "unread"
  const val CANNOT_SCALE = "cannot-scale"
  const val AT_MOST = "at-most"
  const val MISSED = "missed"
  const val ENDLESS = "endless"
  const val PACKAGE = "package"
  const val NO_CLASS = "no-class"
  const val SUSPENDED = "suspended"
  const val NO_MARGIN = "no-margin"
  const val FIRING = "firing"
  const val BLIND = "blind"
  const val NOT_SENT = "not-sent"
  const val HEALTH_UNKNOWN = "health-unknown"
  const val PROGRESSING = "progressing"
  const val SYNC_RUNNING = "sync-running"
  const val APPROVAL = "approval"
  const val FILLING = "filling"
  const val DISK = "disk"
  const val FULL = "full"
  const val AT_LIMIT = "at-limit"
  const val BLOCKED = "blocked"
  const val DOWN = "down"
  const val SELECTS_NOTHING = "selects-nothing"
  const val SKIPPED = "skipped"
  const val REFUSED = "refused"
  const val GENERATOR = "generator"

  /** Every way the kubelet says that a container has no image to start from. */
  val IMAGE_REASONS = setOf("ImagePullBackOff", "ErrImagePull", "InvalidImageName", "ErrImageNeverPull", "ImageInspectError", "RegistryUnavailable", "SignatureValidationFailed")
  private val CONFIG_REASONS = setOf("CreateContainerConfigError", "CreateContainerError", "RunContainerError")

  /** A crash loop reads CrashLoopBackOff, Error or OOMKilled from one poll to the next: one reason. */
  fun ofFailure(problem: String): String =
    when (problem) {
      in IMAGE_REASONS -> IMAGE
      in CONFIG_REASONS -> CONFIG
      KubePod.EVICTED -> EVICTED
      KubePod.SHUTDOWN -> SHUTDOWN
      else -> CRASH
    }
}

val AttentionItem.id: ItemId
  get() =
    when (this) {
      is AttentionItem.FailingWorkload -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.FAILING)
      is AttentionItem.FailedJob -> ItemId("Job", namespace, name, ReasonClass.FAILING)
      is AttentionItem.FailingCronJob -> ItemId("CronJob", namespace, name, ReasonClass.FAILED_RUNS)
      // The same card: one whose runs fail is told by that alone.
      is AttentionItem.MissedRuns -> ItemId("CronJob", namespace, name, ReasonClass.FAILED_RUNS)
      is AttentionItem.EndlessRuns -> ItemId("CronJob", namespace, name, ReasonClass.FAILED_RUNS)
      is AttentionItem.Unschedulable -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.UNSCHEDULABLE)
      is AttentionItem.NodeNotReady -> ItemId("Node", "", node.metadata.name, ReasonClass.NOT_READY)
      is AttentionItem.NodePressure -> ItemId("Node", "", node, ReasonClass.PRESSURE)
      is AttentionItem.NodeCordoned -> ItemId("Node", "", node, ReasonClass.CORDONED)
      is AttentionItem.NodeClosed -> ItemId("Node", "", node, ReasonClass.CLOSED)
      is AttentionItem.StuckDeletion -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.STUCK_DELETION)
      is AttentionItem.StuckStarting -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.STUCK_STARTING)
      is AttentionItem.NotReadyWorkload -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.PODS_NOT_READY)
      is AttentionItem.ShortWorkload -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.SHORT)
      is AttentionItem.EvictedAgain -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.EVICTED)
      is AttentionItem.RestartsAgain -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.RESTARTS)
      is AttentionItem.PendingClaim -> ItemId("PersistentVolumeClaim", namespace, name, ReasonClass.CLAIM)
      is AttentionItem.LostClaim -> ItemId("PersistentVolumeClaim", namespace, name, ReasonClass.CLAIM)
      is AttentionItem.VolumeLeft -> ItemId("PersistentVolume", "", name, ReasonClass.VOLUME)
      is AttentionItem.LeavingClaim -> ItemId("PersistentVolumeClaim", namespace, name, ReasonClass.CLAIM)
      is AttentionItem.VolumeFilling -> ItemId("PersistentVolumeClaim", namespace, name, ReasonClass.VOLUME)
      is AttentionItem.Alert -> ItemId("Alert", "", name, ReasonClass.ALERT)
      is TalosItem -> id
      is AttentionItem.OfModule -> IntegrationModules.of(integration).let { ItemId(kind, namespace, name, (it?.reasonClass(kind) ?: integration.name.lowercase()) + (if (underWay) UNDER_WAY else ""), if (it?.timing(trouble) == true) ItemId.TIMING else "") }
      is AttentionItem.AlertRules -> ItemId("AlertRules", "", engine, ReasonClass.ALERT_RULES)
      is AttentionItem.KubeconfigCertificate -> ItemId("Kubeconfig", "", if (token) "token" else "client-certificate", ReasonClass.KUBECONFIG_CERTIFICATE)
      is AttentionItem.ServerCertificate -> ItemId("Server", "", "certificate", ReasonClass.SERVER_CERTIFICATE)
      is AttentionItem.ClocksApart -> ItemId("Server", "", "clock", ReasonClass.CLOCK)
      is AttentionItem.Webhook -> ItemId(kind, "", name, ReasonClass.WEBHOOK)
      is AttentionItem.WaitingRequest -> ItemId(SigningRequests.KIND, "", "$requester|$signer", ReasonClass.SIGNING_REQUEST)
      is AttentionItem.NoAddress -> ItemId("Service", namespace, name, ReasonClass.ADDRESS)
      is AttentionItem.NotReadyObject -> ItemId(kind, namespace, name, ReasonClass.OBJECT, group)
      is AttentionItem.StuckAutoscaler -> ItemId("HorizontalPodAutoscaler", namespace, name, ReasonClass.AUTOSCALER)
      is AttentionItem.StuckNamespace -> ItemId("Namespace", "", name, ReasonClass.STUCK_NAMESPACE)
      is AttentionItem.ApiDown -> ItemId(ApiServices.KIND, "", name, ReasonClass.API)
      is AttentionItem.NoControl -> ItemId(Leases.KIND, ControlPlane.NAMESPACE, part, ReasonClass.CONTROL)
      is AttentionItem.NoDns -> ItemId("Service", ClusterDns.NAMESPACE, ClusterDns.SERVICE, ReasonClass.DNS)
    }

/** What the reason class of an item under way ends with: it is another card than the trouble of the same kind. */
private const val UNDER_WAY = "-under-way"

/**
 * Why the item is listed, without what moves from poll to poll (a restart count, the time left):
 * items of one [ItemId.reasonClass] with the same trouble are handled together.
 */
val AttentionItem.trouble: String
  get() =
    when (this) {
      is AttentionItem.FailingWorkload -> Reason.ofFailure(reason)
      is AttentionItem.FailedJob -> Reason.JOB
      is AttentionItem.FailingCronJob -> ReasonClass.FAILED_RUNS
      is AttentionItem.MissedRuns -> Reason.MISSED
      is AttentionItem.EndlessRuns -> Reason.ENDLESS
      is AttentionItem.Unschedulable -> ReasonClass.UNSCHEDULABLE
      // The nodes of a zone that is down go together.
      is AttentionItem.NodeNotReady -> zone?.let { "zone:$it" } ?: ReasonClass.NOT_READY
      // Nodes short of the same things go together, and one more pressure is a change.
      is AttentionItem.NodePressure -> (conditions + problems).joinToString("+").ifEmpty { Reason.DISK }
      is AttentionItem.NodeCordoned -> ReasonClass.CORDONED
      is AttentionItem.NodeClosed -> ReasonClass.CLOSED
      is AttentionItem.StuckDeletion -> ReasonClass.STUCK_DELETION
      is AttentionItem.StuckStarting -> ReasonClass.STUCK_STARTING
      is AttentionItem.NotReadyWorkload -> ReasonClass.PODS_NOT_READY
      // None available and some missing are told apart by the severity, which a snooze watches too.
      is AttentionItem.ShortWorkload -> ReasonClass.SHORT
      is AttentionItem.EvictedAgain -> ReasonClass.EVICTED
      is AttentionItem.RestartsAgain -> ReasonClass.RESTARTS
      is AttentionItem.PendingClaim -> if (classMissing) Reason.NO_CLASS else Reason.PENDING
      is AttentionItem.LostClaim -> Reason.LOST
      is AttentionItem.LeavingClaim -> Reason.LEAVING
      is AttentionItem.VolumeLeft -> Reason.LEFT
      // Volumes about to refuse writes are grouped apart from the ones filling up.
      is AttentionItem.VolumeFilling -> if (severity == Severity.FAIL) Reason.FULL else Reason.FILLING
      is AttentionItem.Alert -> Reason.FIRING
      is TalosItem -> trouble
      is AttentionItem.OfModule -> trouble
      // Every rule silent is worse than some: going blind is a change a snooze does not cover.
      is AttentionItem.AlertRules -> if (lost != null) Reason.NOT_SENT else if (blind) Reason.BLIND else Reason.FAILING
      // An end that comes is snoozed until it has come.
      is AttentionItem.KubeconfigCertificate -> if (ended) Reason.FAILING else Reason.EXPIRING
      is AttentionItem.ServerCertificate -> if (ended) Reason.FAILING else Reason.EXPIRING
      is AttentionItem.ClocksApart -> ReasonClass.CLOCK
      // A pool that cannot launch at all is another trouble than one at its limits.
      // Claims stuck at the same step go together.
      // Groups backing off for the same error go together.
      // All targets down is worse than some; a selector that picks nothing is a trouble of its own.
      // Writes turned down is another trouble than writes that go through unchecked.
      is AttentionItem.Webhook -> if (failClosed) Reason.BLOCKED else Reason.SKIPPED
      is AttentionItem.ApiDown -> Reason.DOWN
      is AttentionItem.NoControl -> Reason.DOWN
      is AttentionItem.NoDns -> Reason.DOWN
      is AttentionItem.StuckNamespace -> ReasonClass.STUCK_NAMESPACE
      is AttentionItem.WaitingRequest -> Reason.PENDING
      is AttentionItem.NoAddress -> Reason.PENDING
      // Objects of one kind go together.
      is AttentionItem.NotReadyObject -> "$kind.$group"
      is AttentionItem.StuckAutoscaler -> if (most != null) Reason.AT_MOST else if (unread) Reason.UNREAD else Reason.CANNOT_SCALE
    }

/** The one machine that the pods of this item are on while another machine is open; null when there is none, or when it does not tell. */
private val AttentionItem.machine: String?
  get() =
    when (this) {
      is AttentionItem.FailingWorkload -> on
      is AttentionItem.StuckStarting -> on
      is AttentionItem.NotReadyWorkload -> on
      else -> null
    }

/** A card of Now: one item, or the items of one reason class in the same trouble. */
sealed interface AttentionEntry {
  val severity: Severity

  data class One(val item: AttentionItem) : AttentionEntry {
    override val severity: Severity
      get() = item.severity
  }

  data class Group(val reasonClass: String, val trouble: String, val items: List<AttentionItem>) : AttentionEntry {
    /** The worst of its items. */
    override val severity: Severity
      get() = items.minOf { it.severity }

    val key: String
      get() = "$reasonClass|$trouble"

    /** The namespaces of its items, empty for cluster-wide ones. */
    val namespaces: List<String>
      get() = items.map { it.id.namespace }.filter { it.isNotEmpty() }.distinct().sorted()

    /** The one machine that the pods of all its items are on while another machine is open: it may be what fails. */
    val machine: String?
      get() = items.map { it.machine }.distinct().singleOrNull()
  }
}

object AttentionGroups {
  /** Fewer similar items than this stay one card each. */
  const val MIN = 3

  /** A zone of fewer nodes is not told as down: its node is. */
  const val ZONE_MIN = 2

  /**
   * [items] as cards, worst first: [MIN] or more items of one reason class in the same trouble, or
   * the nodes of a zone that is down, make one group, where the first of them stood. The items of a module without a title for a group
   * stay one each.
   */
  fun entries(items: List<AttentionItem>): List<AttentionEntry> {
    fun groupOf(item: AttentionItem) = if (item is AttentionItem.OfModule && IntegrationModules.of(item.integration)?.groupTitle(item.trouble) == null) null else item.id.reasonClass to item.trouble
    val groups = items.groupBy(::groupOf).filter { (key, members) -> key != null && members.size >= if ((members.first() as? AttentionItem.NodeNotReady)?.zone != null) ZONE_MIN else MIN }
    val placed = mutableSetOf<Pair<String, String>>()
    return items
      .mapNotNull { item ->
        val key = groupOf(item)
        val members = groups[key]
        when {
          key == null || members == null -> AttentionEntry.One(item)
          placed.add(key) -> AttentionEntry.Group(key.first, key.second, members)
          else -> null
        }
      }
      .sortedBy { it.severity }
  }
}
