package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/** What a condition says of its object, worst first. */
enum class Verdict {
  /** What the object is for does not hold: Ready False, a Job that failed. */
  BROKEN,

  /** It asks for a look: a node under disk pressure. */
  LOOK,

  /** Not known, or a controller works on it. */
  WAITING,

  /** As it should be, or a fact that asks nothing of a person. */
  FINE,
}

/**
 * A condition read for a person: its [verdict], what it means in Lookout's words ([words], null
 * for a type Lookout does not know, which shows as the cluster writes it), and since when.
 */
data class ConditionReading(val type: String, val status: String, val verdict: Verdict, val words: Txt?, val reason: String?, val message: String?, val since: Instant?) {
  /** As `kubectl wait --for=condition=` takes it. */
  val written: String
    get() = "$type=$status"

  /** How a list names it: its type alone while it holds, as `kubectl describe` heads it, else with its status. */
  val told: String
    get() = if (status == "True") type else written

  /** What it is called beside others: its type while it holds, else what that means ("In use" for Unused=False). */
  val short: Txt
    get() = if (status == "True") raw(type) else words ?: raw(written)
}

/** The conditions of any object, read the same way whatever its kind. */
object ConditionReadings {
  /** [conditions] worst first, the newest change first within a rank, without what a Job goes through once it ended ([ENDS]). */
  fun of(conditions: List<Condition>): List<ConditionReading> {
    val held = conditions.filter { it.status == "True" }.mapTo(HashSet()) { it.type }
    return conditions.filterNot { c -> ENDS[c.type]?.let { it in held } == true }.map(::read).sortedWith(compareBy<ConditionReading> { it.verdict }.thenByDescending { it.since ?: Instant.EPOCH })
  }

  fun read(c: Condition): ConditionReading = ConditionReading(c.type, c.status, verdict(c), words(c)?.let(::txt), c.reason, c.message, c.since)

  private fun verdict(c: Condition): Verdict {
    val yes = c.status == "True"
    return when {
      c.neutral || c.type.substringAfterLast('/') in FACTS || (!yes && c.reason in AT_REST) -> Verdict.FINE
      !yes && c.reason in ON_ITS_WAY -> Verdict.WAITING
      // Over because it failed, or under way for good as what it waits for failed.
      c.type in PASSING -> if (stopped(c)) Verdict.LOOK else if (yes) Verdict.WAITING else Verdict.FINE
      c.type in ALARMS -> if (yes) Verdict.LOOK else Verdict.FINE
      !yes && c.status != "False" -> Verdict.WAITING
      c.type in UNDER_WAY -> if (yes) Verdict.WAITING else if (c.type == "Issuing" && c.reason == "Failed") Verdict.LOOK else Verdict.FINE
      c.type == "Progressing" -> if (yes) Verdict.FINE else if (c.reason == PAST_DEADLINE) Verdict.BROKEN else if (stopped(c)) Verdict.LOOK else Verdict.FINE
      // Crossplane, told by a person to leave the object alone.
      c.type == "Synced" && c.reason == "ReconcilePaused" -> Verdict.LOOK
      // The kubelet tries again as room frees up, unless the machine can never hold it.
      c.type == "PodResizePending" -> if (!yes) Verdict.FINE else if (c.reason == "Infeasible") Verdict.LOOK else Verdict.WAITING
      c.trouble || c.type in WAITS -> if (!yes) Verdict.FINE else if (c.type in BREAKS) Verdict.BROKEN else Verdict.LOOK
      yes -> Verdict.FINE
      c.type in MAIN -> Verdict.BROKEN
      c.reason in NOT_YET -> Verdict.WAITING
      else -> Verdict.LOOK
    }
  }

  private fun stopped(c: Condition): Boolean = c.reason?.let(STOPPED::containsMatchIn) == true

  private fun words(c: Condition): Int? {
    val (yes, no) = WORDS[c.type] ?: return null
    return when {
      c.type == "Progressing" && c.status == "True" && c.reason == "NewReplicaSetAvailable" -> R.string.cond_rolled_out
      c.type == "Progressing" && c.reason == PAST_DEADLINE -> R.string.cond_rollout_late
      c.type == "Issuing" && c.status == "False" && c.reason != "Failed" -> R.string.cond_issued
      c.type == "ScalingActive" && c.reason == Autoscalers.DISABLED -> R.string.cond_scaling_off
      c.type == "PodResizePending" && c.status == "True" && c.reason == "Infeasible" -> R.string.cond_pod_resize_impossible
      c.status == "True" -> yes
      c.status == "False" -> no
      else -> null
    }
  }

