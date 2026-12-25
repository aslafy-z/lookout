package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KeptItems
import casa.nerds.lookout.kube.Labels
import casa.nerds.lookout.text.LoginsHidden
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

// Alertmanager API v2 (also served by vmalertmanager).

/** The severities that ask for someone now. */
private val CRITICAL = setOf("critical", "page")

@Serializable
data class AmAlert(
  @Serializable(with = Labels::class) val labels: Map<String, String> = emptyMap(),
  @Serializable(with = Labels::class) val annotations: Map<String, String> = emptyMap(),
  val startsAt: String? = null,
  val generatorURL: String? = null,
  val fingerprint: String = "",
  val status: AmStatus = AmStatus(),
  /** The other cluster this one is about, when several send to the Alertmanager ([AlertClusters]); it counts for nothing here. */
  @Transient val elsewhere: String? = null,
  /** How it ended, for one the metrics store remembers ([EndedAlerts]); null for those Alertmanager lists. */
  @Transient val ended: AlertEnd? = null,
) {
  val name: String
    get() = labels["alertname"] ?: "alert"

  val severity: String?
    get() = labels["severity"]

  val silenced: Boolean
    get() = status.silencedBy.isNotEmpty()

  /** The host of its `instance` when that is what it is about: it names nothing else, or only the node exporter's own pod. */
  val machine: String?
    get() {
      val exporter = labels["job"].orEmpty().contains(NODE_EXPORTER) || labels["container"].orEmpty().contains(NODE_EXPORTER)
      if (targetLabel != "instance" && !exporter || custom != null) return null
      return subject("instance")?.replace(PORT, "")?.removeSurrounding("[", "]")
    }

  /** Held back by another alert that fires, under an inhibit rule of Alertmanager. */
  val inhibited: Boolean
    get() = status.inhibitedBy.isNotEmpty()

  /** Notified for: not over, and neither silenced nor inhibited. */
  val firing: Boolean
    get() = !silenced && !inhibited && ended == null

  /**
   * Firing and of a severity that asks for someone. Severity `none` marks alerts that always
   * fire by design: the Watchdog of kube-prometheus-stack, which shows alerting works, and its
   * InfoInhibitor, which serves inhibit rules.
   */
  val counted: Boolean
    get() = firing && elsewhere == null && severity != "none"

  /** Firing and of a severity that asks for someone now: what red stands for wherever alerts are summed up. */
  val critical: Boolean
    get() = firing && elsewhere == null && status.state != "suppressed" && severity?.lowercase() in CRITICAL

  val summary: String?
    get() = annotations["summary"] ?: annotations["description"] ?: annotations["message"]

  /**
   * The custom resource the alert is about, whose name is its `name`, as its kind and its group:
   * kube-state-metrics says both of the kinds it is set to read, and the rules of cert-manager
   * are about a Certificate.
   */
  val custom: Pair<String, String>?
    get() {
      if (subject("name") == null) return null
      labels["customresource_kind"]?.let { return it to labels["customresource_group"].orEmpty() }
      val certificate = name.startsWith(CERTIFICATE_ALERT) || generatorURL.orEmpty().contains(CERTIFICATE_METRIC)
      return if (certificate) "Certificate" to CertManagerPages.GROUP else null
    }

  /**
   * The label that names what the alert is about. A claim, a workload or any other object comes before
   * `pod` and `node`, which are often the exporter's own (kube-state-metrics, the kubelet), and a node
   * before the pod it was [measured] by.
   */
  val targetLabel: String?
    get() {
      if (custom != null) return "name"
      return TARGET_LABELS.firstOrNull { subject(it) != null }?.let { if (it == "pod" && measured && subject("node") != null) "node" else it }
    }

  /** Whether its `pod` is the exporter that counts the objects or measures the machines of the cluster, by its name: a rule may drop the scrape job. */
  val measured: Boolean
    get() = subject("pod").orEmpty().let { pod -> EXPORTERS.any { it in pod } }

  /** The container the alert is about, when it says which: that of an exporter which measured another pod is none. */
  val container: String?
    get() = labels["exported_container"] ?: labels["container"]?.takeIf { name -> "exported_pod" !in labels && (measured || EXPORTERS.none { it in name }) }

  /** The object the alert names. */
  val target: String?
    get() = targetLabel?.let(::subject)

  val targetNamespace: String?
    get() = subject("namespace")

  /** A scrape that keeps the exporter's labels next to the object's prefixes the latter with `exported_`. */
  fun subject(label: String): String? = labels["exported_$label"] ?: labels[label]
}

