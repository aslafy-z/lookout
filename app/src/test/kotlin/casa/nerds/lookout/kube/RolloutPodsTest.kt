package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RolloutPodsTest {

  private val now = Instant.parse("2026-12-24T20:00:00Z")

  private fun json(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

  private fun set(update: String = "db-old", spec: String = "") =
    json("""{"metadata":{"name":"db","namespace":"shop","uid":"s-1","generation":3},"spec":{"replicas":3$spec},"status":{"observedGeneration":3,"updatedReplicas":2,"currentRevision":"db-old","updateRevision":"$update"}}""")

  /** A pod of the revision [hash]: ready, or with a container that cannot pull its image, or that started [started] and never got ready. */
  private fun pod(name: String, hash: String, ready: Boolean = true, waiting: String? = null, started: String = "2026-12-24T19:00:00Z", more: String = "", label: String = "controller-revision-hash"): KubePod {
    val state = if (waiting != null) """{"waiting":{"reason":"$waiting"}}""" else """{"running":{"startedAt":"$started"}}"""
    return KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"$name","namespace":"shop","creationTimestamp":"$started","labels":{"$label":"$hash"}$more},"spec":{"nodeName":"worker-1","containers":[{"name":"db"}]},
      "status":{"phase":"${if (waiting != null) "Pending" else "Running"}","startTime":"$started","conditions":[{"type":"Ready","status":"${if (ready) "True" else "False"}","lastTransitionTime":"$started"}],
      "containerStatuses":[{"name":"db","ready":$ready,"state":$state}]}}""",
    )
  }

  private val broken = pod("db-2", "db-bad", ready = false, waiting = "ImagePullBackOff")

  private fun waitsFor(obj: JsonObject, vararg pods: KubePod, kind: String = "StatefulSet") = RolloutPods.of(kind, obj, emptyList(), pods.toList(), now).waitsFor

  @Test
  fun aStatefulSetTakenBackWaitsForThePodThatNeverStarted() {
    assertEquals(Ref("Pod", "shop", "db-2"), waitsFor(set(), pod("db-0", "db-old"), pod("db-1", "db-old"), broken))
    // One that runs and is not ready past its grace holds the set as well: here a set mended by a new template.
    assertEquals(Ref("Pod", "shop", "db-10"), waitsFor(set("db-new"), pod("db-10", "db-bad", ready = false), pod("db-9", "db-old")))
  }

  @Test
  fun itWaitsForTheFirstInOrderAndOnlyWhenDeletingItHelps() {
    // The controller stops at the lowest ordinal: that one is of the new revision, so its own trouble is the one to mend.
    assertNull(waitsFor(set(), pod("db-1", "db-old", ready = false, waiting = "CrashLoopBackOff"), broken))
    assertNull("it starts, and will be ready", waitsFor(set(), pod("db-2", "db-bad", ready = false, started = "2026-12-24T19:59:00Z")))
    assertNull("it goes already", waitsFor(set(), pod("db-2", "db-bad", ready = false, waiting = "ImagePullBackOff", more = ""","deletionTimestamp":"2026-12-24T19:59:50Z"""")))
    assertNull("its pods start all at once", waitsFor(set(spec = ""","podManagementPolicy":"Parallel""""), broken))
    assertNull("a person deletes them anyway", waitsFor(set(spec = ""","updateStrategy":{"type":"OnDelete"}"""), broken))
    assertNull("it would come back on its old revision", waitsFor(set(spec = ""","updateStrategy":{"type":"RollingUpdate","rollingUpdate":{"partition":3}}"""), broken))
    assertNull(waitsFor(set(), broken, kind = "DaemonSet"))
  }

  @Test
  fun aPodOfTheNewRevisionThatFailsIsToldApartFromAnOldOne() {
    fun failing(kind: String, obj: JsonObject, revisions: List<JsonObject>, vararg pods: KubePod) = RolloutPods.of(kind, obj, revisions, pods.toList(), now).failing
    assertTrue(failing("StatefulSet", set("db-bad"), emptyList(), pod("db-1", "db-old"), broken))
    assertFalse(failing("StatefulSet", set(), emptyList(), broken))
    val owner = """"ownerReferences":[{"uid":"s-1","controller":true}]"""
    val web = json("""{"metadata":{"name":"web","namespace":"shop","uid":"s-1","annotations":{"deployment.kubernetes.io/revision":"2"}}}""")
    fun replicaSet(hash: String, revision: Int) = json("""{"metadata":{"name":"web-$hash",$owner,"labels":{"pod-template-hash":"$hash"},"annotations":{"deployment.kubernetes.io/revision":"$revision"}}}""")
    fun ofWeb(hash: String) = pod("web-$hash-x", hash, ready = false, waiting = "CrashLoopBackOff", label = "pod-template-hash")
    val sets = listOf(replicaSet("a1", 1), replicaSet("b2", 2))
    assertTrue(failing("Deployment", web, sets, ofWeb("b2")))
    assertFalse(failing("Deployment", web, sets, ofWeb("a1")))
    fun kept(hash: String, revision: Int) = json("""{"metadata":{"name":"agent-$hash",$owner,"labels":{"controller-revision-hash":"$hash"}},"revision":$revision}""")
    assertTrue(failing("DaemonSet", set(), listOf(kept("c3", 7), kept("d4", 6)), pod("agent-x", "c3", ready = false, waiting = "CrashLoopBackOff")))
    assertFalse(failing("DaemonSet", set(), listOf(kept("c3", 7), kept("d4", 6)), pod("agent-x", "d4", ready = false, waiting = "CrashLoopBackOff")))
  }

  @Test
  fun theBlockNamesThePodToDeleteWhileItRolls() {
    val rolling = Rollout(RolloutPhase.RUNNING, raw(""), 2, 3)
    val told = RolloutPods(Ref("Pod", "shop", "db-2"), failing = true).on(rolling)
    assertEquals(listOf(Triple("Waits for", "db-2", Ref("Pod", "shop", "db-2"))), told.sides.map { Triple(it.label.en(), it.name, it.target) })
    assertEquals("No pod changes until this one is ready. Delete it: it comes back on the new revision.", told.care?.en())
    assertTrue(told.failing)
    assertEquals(rolling, RolloutPods(null, false).on(rolling))
    val done = rolling.copy(phase = RolloutPhase.COMPLETE)
    assertEquals(done, RolloutPods(Ref("Pod", "shop", "db-2"), failing = true).on(done))
  }
}
