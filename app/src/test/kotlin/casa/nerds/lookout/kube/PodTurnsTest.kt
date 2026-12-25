package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a change of a pod template does to the pods, counted as the controllers of Kubernetes do. */
class PodTurnsTest {
  private fun workload(spec: String, status: String = "{}"): JsonObject = Json.parseToJsonElement("""{"metadata":{"name":"db"},"spec":$spec,"status":$status}""").jsonObject

  private fun deployment(replicas: Int, rolling: String = "{}") = PodTurns.of("Deployment", workload("""{"replicas":$replicas,"strategy":{"type":"RollingUpdate","rollingUpdate":$rolling}}"""))?.en()

  private fun statefulSet(replicas: Int, rolling: String = "{}", more: String = "") =
    PodTurns.of("StatefulSet", workload("""{"replicas":$replicas,"updateStrategy":{"type":"RollingUpdate","rollingUpdate":$rolling}$more}"""))?.en()

  private fun daemonSet(nodes: Int, rolling: String = "{}") =
    PodTurns.of("DaemonSet", workload("""{"updateStrategy":{"type":"RollingUpdate","rollingUpdate":$rolling}}""", """{"desiredNumberScheduled":$nodes}"""))?.en()

  @Test
  fun aDeploymentCountsThePodsThatMayBeMissingAndThoseOnTop() {
    assertEquals("a quarter of three: none missing, one on top", "Replaces 3 pods, 1 at a time", deployment(3))
    assertEquals("two missing and three on top", "Replaces 10 pods, 5 at a time", deployment(10))
    assertEquals("neither would not move", "Replaces 4 pods, 1 at a time", deployment(4, """{"maxSurge":0,"maxUnavailable":"10%"}"""))
    assertEquals("never more than there are", "Replaces 3 pods, 3 at a time", deployment(3, """{"maxSurge":"200%","maxUnavailable":0}"""))
    assertEquals("without a strategy, that of the API server", "Replaces 2 pods, 1 at a time", PodTurns.of("Deployment", workload("""{"replicas":2}"""))?.en())
    assertNull("not a number", deployment(3, """{"maxSurge":"some"}"""))
  }

  @Test
  fun aPodAloneIsMissedOrNot() {
    assertEquals("Replaces its pod, the new one first", deployment(1))
    assertEquals("one replica when it does not say", "Replaces its pod, the new one first", PodTurns.of("Deployment", workload("{}"))?.en())
    assertEquals("Replaces its pod: nothing answers until the new one is ready", deployment(1, """{"maxSurge":0,"maxUnavailable":1}"""))
    assertEquals("Replaces its pod: nothing answers until the new one is ready", statefulSet(1))
    assertEquals("Replaces its pod: nothing answers until the new one is ready", daemonSet(1))
    assertEquals("Replaces its pod, the new one first", daemonSet(1, """{"maxSurge":1,"maxUnavailable":0}"""))
  }

  @Test
  fun podsReplacedAllAtOnceLeaveNothingToAnswer() {
    val all = "Replaces 3 pods, all at once: nothing answers until one is ready"
    assertEquals(all, PodTurns.of("Deployment", workload("""{"replicas":3,"strategy":{"type":"Recreate"}}"""))?.en())
    assertEquals("a StatefulSet of Kubernetes 1.38", all, PodTurns.of("StatefulSet", workload("""{"replicas":3,"updateStrategy":{"type":"Recreate"}}"""))?.en())
    assertEquals(all, deployment(3, """{"maxUnavailable":"100%"}"""))
  }

  @Test
  fun aDaemonSetHasAPodForEachOfItsNodes() {
    assertEquals("Replaces 4 pods, 1 at a time", daemonSet(4))
    assertEquals("a share is rounded up", "Replaces 4 pods, 2 at a time", daemonSet(4, """{"maxUnavailable":"30%"}"""))
    assertNull("how many is not known yet", PodTurns.of("DaemonSet", workload("{}")))
  }

  @Test
  fun aPartitionLeavesThePodsUnderIt() {
    assertEquals("Replaces 5 pods, 1 at a time", statefulSet(5, """{"partition":0}"""))
    assertEquals("Replaces 3 of 5 pods, from db-2 up, 1 at a time", statefulSet(5, """{"partition":2}"""))
    assertEquals("Replaces 3 of 5 pods, from db-2 up, 2 at a time", statefulSet(5, """{"partition":2,"maxUnavailable":2}"""))
    assertEquals("Replaces 1 of 5 pods: db-4", statefulSet(5, """{"partition":4}"""))
    assertEquals("Replaces no pod: its partition starts at db-5", statefulSet(5, """{"partition":5}"""))
    assertEquals("counted from its first ordinal", "Replaces 3 of 5 pods, from db-12 up, 1 at a time", statefulSet(5, """{"partition":2}""", ""","ordinals":{"start":10}"""))
  }

  @Test
  fun somePodsStayAsTheyAre() {
    assertEquals("Replaces no pod until its rollouts are resumed", PodTurns.of("Deployment", workload("""{"replicas":3,"paused":true}"""))?.en())
    assertEquals("Replaces no pod: each is made again once you delete it", PodTurns.of("DaemonSet", workload("""{"updateStrategy":{"type":"OnDelete"}}"""))?.en())
    assertEquals("Replaces no pod: none runs", deployment(0))
    for (kind in listOf("ReplicaSet", "CronJob", "")) assertNull(kind, PodTurns.of(kind, workload("""{"replicas":3}""")))
  }

  @Test
  fun anEditReplacesPodsWhenItChangesTheirTemplate() {
    fun spec(replicas: Int, image: String) = """{"replicas":$replicas,"template":{"spec":{"containers":[{"name":"db","image":"$image"}]}},"updateStrategy":{"type":"RollingUpdate"}}"""
    val live = workload(spec(3, "db:1"), """{"desiredNumberScheduled":4}""")
    fun edited(spec: String) = JsonObject(workload(spec) - "status")
    assertNull(PodTurns.ofEdit("StatefulSet", live, edited(spec(5, "db:1"))))
    assertEquals("of the pods it asks for", "Replaces 5 pods, 1 at a time", PodTurns.ofEdit("StatefulSet", live, edited(spec(5, "db:2")))?.en())
    assertEquals("the nodes are told by the status", "Replaces 4 pods, 1 at a time", PodTurns.ofEdit("DaemonSet", live, edited(spec(3, "db:2")))?.en())
  }
}