private const val NODE_EXPORTER = "node-exporter"
private val EXPORTERS = listOf("kube-state-metrics", NODE_EXPORTER)
private val PORT = Regex(""":\d+$""")
private val TARGET_LABELS =
  listOf(
    "persistentvolumeclaim", "deployment", "statefulset", "daemonset", "cronjob", "job_name", "horizontalpodautoscaler", "poddisruptionbudget", "resourcequota", "persistentvolume", "pod", "node",
    "instance", "service",
  )

/** The alerts of the rules cert-manager publishes on a Certificate: CertManagerCertExpirySoon, CertManagerCertNotReady. */
private const val CERTIFICATE_ALERT = "CertManagerCert"

/** What the metrics of cert-manager on a Certificate start with, as the address of an alert's expression has them. */
private const val CERTIFICATE_METRIC = "certmanager_certificate_"

/** [silencedBy] holds the ids of silences, [inhibitedBy] the fingerprints of the alerts that inhibit this one. */
@Serializable
data class AmStatus(val state: String = "", val silencedBy: List<String> = emptyList(), val inhibitedBy: List<String> = emptyList())

/** One condition of a silence: [isEqual] false negates it, [isRegex] reads [value] as a regular expression of the whole value. */
@Serializable
data class AmMatcher(val name: String, val value: String, val isRegex: Boolean = false, val isEqual: Boolean = true) {
  /** The matcher as Alertmanager writes it: `name="value"`, `name=~"value"`, `name!="value"`, `name!~"value"`. */
  val text: String
    get() = "$name$operator\"$value\""

  /** `=`, `=~`, `!=` or `!~`. */
  val operator: String
    get() = (if (isEqual) "=" else "!") + (if (isRegex) "~" else if (isEqual) "" else "=")
}

@Serializable
data class AmSilence(
  val id: String = "",
  val matchers: List<AmMatcher> = emptyList(),
  val startsAt: String? = null,
  val endsAt: String? = null,
  val createdBy: String = "",
  val comment: String = "",
  val status: AmSilenceStatus = AmSilenceStatus(),
)

/** [state] is active, pending (not started yet) or expired. */
@Serializable data class AmSilenceStatus(val state: String = "")

// Argo CD Application (argoproj.io/v1alpha1).

@Serializable data class ArgoAppList(@Serializable(with = KeptItems::class) val items: List<ArgoApp> = emptyList())

