package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A volume that does not attach because another machine holds it. */
class VolumeHoldsTest {
  private val server = FakeServer()
  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
  private val now = Instant.parse("2026-12-04T13:12:00Z")

  private fun pod(waiting: String? = "ContainerCreating") =
    KubePod(
      metadata = PodMeta(name = "db-0", namespace = "shop"),
      spec = PodSpec(nodeName = "n2"),
      status =
        PodStatus(
          phase = if (waiting == null) "Running" else "Pending",
          conditions = listOf(PodCondition("PodScheduled", "True", lastTransitionTime = "2026-12-04T13:00:00Z")),
          containerStatuses = listOf(ContainerStatus(name = "main", state = ContainerState(waiting = waiting?.let { StateWaiting(it) }, running = if (waiting == null) StateRunning() else null))),
        ),
    )

  private fun event(reason: String, message: String, at: String) =
    KubeEvent(ObjectMeta(name = "db-0.$at"), ObjectReference(kind = "Pod", name = "db-0", namespace = "shop"), reason, message, "Warning", lastTimestamp = at)

  private val attach = event("FailedAttachVolume", "Multi-Attach error for volume \"pvc-1\" Volume is already exclusively attached to one node and can't be attached to another", "2026-12-04T13:02:00Z")

  @Test
  fun theEventNamesTheVolumeThePodWaitsFor() {
    val mount = event("FailedMount", "Unable to attach or mount volumes: unmounted volumes=[data]: timed out waiting for the condition", "2026-12-04T13:06:00Z")
    assertEquals("pvc-1", VolumeHolds.waited(pod(), listOf(attach, mount)))
    assertNull("a mount that waits says nothing of a machine", VolumeHolds.waited(pod(), listOf(mount)))
    assertNull("it runs: the event is of its start", VolumeHolds.waited(pod(waiting = null), listOf(attach)))
    assertNull("from before it had this machine", VolumeHolds.waited(pod(), listOf(attach.copy(lastTimestamp = "2026-12-04T12:59:00Z"))))
  }

  /** `pvc-1` attached to [on]; `n1` not ready since 13:00, where `db-0` of before and a pod of another claim still are. */
  private fun serve(vararg on: String, access: String = "ReadWriteOnce", ready: Boolean = false) {
    fun attachment(volume: String, node: String, attached: Boolean) =
      """{"metadata":{"name":"$volume-$node"},"spec":{"attacher":"csi","nodeName":"$node","source":{"persistentVolumeName":"$volume"}},"status":{"attached":$attached}}"""
    fun pod(name: String, node: String, claim: String, phase: String = "Running") =
      """{"metadata":{"name":"$name","namespace":"shop","uid":"$name"},"spec":{"nodeName":"$node","volumes":[{"name":"data","persistentVolumeClaim":{"claimName":"$claim"}}]},"status":{"phase":"$phase"}}"""
    server.dispatcher = { request ->
      when (request.url.encodedPath) {
        "/apis/storage.k8s.io/v1/volumeattachments" -> MockResponse(body = """{"items":[${(on.map { attachment("pvc-1", it, true) } + attachment("pvc-1", "n9", false) + attachment("pvc-2", "n3", true)).joinToString(",")}]}""")
        "/api/v1/persistentvolumes/pvc-1" -> MockResponse(body = """{"metadata":{"name":"pvc-1"},"spec":{"accessModes":["$access"],"claimRef":{"namespace":"shop","name":"data"}}}""")
        "/api/v1/nodes/n1" ->
          MockResponse(body = """{"metadata":{"name":"n1"},"status":{"conditions":[{"type":"Ready","status":"${if (ready) "True" else "Unknown"}","lastTransitionTime":"2026-12-04T13:00:00Z"}]}}""")
        "/api/v1/namespaces/shop/pods" -> MockResponse(body = """{"items":[${listOf(pod("db-0-old", "n1", "data"), pod("other", "n1", "logs"), pod("db-0", "n2", "data", "Pending"), pod("dump", "n1", "data", "Succeeded")).joinToString(",")}]}""")
        else -> MockResponse(code = 404, body = """{"kind":"Status","code":404,"message":"not found"}""")
      }
    }
  }

  @Test
  fun aVolumeOnAMachineThatIsLostSaysWhichOneForHowLongAndForWhichPod() = runBlocking {
    serve("n1")
    val hold = VolumeHolds.read(kube, "pvc-1", mine = "n2").single()
    assertEquals("n1", hold.node)
    assertEquals(listOf(Ref("Pod", "shop", "db-0-old")), hold.pods)
    assertEquals("Attached to n1, not ready for 12 min", hold.said(now).en())
    val way = hold.way!!.en()
    assertTrue(way, "db-0-old" in way && "n1" in way && "6 min" in way)
  }

  @Test
  fun aMachineThatIsReadyIsNamedWithNoWayOut() = runBlocking {
    serve("n1", ready = true)
    val hold = VolumeHolds.read(kube, "pvc-1", mine = "n2").single()
    assertEquals("Attached to n1", hold.said(now).en())
    assertNull(hold.way)
    assertEquals(listOf("db-0-old"), hold.pods.map { it.name })
  }

  @Test
  fun aPodThatDoesNotWaitForAnotherMachineIsToldNone() = runBlocking {
    serve("n2")
    assertEquals("attached where it runs", emptyList<VolumeHold>(), VolumeHolds.read(kube, "pvc-1", mine = "n2"))
    serve("n1", access = "ReadWriteMany")
    assertEquals("a volume many mount", emptyList<VolumeHold>(), VolumeHolds.read(kube, "pvc-1", mine = "n2"))
    val told = VolumeHolds.read(kube, "pvc-1", mine = null).single()
    assertEquals("n1", told.node)
    assertFalse(told.alone)
    assertNull("no pod waits for it", told.way)
  }

  @Test
  fun anAttachmentThatIsRefusedTellsNothingAndANodeThatIsGoneIsStillNamed() = runBlocking {
    server.dispatcher = { MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"forbidden"}""") }
    assertEquals(emptyList<VolumeHold>(), VolumeHolds.read(kube, "pvc-1", mine = "n2"))
    serve("gone")
    assertEquals(listOf(VolumeHold("gone")), VolumeHolds.read(kube, "pvc-1", mine = "n2"))
  }

  @Test
  fun theVolumesPageSaysTheMachineAndLinksIt() {
    val volume = Json.parseToJsonElement("""{"metadata":{"name":"pvc-1"},"spec":{"csi":{"driver":"rbd"}},"status":{"phase":"Bound"}}""").jsonObject
    val page = PersistentVolumes.page(volume, listOf(VolumeHold("n1", Instant.parse("2026-12-04T13:00:00Z"), listOf(Ref("Pod", "shop", "db-0")))), now).en()
    assertEquals("Attached to n1, not ready for 12 min", page.rows.toMap()["Attachment"])
    assertTrue("To free it" in page.rows.toMap())
    assertEquals(listOf("attached to" to Ref("Node", null, "n1"), "mounted by" to Ref("Pod", "shop", "db-0")), page.links)
  }
}