  /** What the controller of a Job writes while the last pods stop, by what it then ends in with the same reason and message. */
  private val ENDS = mapOf("FailureTarget" to "Failed", "SuccessCriteriaMet" to "Complete")

  /** What the headline of an object that does not work says already. */
  private val HEADLINE = setOf("Ready", "ContainersReady", "Available", "Failed", "FailureTarget")

  /** What the headline of a disruption budget always says, in words of its own. */
  private const val BUDGET = "DisruptionAllowed"

  private const val PAST_DEADLINE = "ProgressDeadlineExceeded"

  /** The conditions that say whether an object of their kind works. */
  private val MAIN = setOf("Ready", "Available", "Healthy", "Synced", "Established")

  /** Named after a problem that stops the object, not one it lives with. */
  private val BREAKS = setOf("Failed", "Stalled", "ReplicaFailure", "NotReady")

  /** True while a controller, the kubelet, the cloud or the person who looks after a machine works on it, False once it is done or was not needed. */
  private val UNDER_WAY =
    setOf("Reconciling", "Issuing", "Resizing", "ModifyingVolume", "AllContainersRestarting", "GracefulNodeShutdownInProgress", "DrainInProgress", "MaintenanceInProgress", "VMEventScheduled")

  /** Named after what the object waits for: fine when False. */
  private val WAITS = setOf("FileSystemResizePending", "DisruptionTarget", "NamespaceContentRemaining", "NamespaceFinalizersRemaining", "NonStructuralSchema")

  /**
   * What an object goes through, True while it does: False, or Unknown as nobody ever asked for it, is an object
   * at rest. An autoscaler paused by a person, a cluster that adds or replaces machines, a volume being restored, a
   * pod given other requests or limits, volumes a job leaves for its next run.
   */
  private val PASSING =
    setOf("Paused", "RollingUpdate", "RollingOut", "ScalingUp", "ScalingDown", "Remediating", "Deleting", "Restore", "WaitForBackingImage", "OfflineRebuilding", "ReplacementHeld", "HeldByOtherRun", "PodResizeInProgress", "VolumesSkipped")

  /** What is out of the ordinary, True once it is there: an autoscaler that lost its metric and keeps to a set count, a warning of the operator. */
  private val ALARMS = setOf("Fallback", "TooManySnapshots", "MassDeletionHeld", "FanoutCapped", "TimezoneDefaultAmbiguous", "Warning", "ReconciliationPaused", "Dangling", "SchedulingBlocked")

  /** Why a condition is False on an object with nothing to do: an autoscaler whose workload is at 0, on purpose or as no trigger is active, a revision without traffic. */
  private val AT_REST = setOf(Autoscalers.DISABLED, "ScalerNotActive", "ScalerCooldown", "NoTraffic")

  /** What a controller gives as the reason both ways, where False only says that an update is not over. */
  private val ON_ITS_WAY = setOf("RolloutCompleted", "RolloutHealthy")

  /** Why a condition is False on an object whose turn has not come: a Job its queue has no room for yet. */
  private val NOT_YET = setOf("Pending", "Waiting", "InProgress", "Progressing")

  /** What the reason of a rollout, or of anything an object goes through, holds when it stopped. An operator that has nothing left to roll out writes Progressing=False too (AsExpected). */
  private val STOPPED = Regex("Fail|Error|Abort|Exceeded|Invalid|Blocked")

  /**
   * Facts that ask nothing, whichever way they hold: a claim in use, a Job held or let go by its queue, an autoscaler at
   * its limit or that brought its workload to 0, how a CRD of the Kubernetes groups was approved, the addresses of a
   * pool (counted in the message), how the last update was made, a machine somebody emptied or means to work on.
   */
  private val FACTS =
    setOf(
      "Unused", "Suspended", "ScalingLimited", "ScaledToZero", "KubernetesAPIApprovalPolicyConformant", "IPsTotal", "IPsAvailable", "IPsUsed", "RecreateUpdateUsed", "LiveMigratable",
      "Drained", "MaintenancePlanned",
    )

