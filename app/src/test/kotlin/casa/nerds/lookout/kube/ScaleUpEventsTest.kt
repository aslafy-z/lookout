package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Karpenter
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The events node autoscalers write on pods, in the words of Cluster Autoscaler 1.36 and Karpenter 1.15. */
class ScaleUpEventsTest {

  private fun said(reason: String, message: String) = ScaleUpEvents.said(reason, message)?.let { it.coming to it.said.en() }

  @Test
  fun clusterAutoscalerAddingNodes() {
    assertEquals(true to "Cluster Autoscaler adds nodes for it: eks-general-a 4 → 5 (max 10), eks-gpu 0 → 1 (max 2)", said("TriggeredScaleUp", "pod triggered scale-up: [{eks-general-a 4->5 (max: 10)} {eks-gpu 0->1 (max: 2)}]"))
  }

  @Test
  fun clusterAutoscalerNotAddingSaysWhy() {
    assertEquals(
      false to "Cluster Autoscaler adds no node for it: 1 node group at its maximum size, 2 node groups its node selector or affinity rules out",
      said("NotTriggerScaleUp", "pod didn't trigger scale-up: 1 max node group size reached, 2 node(s) didn't match Pod's node affinity/selector"),
    )
    assertEquals(false to "Cluster Autoscaler adds no node for it: Insufficient cpu on 3 node groups, 1 node group in backoff", said("NotTriggerScaleUp", "pod didn't trigger scale-up: 3 Insufficient cpu, 1 in backoff after failed scale-up"))
    assertEquals(false to "Cluster Autoscaler adds no node for it: the cluster is at its maximum of nodes", said("NotTriggerScaleUp", "pod didn't trigger scale-up: max total nodes in cluster reached"))
    assertEquals(false to "Cluster Autoscaler adds no node for it: 2 something new", said("NotTriggerScaleUp", "pod didn't trigger scale-up: 2 something new"))
  }

  @Test
  fun karpenterNominatingOrFailing() {
    assertEquals(true to "Karpenter makes room for it: nodeclaim/default-x2v9k", said("Nominated", "Pod should schedule on: nodeclaim/default-x2v9k"))
    assertEquals(
      false to "Karpenter adds no node for it: no instance type satisfied resources {\"cpu\":\"64\"} and requirements karpenter.sh/nodepool In [default]",
      said("FailedScheduling", "Failed to schedule pod, no instance type satisfied resources {\"cpu\":\"64\"} and requirements karpenter.sh/nodepool In [default]"),
    )
    // The scheduler's own FailedScheduling is not a node autoscaler's.
    assertNull(said("FailedScheduling", "0/3 nodes are available: 3 Insufficient cpu."))
  }

  @Test
  fun aPodThatWaitsIsAskedForItsOwnEvents() = runBlocking {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val pod = KubePod(PodMeta(name = "render-1", namespace = "shop", uid = "u1"))
    fun event(uid: String, max: Int) =
      """{"metadata":{"name":"e$max"},"involvedObject":{"kind":"Pod","name":"render-1","namespace":"shop","uid":"$uid"},"reason":"NotTriggerScaleUp","message":"pod didn't trigger scale-up: $max max node group size reached","type":"Normal","lastTimestamp":"2026-12-08T05:0$max:00Z"}"""
    server.dispatcher = { request ->
      assertEquals("/api/v1/namespaces/shop/events", request.url.encodedPath)
      MockResponse(body = """{"items":[${event("u1", 1)},${event("u0", 2)}]}""")
    }
    assertEquals("one of the same name had its own", "Cluster Autoscaler adds no node for it: 1 node group at its maximum size", ScaleUpEvents.read(kube, pod)?.said?.en())
    server.dispatcher = { MockResponse(code = 403, body = "{}") }
    assertNull(ScaleUpEvents.read(kube, pod))
  }

  @Test
  fun theNewestOfEachPodIsKept() {
    fun event(name: String, reason: String, message: String, at: String) =
      KubeEvent(ObjectMeta(name = name), ObjectReference("Pod", "render-1", "autoscaling", "u1"), reason, message, "Normal", lastTimestamp = at)
    val events =
      listOf(
        event("a", "NotTriggerScaleUp", "pod didn't trigger scale-up: 1 max node group size reached", "2026-12-08T05:00:00Z"),
        event("b", "TriggeredScaleUp", "pod triggered scale-up: [{ng 1->2 (max: 3)}]", "2026-12-08T05:05:00Z"),
        event("c", "Scheduled", "Successfully assigned", "2026-12-08T05:06:00Z"),
      )
    val kept = ScaleUpEvents.lastOfPods(events)
    assertEquals(mapOf(("autoscaling" to "render-1") to "TriggeredScaleUp: pod triggered scale-up: [{ng 1->2 (max: 3)}]"), kept)
    assertEquals("Cluster Autoscaler adds nodes for it: ng 1 → 2 (max 3)", ScaleUpEvents.said(kept.values.single())!!.said.en())
    assertEquals("b", ScaleUpEvents.last(events)!!.metadata.name)
  }
}
