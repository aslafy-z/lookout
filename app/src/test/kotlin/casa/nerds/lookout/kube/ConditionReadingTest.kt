package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionReadingTest {
  /** A Longhorn volume whose restore failed is not one at rest, and one whose image failed waits for good. */
  @Test
  fun whatAnObjectGoesThroughCanFail() {
    assertEquals(Verdict.LOOK, read("Restore", "False", "RestoreFailure").verdict)
    assertEquals(Verdict.LOOK, read("WaitForBackingImage", "True", "WaitForBackingImageFailed").verdict)
    assertEquals(Verdict.FINE, read("Restore", "False", "").verdict)
    assertEquals(Verdict.WAITING, read("Restore", "True", "RestoreInProgress").verdict)
    assertEquals(Verdict.WAITING, read("WaitForBackingImage", "True", "GetBackingImageInProgress").verdict)
  }


  private fun read(type: String, status: String, reason: String? = null) = ConditionReadings.read(Condition(type, status, reason, null))

  private fun ConditionReading.said() = verdict to words?.en()

  @Test
  fun aConditionSaysWhatItMeansWhicheverWayItsTypeIsNamed() {
    assertEquals(Verdict.BROKEN to "Not ready", read("Ready", "False").said())
    assertEquals(Verdict.FINE to "Ready", read("Ready", "True").said())
    assertEquals(Verdict.LOOK to "Disk pressure", read("DiskPressure", "True").said())
    assertEquals(Verdict.FINE to "No memory pressure", read("MemoryPressure", "False").said())
    assertEquals(Verdict.FINE to "Network set up", read("NetworkUnavailable", "False").said())
    assertEquals(Verdict.BROKEN to "Failed", read("Failed", "True").said())
  }

  @Test
  fun aFactOrASettledControllerAsksForNothing() {
    // A claim in use, a Flux object at rest, a CRD of the Gateway API.
    assertEquals(Verdict.FINE to "In use", read("Unused", "False").said())
    assertEquals(Verdict.FINE to "Reconciled", read("Reconciling", "False").said())
    assertEquals(Verdict.FINE, read("KubernetesAPIApprovalPolicyConformant", "False").verdict)
    assertEquals(Verdict.FINE to "Not being issued", read("Issuing", "False", "Issued").said())
    assertEquals(Verdict.WAITING to "Being issued", read("Issuing", "True").said())
  }

  @Test
  fun theReasonTellsAnEndFromARest() {
    assertEquals(Verdict.LOOK to "Last issuance failed", read("Issuing", "False", "Failed").said())
    assertEquals(Verdict.BROKEN to "Rollout past its deadline", read("Progressing", "False", "ProgressDeadlineExceeded").said())
    assertEquals(Verdict.FINE to "Rolled out", read("Progressing", "True", "NewReplicaSetAvailable").said())
  }

  /** What Argo Rollouts writes on a Rollout all along an update. */
  @Test
  fun anUpdateUnderWayIsNoTrouble() {
    assertEquals(Verdict.WAITING, read("Healthy", "False", "RolloutHealthy").verdict)
    assertEquals(Verdict.WAITING, read("Completed", "False", "RolloutCompleted").verdict)
    assertEquals(Verdict.FINE, read("Healthy", "True", "RolloutHealthy").verdict)
    assertEquals("of another kind", Verdict.BROKEN, read("Healthy", "False").verdict)
    assertEquals(Verdict.LOOK, read("Progressing", "False", "RolloutAborted").verdict)
    assertEquals(Verdict.LOOK, read("InvalidSpec", "True", "InvalidSpec").verdict)
  }

  @Test
  fun anUnknownTypeOrStatusIsWrittenAsTheClusterDoes() {
    val other = read("PolicyApproved", "False", "NotEvaluated")
    assertEquals(Verdict.LOOK, other.verdict)
    assertNull(other.words)
    assertEquals("PolicyApproved=False", other.written)
    assertEquals(Verdict.WAITING to null, read("Ready", "Unknown").said())
  }

  @Test
  fun aConditionNamedBesideOthersNeverReadsAsItsContrary() {
    assertEquals("In use", read("Unused", "False").short.en())
    assertEquals("Last issuance failed", read("Issuing", "False", "Failed").short.en())
    assertEquals("ContainersReady", read("ContainersReady", "True").short.en())
    assertEquals("PolicyApproved=False", read("PolicyApproved", "False").short.en())
    assertEquals("Ready=Unknown", read("Ready", "Unknown").short.en())
  }

  @Test
  fun aResumedJobAndANamespaceGoneAskForNothing() {
    // As the Job controller and the namespace controller write them.
    assertEquals(Verdict.FINE, read("Suspended", "False", "JobResumed").verdict)
    assertEquals(Verdict.FINE, read("Suspended", "True", "JobSuspended").verdict)
    assertEquals(Verdict.LOOK, read("NamespaceContentRemaining", "True", "SomeResourcesRemain").verdict)
    assertEquals(Verdict.LOOK, read("NamespaceFinalizersRemaining", "True", "SomeFinalizersRemain").verdict)
    assertEquals(Verdict.FINE, read("NamespaceContentRemaining", "False", "ContentRemoved").verdict)
    assertEquals(Verdict.LOOK, read("NonStructuralSchema", "True", "Violations").verdict)
  }

  @Test
  fun aVolumeGivenAnotherClassIsUnderWayAndOneThatCannotBeNeedsALook() {
    assertEquals(Verdict.WAITING, read("ModifyingVolume", "True").verdict)
    assertEquals(Verdict.LOOK, read("ModifyVolumeError", "True").verdict)
  }

  @Test
  fun aResizeNoMachineCanHoldNeedsALook() {
    assertEquals(Verdict.LOOK, read("PodResizePending", "True", "Infeasible").verdict)
    assertEquals(Verdict.WAITING, read("PodResizePending", "True", "Deferred").verdict)
    assertEquals("Its machine can never give its new requests", read("PodResizePending", "True", "Infeasible").words?.en())
    assertEquals(Verdict.WAITING to "Takes its new requests and limits", read("PodResizeInProgress", "True").said())
    assertEquals(Verdict.LOOK, read("PodResizeInProgress", "True", "Error").verdict)
  }

  @Test
  fun anAutoscalerOffAtZeroIsNoTrouble() {
    assertEquals(Verdict.FINE to "Off while the workload is at 0", read("ScalingActive", "False", "ScalingDisabled").said())
    assertEquals(Verdict.LOOK, read("ScalingActive", "False", "FailedGetResourceMetric").verdict)
    assertEquals(Verdict.FINE, read("ScaledToZero", "False", "NotScaledToZero").verdict)
    assertEquals(Verdict.FINE, read("ScaledToZero", "True", "ScaledToZero").verdict)
  }

  @Test
  fun aJobThatEndedSaysItOnce() {
    fun said(vararg conditions: Pair<String, String>) = ConditionReadings.of(conditions.map { (type, status) -> Condition(type, status, "BackoffLimitExceeded", null) }).map { it.said() }
    assertEquals(listOf(Verdict.BROKEN to "Failed"), said("FailureTarget" to "True", "Failed" to "True"))
    assertEquals(listOf(Verdict.FINE to "Complete"), said("SuccessCriteriaMet" to "True", "Complete" to "True"))
    assertEquals(listOf(Verdict.LOOK to "Failed, its last pods are stopping"), said("FailureTarget" to "True"))
    assertEquals(listOf(Verdict.FINE to "Complete, its last pods are stopping"), said("SuccessCriteriaMet" to "True"))
  }

  @Test
  fun anObjectAtRestAsksForNothing() {
    // An autoscaler of KEDA with no load, never paused; a volume of Longhorn; a cluster of Cluster API; a Knative revision nobody calls.
    assertEquals(Verdict.FINE, read("Active", "False", "ScalerNotActive").verdict)
    assertEquals(Verdict.FINE, read("Active", "False", "NoTraffic").verdict)
    for (type in listOf("Fallback", "Paused", "Restore", "TooManySnapshots", "WaitForBackingImage", "ScalingUp", "RollingOut", "Deleting", "Remediating")) {
      assertEquals(type, Verdict.FINE, read(type, "False").verdict)
      assertEquals(type, Verdict.FINE, read(type, "Unknown").verdict)
    }
    // A queue its owner stopped is another matter, under the same name.
    assertEquals(Verdict.LOOK, read("Active", "False", "Stopped").verdict)
    // An operator with nothing left to roll out, a rollout given up.
    assertEquals(Verdict.FINE, read("Progressing", "False", "AsExpected").verdict)
    assertEquals(Verdict.LOOK, read("Progressing", "False", "RolloutAborted").verdict)
    assertEquals(Verdict.LOOK, read("Progressing", "False", "ReplicaSetCreateError").verdict)
    assertEquals(Verdict.LOOK, read("Progressing", "False", "Blocked").verdict)
    // A pool of addresses counts them in the message of a condition it never decides.
    assertEquals(Verdict.FINE, read("cilium.io/IPsAvailable", "Unknown", "noreason").verdict)
  }

  @Test
  fun whatIsOutOfTheOrdinaryIsToldOnceThere() {
    assertEquals(Verdict.LOOK, read("Fallback", "True", "FallbackExists").verdict)
    assertEquals(Verdict.LOOK, read("TooManySnapshots", "True").verdict)
    assertEquals(Verdict.WAITING, read("Paused", "True", "ScaledObjectPaused").verdict)
    assertEquals(Verdict.WAITING, read("ScalingUp", "True").verdict)
    assertEquals(Verdict.BROKEN, read("NotReady", "True").verdict)
    for (type in listOf("cilium.io/PoolConflict", "InvalidSpec", "Denied", "BackingImageIncompatible")) {
      assertEquals(type, Verdict.LOOK, read(type, "True").verdict)
      assertEquals(type, Verdict.FINE, read(type, "False").verdict)
    }
  }

  @Test
  fun aPodWhoseContainersMayAllRestartIsNotInTrouble() {
    assertEquals(Verdict.FINE, read("AllContainersRestarting", "False").verdict)
    assertEquals("the pod says that it failed", Verdict.FINE, read("AllContainersRestarting", "False", "PodFailed").verdict)
    assertEquals(Verdict.WAITING, read("AllContainersRestarting", "True", "RestartAllContainersStarted").verdict)
    assertEquals("a Job that cannot make its pods", Verdict.LOOK, read("SchedulingBlocked", "True").verdict)
  }

  @Test
  fun aNodeNamesItsConditionsAfterProblems() {
    fun verdicts(apiVersion: String, vararg conditions: Pair<String, String>) =
      ObjectFacts.conditions(
          Json.parseToJsonElement("""{"apiVersion":"$apiVersion","kind":"Node","status":{"conditions":[${conditions.joinToString { (type, status) -> """{"type":"$type","status":"$status"}""" }}]}}""").jsonObject
        )
        .associate { it.type to ConditionReadings.read(it).verdict }
    // What the node problem detector sets on every node of a managed cluster: a healthy one has them all False.
    val detector = listOf("FrequentKubeletRestart", "FrequentContainerdRestart", "FrequentUnregisterNetDevice", "CorruptDockerOverlay2", "KernelDeadlock", "MemoryPressure")
    assertEquals(setOf(Verdict.FINE), verdicts("v1", *detector.map { it to "False" }.toTypedArray()).values.toSet())
    assertEquals(setOf(Verdict.LOOK), verdicts("v1", *detector.map { it to "True" }.toTypedArray()).values.toSet())
    // Those that say a part works, and Ready itself.
    assertEquals(mapOf("Ready" to Verdict.FINE, "KernelReady" to Verdict.FINE, "EtcdIsVoter" to Verdict.FINE), verdicts("v1", "Ready" to "True", "KernelReady" to "True", "EtcdIsVoter" to "True"))
    assertEquals(mapOf("Ready" to Verdict.BROKEN, "KernelReady" to Verdict.LOOK), verdicts("v1", "Ready" to "False", "KernelReady" to "False"))
    // What Kubernetes keeps for the person who looks after the machine, and what a cloud is about to do to it.
    val upkeep = listOf("GracefulNodeShutdownInProgress", "DrainInProgress", "MaintenanceInProgress", "VMEventScheduled")
    assertEquals(setOf(Verdict.WAITING), verdicts("v1", *upkeep.map { it to "True" }.toTypedArray()).values.toSet())
    assertEquals(setOf(Verdict.FINE), verdicts("v1", *upkeep.map { it to "False" }.toTypedArray()).values.toSet())
    assertEquals(setOf(Verdict.FINE), verdicts("v1", "Drained" to "True", "MaintenancePlanned" to "True").values.toSet())
    // The Node of a storage system has conditions of its own, and its job leaves a volume being rebuilt for the next run.
    assertEquals(mapOf("Schedulable" to Verdict.FINE), verdicts("longhorn.io/v1beta2", "Schedulable" to "True"))
    assertEquals(mapOf("VolumesSkipped" to Verdict.WAITING), verdicts("longhorn.io/v1beta2", "VolumesSkipped" to "True"))
    assertEquals(mapOf("VolumesSkipped" to Verdict.FINE), verdicts("longhorn.io/v1beta2", "VolumesSkipped" to "False"))
  }

  @Test
  fun theWorstComesFirstThenTheNewest() {
    fun at(type: String, status: String, hour: Int) = Condition(type, status, null, null, since = Instant.parse("2026-12-10T%02d:00:00Z".format(hour)))
    val read = ConditionReadings.of(listOf(at("PodScheduled", "True", 9), at("DiskPressure", "True", 1), at("PIDPressure", "True", 3), at("Ready", "False", 2)))
    assertEquals(listOf("Ready", "PIDPressure", "DiskPressure", "PodScheduled"), read.map { it.type })
  }

  @Test
  fun aSectionIsTheNewsOnlyForWhatNothingAboveTells() {
    val conditions = listOf(Condition("Ready", "False", "DoesNotExist", "Issuing certificate as Secret does not exist"), Condition("DiskPressure", "True", null, "kubelet has disk pressure"))
    val readings = ConditionReadings.of(conditions)
    assertEquals(setOf("Ready"), ConditionReadings.told(conditions, null, headline = true, rollout = false))
    assertEquals(setOf("DiskPressure"), ConditionReadings.told(conditions, "NodeNotReady: kubelet has disk pressure", headline = false, rollout = false))
    assertTrue(ConditionReadings.news(readings, setOf("Ready")))
    assertFalse(ConditionReadings.news(readings, setOf("Ready", "DiskPressure")))
    // The headline of a budget says it whether or not it asks for a look, as one that covers no pod does not.
    val budget = listOf(Condition("DisruptionAllowed", "False", "InsufficientPods", ""))
    assertEquals(setOf("DisruptionAllowed"), ConditionReadings.told(budget, null, headline = true, rollout = false))
    assertEquals(setOf("DisruptionAllowed"), ConditionReadings.told(budget, null, headline = false, rollout = false))
    // Why no machine takes a pod is its problem, in Lookout's words.
    val pending = listOf(Condition("PodScheduled", "False", "Unschedulable", "0/6 nodes are available: 6 Insufficient cpu."))
    assertEquals(setOf("PodScheduled"), ConditionReadings.told(pending, "0 of 6 nodes fit: 6 lack cpu", headline = false, rollout = false, pod = true))
    assertEquals(emptySet<String>(), ConditionReadings.told(pending, null, headline = false, rollout = false, pod = true))
    assertEquals("another kind with the condition of its pod", emptySet<String>(), ConditionReadings.told(pending, "The guest is not running", headline = false, rollout = false))
    val rollout = listOf(Condition("Progressing", "False", "ProgressDeadlineExceeded", "x"), Condition("Available", "True", null, "y"))
    assertEquals(setOf("Progressing"), ConditionReadings.told(rollout, null, headline = false, rollout = true))
  }
}