  /** What a type means when True and when False. Any other type shows as written: a rule that makes words says things that are not true. */
  private val WORDS =
    mapOf(
      "Ready" to (R.string.cond_ready to R.string.cond_not_ready),
      "Available" to (R.string.cond_available to R.string.cond_not_available),
      "Progressing" to (R.string.cond_rolling_out to R.string.cond_not_rolling_out),
      "ReplicaFailure" to (R.string.cond_pods_refused to R.string.cond_pods_created),
      "MemoryPressure" to (R.string.cond_memory_pressure to R.string.cond_no_memory_pressure),
      "DiskPressure" to (R.string.cond_disk_pressure to R.string.cond_no_disk_pressure),
      "PIDPressure" to (R.string.cond_pid_pressure to R.string.cond_no_pid_pressure),
      "NetworkUnavailable" to (R.string.cond_no_network to R.string.cond_network),
      "PodScheduled" to (R.string.cond_scheduled to R.string.cond_not_scheduled),
      "Initialized" to (R.string.cond_initialized to R.string.cond_not_initialized),
      "ContainersReady" to (R.string.cond_containers_ready to R.string.cond_containers_not_ready),
      "DisruptionTarget" to (R.string.cond_evicting to R.string.cond_not_evicting),
      "Complete" to (R.string.cond_complete to R.string.cond_not_complete),
      "Failed" to (R.string.cond_failed to R.string.cond_not_failed),
      "FailureTarget" to (R.string.cond_failure_target to R.string.cond_not_failed),
      "SuccessCriteriaMet" to (R.string.cond_success_met to R.string.cond_not_complete),
      "Unused" to (R.string.cond_not_in_use to R.string.cond_in_use),
      "Resizing" to (R.string.cond_resizing to R.string.cond_not_resizing),
      "FileSystemResizePending" to (R.string.cond_resize_waits to R.string.cond_not_resizing),
      "PodResizePending" to (R.string.cond_pod_resize_waits to R.string.cond_pod_not_resizing),
      "PodResizeInProgress" to (R.string.cond_pod_resizing to R.string.cond_pod_not_resizing),
      "Established" to (R.string.cond_established to R.string.cond_not_established),
      "NamesAccepted" to (R.string.cond_names_accepted to R.string.cond_names_refused),
      "AbleToScale" to (R.string.cond_can_scale to R.string.cond_cannot_scale),
      "ScalingActive" to (R.string.cond_metrics_read to R.string.cond_metrics_not_read),
      "ScalingLimited" to (R.string.cond_at_limit to R.string.cond_within_limits),
      "DisruptionAllowed" to (R.string.cond_disruption_allowed to R.string.cond_no_disruption),
      "Issuing" to (R.string.cond_issuing to R.string.cond_issue_failed),
      "Reconciling" to (R.string.cond_reconciling to R.string.cond_reconciled),
      "Stalled" to (R.string.cond_stalled to R.string.cond_not_stalled),
      "Accepted" to (R.string.cond_accepted to R.string.cond_not_accepted),
      "Programmed" to (R.string.cond_programmed to R.string.cond_not_programmed),
      "ResolvedRefs" to (R.string.cond_refs_found to R.string.cond_refs_missing),
    )

  /**
   * Which of [conditions] the page tells above its section: those whose message [problem], the
   * line or notice under the headline, holds, and, on the page of a [pod], that of one no
   * machine takes, whose problem is that message in Lookout's words ([Scheduling.said]); with [headline] (it says the object is not as
   * expected) those that say whether it works; that of a disruption budget, which its headline
   * words; and with [rollout] (its block tells why it stopped) those of a rollout.
   */
  fun told(conditions: List<Condition>, problem: String?, headline: Boolean, rollout: Boolean, pod: Boolean = false): Set<String> =
    conditions
      .filter { c ->
        (headline && c.type in HEADLINE) ||
          c.type == BUDGET ||
          (problem != null && c.message?.trim()?.let { it.isNotEmpty() && it in problem } == true) ||
          (pod && problem != null && c.type == "PodScheduled" && c.status == "False") ||
          (rollout && ((c.type == "Progressing" && c.status != "True") || (c.type == "Available" && c.status == "False") || (c.type == "ReplicaFailure" && c.status == "True")))
      }
      .mapTo(HashSet()) { it.type }

  /** Whether a section of [readings] is the news of its page: one asks for a look, and nothing above tells it. */
  fun news(readings: List<ConditionReading>, told: Set<String>): Boolean = readings.any { it.verdict <= Verdict.LOOK && it.type !in told }
}
