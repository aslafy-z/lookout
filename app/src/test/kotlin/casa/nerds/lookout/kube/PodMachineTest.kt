package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A pod held by a machine that no longer answers. */
class PodMachineTest {
  private val server = FakeServer()
  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
  private val now = Instant.parse("2026-12-04T13:12:00Z")

  private fun pod(ready: String = "False", deleted: String? = null) =
    KubePod(
      metadata = PodMeta(name = "db-0", namespace = "shop", deletionTimestamp = deleted, deletionGracePeriodSeconds = deleted?.let { 30 }),
      spec = PodSpec(nodeName = "n1"),
      status = PodStatus(phase = "Running", conditions = listOf(PodCondition("Ready", ready, lastTransitionTime = "2026-12-04T13:01:00Z"))),
    )

  private fun serve(ready: String, taint: String? = null) {
    server.dispatcher = { request ->
      assertEquals("/api/v1/nodes/n1", request.url.encodedPath)
      MockResponse(body = """{"metadata":{"name":"n1"},"spec":{"taints":[${taint?.let { """{"key":"$it","effect":"NoSchedule"}""" }.orEmpty()}]},"status":{"conditions":[{"type":"Ready","status":"$ready","lastTransitionTime":"2026-12-04T13:00:00Z"}]}}""")
    }
  }

  @Test
  fun aPodOnAMachineThatDoesNotAnswerSaysSo() = runBlocking {
    serve("Unknown")
    assertEquals("n1 has not answered for 12 min", PodMachine.said(kube, pod(), now)?.en())
    assertEquals(
      "n1 has not answered for 12 min\nThe pod goes once n1 answers. Force delete only once that machine is off.",
      PodMachine.said(kube, pod(deleted = "2026-12-04T13:06:00Z"), now)?.en(),
    )
    serve("False")
    assertEquals("n1 has not been ready for 12 min", PodMachine.said(kube, pod(deleted = "2026-12-04T13:06:00Z"), now)?.en())
  }

  @Test
  fun aMachineAnAutoscalerTakesAwaySaysWhatToWaitFor() = runBlocking {
    serve("True", taint = "karpenter.sh/disrupted")
    assertEquals("On n1, which Karpenter is taking away", PodMachine.said(kube, pod(), now)?.en())
    val starting = pod().copy(status = PodStatus(phase = "Pending"))
    assertEquals("On n1, which Karpenter is taking away", PodMachine.said(kube, starting, now)?.en())
    // Its instance is gone and its Node stays: the pod asked to go still needs its way out.
    serve("Unknown", taint = "karpenter.sh/disrupted")
    assertEquals(
      "On n1, which Karpenter is taking away\nn1 has not answered for 12 min\nThe pod goes once n1 answers. Force delete only once that machine is off.",
      PodMachine.said(kube, pod(deleted = "2026-12-04T13:06:00Z"), now)?.en(),
    )
  }

  @Test
  fun aMachineThatIsReadyOrCannotBeReadIsNotTold() = runBlocking {
    serve("True")
    assertNull(PodMachine.said(kube, pod(), now))
    server.dispatcher = { MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"nodes is forbidden"}""") }
    assertNull(PodMachine.said(kube, pod(), now))
  }

  @Test
  fun theMachineOfAPodThatIsWellIsNotRead() = runBlocking {
    assertNull(PodMachine.said(kube, pod(ready = "True"), now))
    assertNull("within its grace period", PodMachine.said(kube, pod(deleted = "2026-12-04T13:12:20Z"), now))
    assertEquals(0, server.requestCount)
  }
}