@Serializable
data class ArgoApp(
  val metadata: ArgoMeta = ArgoMeta(),
  val spec: ArgoSpec = ArgoSpec(),
  val status: ArgoStatus = ArgoStatus(),
  /** The operation asked of the controller, there until it is done. */
  val operation: kotlinx.serialization.json.JsonObject? = null,
) {
  /** An operation is asked for or running: no other can start. */
  val busy: Boolean
    get() = operation != null || status.operationState?.phase in setOf("Running", "Terminating")

  val sync: String
    get() = status.sync.status ?: "Unknown"

  val health: String
    get() = status.health.status ?: "Unknown"

  /** Argo CD syncs the app on its own: an `automated` block that Argo CD 3's `enabled: false` does not turn off. */
  val autoSync: Boolean
    get() = drift != ArgoDrift.MANUAL

  /** Auto-sync was turned off and what it was set to is still there: in its block, or where Lookout keeps it ([ArgoWrites.AUTO_SYNC_KEPT]). */
  val autoSyncOff: Boolean
    get() = !autoSync && (spec.syncPolicy?.automated != null || ArgoWrites.AUTO_SYNC_KEPT in metadata.annotations)

  /**
   * What becomes of a live edit to an object the app manages. Argo CD 3 keeps an `automated`
   * block turned off with `enabled: false`: that app syncs by hand.
   */
  val drift: ArgoDrift
    get() {
      val automated = spec.syncPolicy?.automated ?: return ArgoDrift.MANUAL
      fun flag(name: String) = (automated[name] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull()
      return when {
        flag("enabled") == false -> ArgoDrift.MANUAL
        flag("selfHeal") == true -> ArgoDrift.REVERTED
        else -> ArgoDrift.NEXT_SYNC
      }
    }
}

/** What Argo CD does with a live edit to an object an app manages. */
enum class ArgoDrift {
  /** Self-heal syncs the object back. */
  REVERTED,
  /** Auto-sync without self-heal: the edit stays, out of sync, until the source changes and the app syncs. */
  NEXT_SYNC,
  /** No auto-sync: the edit stays, out of sync, until someone syncs. */
  MANUAL,
}

/**
 * [annotations] hold `argocd.argoproj.io/refresh` while a refresh is asked and the controller has
 * not done it yet. [autoSyncOffBy] is who turned auto-sync off ([ArgoSyncOff]).
 */
@Serializable
data class ArgoMeta(
  val name: String = "",
  val namespace: String = "",
  val creationTimestamp: String? = null,
  val annotations: Map<String, String> = emptyMap(),
  @SerialName("managedFields") @Serializable(with = ArgoSyncOff::class) val autoSyncOffBy: ArgoOff = ArgoOff(),
  val deletionTimestamp: String? = null,
  val finalizers: List<String> = emptyList(),
)

@Serializable
data class ArgoSpec(
  val project: String = "",
  val source: ArgoSource? = null,
  val sources: List<ArgoSource> = emptyList(),
  val syncPolicy: ArgoSyncPolicy? = null,
  val destination: ArgoDestination? = null,
)

/** Where an app deploys: a cluster by its API [server] or its [name] in Argo CD, and a [namespace]. */
@Serializable data class ArgoDestination(val server: String? = null, val name: String? = null, val namespace: String? = null)

/** Where manifests come from: a [path] of a Git repository or a [chart] of a Helm one; [ref] names a source others read values from. */
@Serializable
data class ArgoSource(val repoURL: String = "", val path: String? = null, val targetRevision: String? = null, val chart: String? = null, val ref: String? = null)

@Serializable data class ArgoSyncPolicy(val automated: kotlinx.serialization.json.JsonObject? = null, val syncOptions: List<String> = emptyList())

@Serializable
data class ArgoStatus(
  val sync: ArgoSync = ArgoSync(),
  val health: ArgoHealth = ArgoHealth(),
  val conditions: List<ArgoCondition> = emptyList(),
  val resources: List<ArgoResource> = emptyList(),
  val history: List<ArgoHistory> = emptyList(),
  val operationState: ArgoOperation? = null,
  /** When the controller last compared the app with its source, to the second. */
  val reconciledAt: String? = null,
)

/** The revision the live state was compared with; an app with several sources has one of [revisions] per source. */
@Serializable data class ArgoSync(val status: String? = null, val revision: String? = null, val revisions: List<String> = emptyList())

/** [lastTransitionTime] is when an app took its [status]; Argo CD writes it since 2.14, on the app only. */
@Serializable data class ArgoHealth(val status: String? = null, @Serializable(with = LoginsHidden::class) val message: String? = null, val lastTransitionTime: String? = null)

/** Something the controller has to say about the app: [type] ends with Error or Warning. */
@Serializable data class ArgoCondition(val type: String = "", @Serializable(with = LoginsHidden::class) val message: String = "", val lastTransitionTime: String? = null)

@Serializable
data class ArgoResource(
  val group: String = "",
  val kind: String = "",
  val namespace: String? = null,
  val name: String = "",
  val status: String? = null,
  val health: ArgoHealth? = null,
  /** A hook of the sync (a PreSync Job...), which the sync runs rather than applies. */
  val hook: Boolean = false,
  /** Its `argocd.argoproj.io/sync-wave`; Argo CD leaves out wave 0. */
  val syncWave: Long? = null,
  /** Live but no longer in the source: only a sync that prunes deletes it. */
  val requiresPruning: Boolean = false,
  /** Argo CD deletes the app only once a person approved it ([ArgoApprovals]). */
  val requiresDeletionConfirmation: Boolean = false,
)

/** One finished sync, as the app keeps it: what was deployed, from where, and who asked. */
@Serializable
data class ArgoHistory(
  val id: Long = 0,
  val revision: String? = null,
  val revisions: List<String> = emptyList(),
  val source: ArgoSource? = null,
  val sources: List<ArgoSource> = emptyList(),
  val deployedAt: String? = null,
  val initiatedBy: ArgoInitiator? = null,
)

/** Who started an operation: a [username], or the controller itself when [automated]. */
@Serializable data class ArgoInitiator(val username: String? = null, val automated: Boolean = false)

@Serializable
data class ArgoOperation(
  val phase: String? = null,
  @Serializable(with = LoginsHidden::class) val message: String? = null,
  val startedAt: String? = null,
  val finishedAt: String? = null,
  val syncResult: ArgoSyncResult? = null,
  /** How many times it was tried again. [syncResult] is of the last try alone. */
  val retryCount: Int = 0,
  /** The operation as it was asked: who asked, and what of the app a sync is limited to. */
  val operation: ArgoOperationAsk? = null,
)

@Serializable data class ArgoOperationAsk(val initiatedBy: ArgoInitiator? = null, val sync: ArgoSyncAsk? = null)

/** A sync limited to [resources] when there are some; [syncOptions] are the ones it runs with. */
@Serializable data class ArgoSyncAsk(val resources: List<ArgoSyncTarget> = emptyList(), val syncOptions: List<String> = emptyList())

@Serializable data class ArgoSyncTarget(val group: String = "", val kind: String = "", val namespace: String? = null, val name: String = "")

/** What a sync applied, and the revision it synced to; an app with several sources has one of [revisions] per source. */
@Serializable data class ArgoSyncResult(val resources: List<ArgoSyncResource> = emptyList(), val revision: String? = null, val revisions: List<String> = emptyList())

/**
 * What a sync did to one object: [status] is Synced, SyncFailed, Pruned or PruneSkipped. A hook
 * ([hookType] PreSync, Sync, PostSync, SyncFail...) has [hookPhase], how its run ended.
 */
@Serializable
data class ArgoSyncResource(
  val group: String = "",
  val kind: String = "",
  val namespace: String? = null,
  val name: String = "",
  val status: String? = null,
  @Serializable(with = LoginsHidden::class) val message: String? = null,
  val hookType: String? = null,
  val hookPhase: String? = null,
  val syncPhase: String? = null,
)

// Rook Ceph (ceph.rook.io/v1).

@Serializable data class CephClusterList(@Serializable(with = KeptItems::class) val items: List<CephCluster> = emptyList())

@Serializable data class CephCluster(val metadata: ArgoMeta = ArgoMeta(), val status: CephClusterStatus = CephClusterStatus(), val spec: CephClusterSpec = CephClusterSpec())

/** The part of a CephCluster's spec that says how often the operator checks its health. */
@Serializable data class CephClusterSpec(val healthCheck: CephHealthCheck = CephHealthCheck())

@Serializable data class CephHealthCheck(val daemonHealth: CephDaemonHealth = CephDaemonHealth())

@Serializable data class CephDaemonHealth(val status: CephStatusCheck = CephStatusCheck())

@Serializable data class CephStatusCheck(val disabled: Boolean = false, val interval: String? = null)

@Serializable
data class CephClusterStatus(
  val phase: String? = null,
  val message: String? = null,
  val ceph: CephHealth = CephHealth(),
  val version: CephVersion? = null,
  /** `Error` once the operator failed on the cluster: the phase stays `Progressing`, [message] is the error. */
  val state: String? = null,
)

@Serializable
data class CephHealth(
  val health: String? = null,
  val details: Map<String, CephCheck> = emptyMap(),
  val capacity: CephCapacity = CephCapacity(),
  val lastChecked: String? = null,
)

@Serializable data class CephCheck(val message: String = "", val severity: String = "")

@Serializable data class CephCapacity(val bytesUsed: Long = 0, val bytesAvailable: Long = 0, val bytesTotal: Long = 0)

@Serializable data class CephVersion(val version: String? = null)

// Discovery.

@Serializable data class ApiGroupList(val groups: List<ApiGroup> = emptyList())

/** A group of `/apis`: [versions] are all it serves, [preferredVersion] the one to read when nothing asks for another. */
@Serializable
data class ApiGroup(val name: String = "", val versions: List<GroupVersion> = emptyList(), val preferredVersion: GroupVersion? = null) {
  /** Every version served, the preferred one first. */
  fun ordered(): List<String> = (listOfNotNull(preferredVersion?.version) + versions.map { it.version }).filter { it.isNotEmpty() }.distinct()
}

@Serializable data class GroupVersion(val version: String = "")

@Serializable data class ServiceList(val items: List<ServiceItem> = emptyList())

@Serializable data class ServiceItem(val metadata: ServiceMeta = ServiceMeta(), val spec: ServiceSpec = ServiceSpec())

@Serializable data class ServiceMeta(val name: String = "", val namespace: String = "", val labels: Map<String, String> = emptyMap())

@Serializable data class ServiceSpec(val ports: List<ServicePort> = emptyList(), val selector: Map<String, String>? = null)

@Serializable data class ServicePort(val port: Int = 0)

/** An alert of a rule: its [state] ("pending", "firing"), since when its expression holds, and its [labels]. */
@Serializable data class RuleAlert(val state: String = "", val activeAt: String = "", @Serializable(with = Labels::class) val labels: Map<String, String> = emptyMap())

/** What `/api/v1/rules` of vmalert or Prometheus answers: the rule groups and each rule's own health. */
@Serializable data class RulesReply(val data: RulesData = RulesData())

@Serializable data class RulesData(@Serializable(with = KeptItems::class) val groups: List<RuleGroup> = emptyList())

@Serializable data class RuleGroup(val name: String = "", val rules: List<RuleState> = emptyList())

/** [health] is "ok", "err" or "unknown" (not evaluated yet); [lastError] says why the last evaluation failed. [query] is its expression, [labels] what it adds to its alerts, [annotations] what they say, as templates. */
@Serializable
data class RuleState(
  val name: String = "",
  val type: String = "",
  val health: String = "",
  val lastError: String = "",
  /** How long its expression holds before its [alerts] fire, in seconds. */
  val duration: Double = 0.0,
  val alerts: List<RuleAlert> = emptyList(),
  val query: String = "",
  @Serializable(with = Labels::class) val labels: Map<String, String> = emptyMap(),
  @Serializable(with = Labels::class) val annotations: Map<String, String> = emptyMap(),
)
