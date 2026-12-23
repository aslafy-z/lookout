package casa.nerds.lookout.kube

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
  const val STUCK_DELETION = "stuck-deletion"
  const val STUCK_STARTING = "stuck-starting"
  const val PODS_NOT_READY = "pods-not-ready"
  const val SHORT = "short"
  const val CLAIM = "claim"
  const val VOLUME = "volume"
  const val FLUX = "flux"
  const val VELERO = "velero"
  const val KOPIUR = "kopiur"
  const val CROSSPLANE = "crossplane"
  const val HELM = "helm"
  const val TALOS_SERVICE = "talos-service"
  const val TALOS_TIME = "talos-time"
  const val TALOS_STAGE = "talos-stage"
  const val TALOS_DRIFT = "talos-drift"
  const val ETCD = "etcd"
  const val ALERT = "alert"
  const val GITOPS = "gitops"
  const val STORAGE = "storage"
  const val CERTIFICATE = "certificate"
  const val DATABASE = "database"
  const val OOM_BELOW_TARGET = "oom-below-target"
  const val ALERT_RULES = "alert-rules"
  const val KUBECONFIG_CERTIFICATE = "kubeconfig-certificate"
  const val NODE_POOL = "node-pool"
  const val NODE_CLAIM = "node-claim"
  const val AUTOSCALER = "autoscaler"
  const val NODE_GROUP = "node-group"
  const val SCRAPE = "scrape"
  const val WEBHOOK = "webhook"
  const val ARGO_UNDER_WAY = "argo-under-way"
}

/** The values of [AttentionItem.trouble] that are not the cluster's own words. */
object Reason {
  const val CRASH = "crash"
  const val JOB = "job"
  const val IMAGE = "image"
  const val CONFIG = "config"
  const val FAILING = "failing"
  const val EXPIRING = "expiring"
  const val DEGRADED = "degraded"
  const val PENDING = "pending"
  const val PACKAGE = "package"
  const val NO_CLASS = "no-class"
  const val SUSPENDED = "suspended"
  const val NO_MARGIN = "no-margin"
  const val FIRING = "firing"
  const val BLIND = "blind"
  const val HEALTH_UNKNOWN = "health-unknown"
  const val PROGRESSING = "progressing"
  const val SYNC_RUNNING = "sync-running"
  const val FILLING = "filling"
  const val FULL = "full"
  const val AT_LIMIT = "at-limit"
  const val BLOCKED = "blocked"
  const val DOWN = "down"
  const val SELECTS_NOTHING = "selects-nothing"
  const val SKIPPED = "skipped"

  private val IMAGE_REASONS = setOf("ImagePullBackOff", "ErrImagePull", "InvalidImageName")
  private val CONFIG_REASONS = setOf("CreateContainerConfigError", "CreateContainerError", "RunContainerError")

  /** A crash loop reads CrashLoopBackOff, Error or OOMKilled from one poll to the next: one reason. */
  fun ofFailure(problem: String): String =
    when (problem) {
      in IMAGE_REASONS -> IMAGE
      in CONFIG_REASONS -> CONFIG
      else -> CRASH
    }
}

