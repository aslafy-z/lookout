package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostPortsTest {
  private val refused = "0/1 nodes are available: 1 node(s) didn't have free ports for the requested pod ports. preemption: 0/1 nodes are available: 1 No preemption victims found for incoming pod."

  /** A pod of the Deployment [app], of the template [hash], that takes [ports] of its machine. */
  private fun pod(app: String, hash: String, node: String? = "n1", ports: String = """{"containerPort":8080,"hostPort":80}""", more: String = "", phase: String = "Running", says: String? = null) =
    KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"$app-$hash-${node ?: "new"}","namespace":"shop","uid":"$app-$hash-$node","labels":{"pod-template-hash":"$hash"},"ownerReferences":[{"kind":"ReplicaSet","name":"$app-$hash","controller":true}]$more},
      "spec":{${node?.let { """"nodeName":"$it",""" }.orEmpty()}"containers":[{"name":"app","ports":[$ports]}]},
      "status":{"phase":"$phase"${says?.let { ""","conditions":[{"type":"PodScheduled","status":"False","reason":"Unschedulable","message":"$it"}]""" }.orEmpty()}}}""",
    )

  private val waiting = pod("web", "b", node = null, phase = "Pending", says = refused)

  private fun rows(vararg others: KubePod) = HostPorts.holders(waiting, others.toList()).map { it.title to it.detail?.en() }

  @Test
  fun aPodThatWaitsForAPortSaysWhichOne() {
    assertTrue(HostPorts.waits(waiting))
    assertEquals("0 of 1 node fits: 1 has its host port taken\nTakes port 80 of its machine", PodTrouble.noNode(waiting)?.en())
    val several = pod("web", "b", node = null, ports = """{"containerPort":8443,"hostPort":443},{"containerPort":8080,"hostPort":80},{"containerPort":8443,"hostPort":443,"protocol":"UDP"},{"containerPort":9090}""")
    assertEquals("80, 443", HostPorts.asked(several))
    assertFalse("it has its machine", HostPorts.waits(several.copy(status = several.status.copy(phase = "Running"))))
    assertFalse("it waits for room", HostPorts.waits(pod("web", "b", node = null, phase = "Pending", says = "0/1 nodes are available: 1 Insufficient cpu.")))
  }

  @Test
  fun itsPodOfAnotherVersionIsToldApartFromAnotherCopyAndFromOneThatStops() {
    assertEquals(listOf("web-a-n1" to "80 on n1\nIts pod of another version: maxSurge 0 frees the port first"), rows(waiting, pod("web", "a")))
    assertEquals(listOf("web-b-n1" to "80 on n1\nAnother copy of it: one fits per machine"), rows(pod("web", "b")))
    assertEquals(listOf("web-a-n1" to "80 on n1\nStopping: the port is free once it has ended"), rows(pod("web", "a", more = ""","deletionTimestamp":"2026-12-25T08:00:00Z"""")))
    assertEquals(Ref("Pod", "shop", "web-a-n1"), HostPorts.holders(waiting, listOf(pod("web", "a"))).single().target)
  }

  @Test
  fun thePodsOfAnotherWorkloadAreOneRow() {
    assertEquals(listOf("proxy" to "80 on n1, n2, n3 +1", "tv-x-n5" to "80 on n5"), rows(pod("tv", "x", "n5"), *(1..4).map { pod("proxy", "x", "n$it") }.toTypedArray()))
    assertEquals(Ref("Deployment", "shop", "proxy"), HostPorts.holders(waiting, listOf(pod("proxy", "x", "n1"), pod("proxy", "x", "n2"))).single().target)
  }

  @Test
  fun itsOwnWorkloadComesFirst() {
    val others = listOf("a", "b", "c").flatMap { app -> listOf(pod(app, "x", "n1"), pod(app, "x", "n2")) }
    assertEquals(listOf("web-a-n3", "a", "b"), HostPorts.holders(waiting, others + pod("web", "a", "n3")).map { it.title })
  }

  @Test
  fun onlyAPortThatClashesIsHeld() {
    val none = emptyList<Pair<String, String?>>()
    assertEquals("another protocol", none, rows(pod("a", "x", ports = """{"containerPort":80,"hostPort":80,"protocol":"UDP"}""")))
    assertEquals("no port of its machine", none, rows(pod("a", "x", ports = """{"containerPort":80}""")))
    assertEquals("it has ended", none, rows(pod("a", "x", phase = "Succeeded")))
    assertEquals("on one address, asked on any", listOf("a-x-n1" to "80 on n1"), rows(pod("a", "x", ports = """{"containerPort":80,"hostPort":80,"hostIP":"192.0.2.7"}""")))
    val bound = pod("web", "b", node = null, ports = """{"containerPort":80,"hostPort":80,"hostIP":"192.0.2.8"}""")
    assertEquals("on another address", emptyList<Entry>(), HostPorts.holders(bound, listOf(pod("a", "x", ports = """{"containerPort":80,"hostPort":80,"hostIP":"192.0.2.7"}"""))))
  }
}
