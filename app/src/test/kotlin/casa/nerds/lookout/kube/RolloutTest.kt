package casa.nerds.lookout.kube

import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RolloutTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun deployment(
    replicas: Int = 4,
    updated: Int = 4,
    total: Int = 4,
    generation: Int = 3,
    observed: Int = 3,
    paused: Boolean = false,
    progressing: String = """{"type":"Progressing","status":"True","reason":"NewReplicaSetAvailable","message":"ReplicaSet \"web-new\" has successfully progressed."}""",
    available: String = """{"type":"Available","status":"True","reason":"MinimumReplicasAvailable","message":"Deployment has minimum availability."}""",
  ) =
    json(
      """{"metadata":{"name":"web","namespace":"shop","uid":"d-1","generation":$generation,"annotations":{"deployment.kubernetes.io/revision":"5"}},
      "spec":{"replicas":$replicas,"paused":$paused},
      "status":{"observedGeneration":$observed,"replicas":$total,"updatedReplicas":$updated,"conditions":[$available,$progressing]}}"""
    )

  private fun replicaSet(name: String, revision: Int, want: Int, pods: Int, ready: Int, owner: String = "d-1") =
    json(
      """{"metadata":{"name":"$name","namespace":"shop","annotations":{"deployment.kubernetes.io/revision":"$revision"},"ownerReferences":[{"kind":"Deployment","name":"web","uid":"$owner"}]},
      "spec":{"replicas":$want},"status":{"replicas":$pods,"readyReplicas":$ready}}"""
    )

  private fun sides(r: Rollout) = r.sides.map { Triple(it.label.en(), it.name, it.detail?.en()) }

  @Test
  fun aDeploymentThatFinishedRollsNothing() {
    val r = Rollouts.of("Deployment", deployment(), listOf(replicaSet("web-new", 5, 4, 4, 4), replicaSet("web-old", 4, 0, 0, 0)))!!
    assertEquals(RolloutPhase.COMPLETE, r.phase)
    assertFalse(r.running)
    assertEquals(1f, r.fraction)
  }

  @Test
  fun aDeploymentMidRolloutTellsItsNewAndOldReplicaSets() {
    val progressing = """{"type":"Progressing","status":"True","reason":"ReplicaSetUpdated","message":"ReplicaSet \"web-new\" is progressing."}"""
    val sets = listOf(replicaSet("web-old", 4, 2, 2, 2), replicaSet("web-new", 5, 3, 3, 1), replicaSet("web-older", 3, 0, 0, 0), replicaSet("other", 9, 2, 2, 2, owner = "d-2"))
    val r = Rollouts.of("Deployment", deployment(updated = 3, total = 5, progressing = progressing), sets)!!
    assertEquals(RolloutPhase.RUNNING, r.phase)
    assertEquals("1 of 4 new pods ready", r.summary?.en())
    assertEquals(0.25f, r.fraction)
    assertEquals(listOf(Triple("New", "web-new", "1 of 3 ready"), Triple("Old", "web-old", "2 of 2 ready")), sides(r))
    assertEquals(Ref("ReplicaSet", "shop", "web-new"), r.sides.first().target)
    // A condition that is as expected says nothing.
    assertNull(r.said)
  }

  @Test
  fun oldPodsStillThereKeepARolloutRunning() {
    // Every new pod is there, the condition not written yet: an old ReplicaSet still holds a pod.
    val r = Rollouts.of("Deployment", deployment(total = 5), listOf(replicaSet("web-new", 5, 4, 4, 4), replicaSet("web-old", 4, 0, 1, 1)))!!
    assertEquals(RolloutPhase.RUNNING, r.phase)
    assertEquals(1f, r.fraction)
  }

  @Test
  fun aPodThatMustStayReadyFirstIsToldWhileItDoes() {
    val told = "A pod counts once it stayed ready for 1 min"
    val progressing = """{"type":"Progressing","status":"True","reason":"ReplicaSetUpdated","message":""}"""
    fun notes(available: Int, waits: Int = 60): List<String> {
      val asked = JsonObject(deployment(progressing = progressing).let { it + ("spec" to JsonObject(it.getValue("spec").jsonObject + ("minReadySeconds" to JsonPrimitive(waits)))) })
      val set = json("""{"metadata":{"name":"web-new","namespace":"shop","annotations":{"deployment.kubernetes.io/revision":"5"},"ownerReferences":[{"kind":"Deployment","name":"web","uid":"d-1"}]},"spec":{"replicas":4},"status":{"replicas":4,"readyReplicas":4,"availableReplicas":$available}}""")
      return Rollouts.of("Deployment", asked, listOf(set))!!.notes.map { it.en() }
    }
    assertEquals(listOf(told), notes(3))
    assertEquals("they all count", emptyList<String>(), notes(4))
    assertEquals("none has to", emptyList<String>(), notes(3, waits = 0))
    val set = json("""{"metadata":{},"spec":{"replicas":3,"minReadySeconds":60},"status":{"replicas":3,"readyReplicas":2,"availableReplicas":1,"updatedReplicas":2}}""")
    assertEquals(listOf(told), Rollouts.of("StatefulSet", set)!!.notes.map { it.en() })
    val daemon = json("""{"metadata":{},"spec":{"minReadySeconds":60},"status":{"desiredNumberScheduled":3,"updatedNumberScheduled":3,"numberReady":3,"numberAvailable":2}}""")
    assertEquals(listOf(told), Rollouts.of("DaemonSet", daemon)!!.notes.map { it.en() })
  }

  @Test
  fun aSpecNotObservedYetIsARolloutWithoutAnAmount() {
    val r = Rollouts.of("Deployment", deployment(generation = 4), listOf(replicaSet("web-new", 5, 4, 4, 4)))!!
    assertEquals(RolloutPhase.RUNNING, r.phase)
    assertNull(r.fraction)
    assertEquals(listOf("The controller has not picked up the new spec yet"), r.notes.map { it.en() })
  }

  @Test
  fun aPassedDeadlineIsAFailureInTheClustersWords() {
    val progressing = """{"type":"Progressing","status":"False","reason":"ProgressDeadlineExceeded","message":"ReplicaSet \"web-new\" has timed out progressing."}"""
    val available = """{"type":"Available","status":"False","reason":"MinimumReplicasUnavailable","message":"Deployment does not have minimum availability."}"""
    val r = Rollouts.of("Deployment", deployment(updated = 2, progressing = progressing, available = available), listOf(replicaSet("web-new", 5, 2, 2, 0)))!!
    assertEquals(RolloutPhase.FAILED, r.phase)
    assertTrue(r.running)
    assertEquals(
      "ProgressDeadlineExceeded: ReplicaSet \"web-new\" has timed out progressing.\nMinimumReplicasUnavailable: Deployment does not have minimum availability.",
      r.said?.en(),
    )
    // Told as a notice in the block: its deadline in Lookout's words, the conditions whole in its details.
    val failure = r.failure!!
    assertEquals("No progress within its deadline of 10 min", failure.title.en())
    assertEquals(Tone.CRITICAL, failure.tone)
    assertEquals(Presentation.INLINE, failure.presentation)
    assertTrue(failure.excerpt)
    assertNull("the title says it", failure.body)
    assertEquals(r.said?.en(), failure.detail?.en())
    assertTrue(failure.hasMore(cut = false))
  }

  @Test
  fun aFailedRolloutSaysWhyItsPodsAreRefused() {
    val progressing = """{"type":"Progressing","status":"False","reason":"ProgressDeadlineExceeded","message":"ReplicaSet \"web-new\" has timed out progressing."}"""
    val refused = """{"type":"ReplicaFailure","status":"True","reason":"FailedCreate","message":"pods is forbidden: exceeded quota: shop"}"""
    val r = Rollouts.of("Deployment", deployment(updated = 0, progressing = progressing, available = refused), listOf(replicaSet("web-new", 5, 4, 0, 0)))!!
    assertEquals("pods is forbidden: exceeded quota: shop", r.failure?.body?.en())
  }

  @Test
  fun newPodsAloneAreCountedOnce() {
    // The headline of the page counts them; a ReplicaSet that is not scaled up yet has a count of its own.
    fun side(want: Int, total: Int = 2) = Rollouts.of("Deployment", deployment(updated = 2, total = total), listOf(replicaSet("web-new", 5, want, 2, 1)))!!.let { it.summary?.en() to sides(it) }
    assertEquals(null to listOf(Triple("New", "web-new", null)), side(4))
    assertEquals(null to listOf(Triple("New", "web-new", "1 of 3 ready")), side(3))
    // Pods of before, whose ReplicaSet was not read.
    assertEquals("1 of 4 new pods ready", side(4, total = 3).first)
  }

  @Test
  fun onlyAFailedRolloutHasAFailureToTell() {
    val available = """{"type":"Available","status":"False","reason":"MinimumReplicasUnavailable","message":"Deployment does not have minimum availability."}"""
    val r = Rollouts.of("Deployment", deployment(updated = 2, available = available), listOf(replicaSet("web-new", 5, 2, 2, 0)))!!
    assertEquals(RolloutPhase.RUNNING, r.phase)
    assertNull(r.failure)
  }

  @Test
  fun aPausedDeploymentSaysSo() {
    val progressing = """{"type":"Progressing","status":"Unknown","reason":"DeploymentPaused","message":"Deployment is paused"}"""
    val r = Rollouts.of("Deployment", deployment(paused = true, progressing = progressing), listOf(replicaSet("web-new", 5, 4, 4, 4)))!!
    assertEquals(RolloutPhase.PAUSED, r.phase)
    assertTrue(r.running)
    // "Paused" is the title of the block: the condition that repeats it is left out.
    assertNull(r.said)
  }

  @Test
  fun aDeploymentScaledToZeroRollsNothing() {
    assertEquals(RolloutPhase.COMPLETE, Rollouts.of("Deployment", deployment(replicas = 0, updated = 0, total = 0), emptyList())!!.phase)
  }

  private fun statefulSet(replicas: Int = 3, updated: Int = 3, current: Int = 3, currentRevision: String = "db-7d", updateRevision: String = "db-7d", strategy: String = """{"type":"RollingUpdate"}""") =
    json(
      """{"metadata":{"name":"db","namespace":"shop","generation":2},"spec":{"replicas":$replicas,"updateStrategy":$strategy},
      "status":{"observedGeneration":2,"replicas":$replicas,"updatedReplicas":$updated,"currentReplicas":$current,"currentRevision":"$currentRevision","updateRevision":"$updateRevision"}}"""
    )

  @Test
  fun aStatefulSetOnOneRevisionRollsNothing() {
    assertEquals(RolloutPhase.COMPLETE, Rollouts.of("StatefulSet", statefulSet())!!.phase)
  }

  @Test
  fun aStatefulSetMidRolloutCountsPodsOnEachRevision() {
    val r = Rollouts.of("StatefulSet", statefulSet(updated = 1, current = 2, updateRevision = "db-9f"))!!
    assertEquals(RolloutPhase.RUNNING, r.phase)
    assertEquals("1 of 3 pods updated", r.summary?.en())
    assertEquals(listOf(Triple("Update", "db-9f", "1 pod"), Triple("Current", "db-7d", "2 pods")), sides(r))
  }

  @Test
  fun aPartitionHoldsAStatefulSetRolloutWhereItIsDone() {
    val strategy = """{"type":"RollingUpdate","rollingUpdate":{"partition":2}}"""
    val running = Rollouts.of("StatefulSet", statefulSet(updated = 0, current = 3, updateRevision = "db-9f", strategy = strategy))!!
    assertEquals(RolloutPhase.RUNNING, running.phase)
    assertEquals("0 of 1 pods updated", running.summary?.en())
    assertEquals(listOf("Pods below ordinal 2 keep the current revision"), running.notes.map { it.en() })
    // The pods above the partition are updated: the rest is held, not rolling.
    assertEquals(RolloutPhase.COMPLETE, Rollouts.of("StatefulSet", statefulSet(updated = 1, current = 2, updateRevision = "db-9f", strategy = strategy))!!.phase)
  }

  @Test
  fun onDeleteWaitsForItsPodsToBeDeleted() {
    val r = Rollouts.of("StatefulSet", statefulSet(updated = 0, current = 3, updateRevision = "db-9f", strategy = """{"type":"OnDelete"}"""))!!
    assertEquals(RolloutPhase.RUNNING, r.phase)
    assertEquals(listOf("OnDelete: a pod takes the new revision when it is deleted"), r.notes.map { it.en() })
  }

  private fun daemonSet(desired: Int = 3, updated: Int = 3, available: Int = 3, observed: Int = 2) =
    json("""{"metadata":{"name":"agent","namespace":"shop","generation":2},"spec":{},"status":{"observedGeneration":$observed,"desiredNumberScheduled":$desired,"updatedNumberScheduled":$updated,"numberAvailable":$available}}""")

  @Test
  fun aDaemonSetMidRolloutCountsUpdatedAndAvailable() {
    val r = Rollouts.of("DaemonSet", daemonSet(updated = 1, available = 2))!!
    assertEquals(RolloutPhase.RUNNING, r.phase)
    assertEquals("1 of 3 pods updated", r.summary?.en())
    assertEquals(listOf(Triple("Available", null, "2 of 3")), sides(r))
    assertFalse(r.settling)
  }

  @Test
  fun aDaemonSetWithEveryPodUpdatedSettlesUntilTheyAreAvailable() {
    val r = Rollouts.of("DaemonSet", daemonSet(available = 2))!!
    assertEquals(RolloutPhase.COMPLETE, r.phase)
    assertTrue(r.settling)
    assertEquals(RolloutPhase.RUNNING, r.told)
    assertFalse(Rollouts.of("DaemonSet", daemonSet())!!.settling)
  }

  @Test
  fun otherKindsHaveNoRollout() {
    assertNull(Rollouts.of("ReplicaSet", json("""{"metadata":{"name":"x"}}""")))
    assertNull(Rollouts.of("Job", json("""{"metadata":{"name":"x"}}""")))
  }

  @Test
  fun onDeleteIsDoneOnceEveryPodTookTheNewRevision() {
    // The controller leaves currentRevision at the old one for good under OnDelete.
    val r = Rollouts.of("StatefulSet", statefulSet(updated = 3, current = 0, updateRevision = "db-9f", strategy = """{"type":"OnDelete"}"""))!!
    assertEquals(RolloutPhase.COMPLETE, r.phase)
    assertEquals(listOf(Triple("Update", "db-9f", "3 pods")), sides(r))
  }
}