val AttentionItem.id: ItemId
  get() =
    when (this) {
      is AttentionItem.FailingWorkload -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.FAILING)
      is AttentionItem.FailedJob -> ItemId("Job", namespace, name, ReasonClass.FAILING)
      is AttentionItem.FailingCronJob -> ItemId("CronJob", namespace, name, ReasonClass.FAILED_RUNS)
      is AttentionItem.Unschedulable -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.UNSCHEDULABLE)
      is AttentionItem.NodeNotReady -> ItemId("Node", "", node.metadata.name, ReasonClass.NOT_READY)
      is AttentionItem.NodePressure -> ItemId("Node", "", node, ReasonClass.PRESSURE)
      is AttentionItem.NodeCordoned -> ItemId("Node", "", node, ReasonClass.CORDONED)
      is AttentionItem.StuckDeletion -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.STUCK_DELETION)
      is AttentionItem.StuckStarting -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.STUCK_STARTING)
      is AttentionItem.NotReadyWorkload -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.PODS_NOT_READY)
      is AttentionItem.ShortWorkload -> ItemId(workload.kind, workload.namespace, workload.name, ReasonClass.SHORT)
      is AttentionItem.PendingClaim -> ItemId("PersistentVolumeClaim", namespace, name, ReasonClass.CLAIM)
      is AttentionItem.VolumeFilling -> ItemId("PersistentVolumeClaim", namespace, name, ReasonClass.VOLUME)
      is AttentionItem.Alert -> ItemId("Alert", "", name, ReasonClass.ALERT)
      is AttentionItem.TalosServices -> ItemId("Machine", "", machine, ReasonClass.TALOS_SERVICE)
      is AttentionItem.TalosTime -> ItemId("Machine", "", machine, ReasonClass.TALOS_TIME)
      is AttentionItem.TalosStage -> ItemId("Machine", "", machine, ReasonClass.TALOS_STAGE)
      is AttentionItem.TalosDrift -> ItemId("Talos", "", "versions", ReasonClass.TALOS_DRIFT)
      is AttentionItem.Etcd -> ItemId("etcd", "", "etcd", ReasonClass.ETCD)
      is AttentionItem.Flux -> ItemId(kind, namespace, name, ReasonClass.FLUX)
      is AttentionItem.Velero -> ItemId(kind, namespace, name, ReasonClass.VELERO, if (trouble == VeleroTrouble.SCHEDULE_LATE || trouble == VeleroTrouble.SCHEDULE_INVALID) ItemId.TIMING else "")
      is AttentionItem.Kopiur -> ItemId(kind, namespace, name, ReasonClass.KOPIUR, if (trouble == KopiurTrouble.SCHEDULE_LATE || trouble == KopiurTrouble.SCHEDULE_BLOCKED) ItemId.TIMING else "")
      is AttentionItem.Crossplane -> ItemId(kind, namespace, name, ReasonClass.CROSSPLANE)
      is AttentionItem.HelmRelease -> ItemId("Release", namespace, name, ReasonClass.HELM)
      is AttentionItem.GitOpsApp -> ItemId("Application", namespace, name, ReasonClass.GITOPS)
      is AttentionItem.Storage -> ItemId("CephCluster", namespace, name, ReasonClass.STORAGE)
      is AttentionItem.Certificate -> ItemId("Certificate", namespace, name, ReasonClass.CERTIFICATE)
      is AttentionItem.Database -> ItemId("Cluster", namespace, name, ReasonClass.DATABASE)
      is AttentionItem.OomBelowTarget -> ItemId(kind, namespace, workload, ReasonClass.OOM_BELOW_TARGET)
      is AttentionItem.AlertRules -> ItemId("AlertRules", "", engine, ReasonClass.ALERT_RULES)
      is AttentionItem.KubeconfigCertificate -> ItemId("Kubeconfig", "", "client-certificate", ReasonClass.KUBECONFIG_CERTIFICATE)
      is AttentionItem.NodePool -> ItemId("NodePool", "", name, ReasonClass.NODE_POOL)
      is AttentionItem.NodeClaim -> ItemId("NodeClaim", "", name, ReasonClass.NODE_CLAIM)
      is AttentionItem.ClusterAutoscaler -> ItemId("ClusterAutoscaler", namespace, "cluster-autoscaler", ReasonClass.AUTOSCALER)
      is AttentionItem.NodeGroupBackoff -> ItemId("NodeGroup", namespace, group, ReasonClass.NODE_GROUP)
      is AttentionItem.Scrape -> ItemId(kind, namespace, name, ReasonClass.SCRAPE)
      is AttentionItem.Webhook -> ItemId(kind, "", name, ReasonClass.WEBHOOK)
      is AttentionItem.ArgoUnderWay -> ItemId("Application", namespace, name, ReasonClass.ARGO_UNDER_WAY)
    }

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
      is AttentionItem.Unschedulable -> ReasonClass.UNSCHEDULABLE
      is AttentionItem.NodeNotReady -> ReasonClass.NOT_READY
      // Nodes short of the same things go together, and one more pressure is a change.
      is AttentionItem.NodePressure -> conditions.joinToString("+")
      is AttentionItem.NodeCordoned -> ReasonClass.CORDONED
      is AttentionItem.StuckDeletion -> ReasonClass.STUCK_DELETION
      is AttentionItem.StuckStarting -> ReasonClass.STUCK_STARTING
      is AttentionItem.NotReadyWorkload -> ReasonClass.PODS_NOT_READY
      // None available and some missing are told apart by the severity, which a snooze watches too.
      is AttentionItem.ShortWorkload -> ReasonClass.SHORT
      is AttentionItem.PendingClaim -> if (classMissing) Reason.NO_CLASS else Reason.PENDING
      // Volumes about to refuse writes are grouped apart from the ones filling up.
      is AttentionItem.VolumeFilling -> if (severity == Severity.FAIL) Reason.FULL else Reason.FILLING
      is AttentionItem.Alert -> Reason.FIRING
      // Machines with the same services down go together, and one more service down is a change.
      is AttentionItem.TalosServices -> services.joinToString("+")
      is AttentionItem.TalosTime -> ReasonClass.TALOS_TIME
      // Machines stuck in the same stage go together, and another stage is a change.
      is AttentionItem.TalosStage -> stage
      // Another set of versions is a change: an upgrade went on, or a machine came back on an old one.
      is AttentionItem.TalosDrift -> versions.sorted().joinToString("+")
      is AttentionItem.Etcd -> if (alarms.isEmpty()) Reason.NO_MARGIN else alarms.joinToString("+")
      is AttentionItem.Flux -> if (failing) Reason.FAILING else Reason.SUSPENDED
      is AttentionItem.Velero -> trouble
      is AttentionItem.Kopiur -> trouble
      is AttentionItem.Crossplane -> trouble
      // A release that failed and one that stopped half way are two troubles.
      is AttentionItem.HelmRelease -> if (since == null) Reason.FAILING else Reason.PENDING
      // The worst thing about the app: its health, then its sync, then the type of the error Argo CD
      // reports (apps with a ComparisonError go together, apart from those with a SyncError).
      is AttentionItem.GitOpsApp ->
        when {
          failing -> health
          sync == "OutOfSync" -> sync
          condition != null -> condition
          health == "Unknown" -> Reason.HEALTH_UNKNOWN
          syncingSince != null -> Reason.SYNC_RUNNING
          progressingSince != null -> Reason.PROGRESSING
          else -> sync
        }
      is AttentionItem.Storage -> if (uncheckedSince != null) "$health unchecked" else health
      is AttentionItem.Certificate -> if (failing) Reason.FAILING else Reason.EXPIRING
      is AttentionItem.Database -> if (failing) Reason.FAILING else Reason.DEGRADED
      is AttentionItem.OomBelowTarget -> ReasonClass.OOM_BELOW_TARGET
      // Every rule silent is worse than some: going blind is a change a snooze does not cover.
      is AttentionItem.AlertRules -> if (blind) Reason.BLIND else Reason.FAILING
      // An end that comes is snoozed until it has come.
      is AttentionItem.KubeconfigCertificate -> if (ended) Reason.FAILING else Reason.EXPIRING
      // A pool that cannot launch at all is another trouble than one at its limits.
      is AttentionItem.NodePool -> if (blocked != null) Reason.BLOCKED else Reason.AT_LIMIT
      // Claims stuck at the same step go together.
      is AttentionItem.NodeClaim -> stage
      is AttentionItem.ClusterAutoscaler -> state
      // Groups backing off for the same error go together.
      is AttentionItem.NodeGroupBackoff -> code ?: ReasonClass.NODE_GROUP
      // All targets down is worse than some; a selector that picks nothing is a trouble of its own.
      is AttentionItem.Scrape -> if (empty) Reason.SELECTS_NOTHING else if (failing) Reason.FAILING else Reason.DOWN
      // Writes turned down is another trouble than writes that go through unchecked.
      is AttentionItem.Webhook -> if (failClosed) Reason.BLOCKED else Reason.SKIPPED
      // Apps that sync go together, apart from the ones Progressing once their sync is done.
      is AttentionItem.ArgoUnderWay -> if (stage != null) Reason.SYNC_RUNNING else Reason.PROGRESSING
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
  }
}

object AttentionGroups {
  /** Fewer similar items than this stay one card each. */
  const val MIN = 3

  /**
   * [items] as cards, worst first: [MIN] or more items of one reason class in the same trouble
   * make one group, where the first of them stood. Ceph health is never grouped: each cluster
   * has its own checks.
   */
  fun entries(items: List<AttentionItem>): List<AttentionEntry> {
    fun groupOf(item: AttentionItem) = if (item is AttentionItem.Storage) null else item.id.reasonClass to item.trouble
    val groups = items.groupBy(::groupOf).filter { (key, members) -> key != null && members.size >= MIN }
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
