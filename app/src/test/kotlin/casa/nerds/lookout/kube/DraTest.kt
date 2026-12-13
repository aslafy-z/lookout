package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The devices of a pod and of a node, from the files of `dra/`: objects read from kind (Kubernetes 1.37)
 * running the DRA example driver with four GPUs. `trainer` got gpu-1 through a template's claim,
 * `shared-a` and `shared-b` share gpu-0 through one claim, and `greedy` waits for six devices.
 */
class DraTest {

  private fun items(name: String) = (Json.parseToJsonElement(javaClass.getResource("/dra/$name.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private val pods = items("pods").associateBy { (it["metadata"] as JsonObject)["name"].toString().trim('"') }
  private val claims = items("claims")
  private val slices = items("slices")

  @Test
  fun aPodFromATemplateNamesItsDeviceDriverPoolAndNode() {
    val entry = Dra.podEntries(pods.getValue("trainer"), claims).single().en()
    assertEquals("gpu", entry.title)
    assertEquals("gpu-1 · gpu.example.com", entry.detail)
    assertEquals(true, entry.ok)
    assertEquals(Ref("ResourceClaim", "dra1-example", "trainer-gpu-c5n26", "resource.k8s.io"), entry.target)
    assertEquals(
      listOf("Class" to "gpu.example.com", "Used by" to "train", "Template" to "single-gpu"),
      entry.facts,
    )
    // Pool and node are told when the page does not tell them already: before the pod has a node, or a pool of another name.
    val unplaced = Json.parseToJsonElement(pods.getValue("trainer").toString().replace("\"nodeName\":\"lookout-control-plane\"", "\"nodeName\":null")).jsonObject
    assertEquals(listOf("Node" to "lookout-control-plane"), Dra.podEntries(unplaced, claims).single().en().facts.filter { it.first == "Node" || it.first == "Pool" })
  }

  @Test
  fun aSharedClaimNamesTheOtherPods() {
    val entry = Dra.podEntries(pods.getValue("shared-a"), claims).single().en()
    assertEquals("gpu-0 · gpu.example.com", entry.detail)
    assertEquals("with 1 pod: shared-b", entry.facts.toMap()["Shared"])
  }

  @Test
  fun aClaimNotAllocatedWaitsAndClaimsNotReadSaySo() {
    val waiting = Dra.podEntries(pods.getValue("greedy"), claims).single().en()
    assertEquals("Waiting for a device", waiting.detail)
    assertTrue(waiting.look)
    assertEquals("gpu.example.com", waiting.facts.toMap()["Class"])
    val unread = Dra.podEntries(pods.getValue("trainer"), null).single().en()
    assertEquals("Allocation not read", unread.detail)
    assertEquals(null, unread.ok)
  }

  @Test
  fun aTemplateClaimNotMadeYetHasNoTarget() {
    val pod = Json.parseToJsonElement("""{"metadata":{"name":"p","namespace":"a"},"spec":{"resourceClaims":[{"name":"gpu","resourceClaimTemplateName":"t"}],"containers":[{"name":"c"}]}}""").jsonObject
    val entry = Dra.podEntries(pod, emptyList()).single().en()
    assertEquals("Claim not made yet", entry.detail)
    assertEquals(null, entry.target)
    assertTrue(Dra.claimsAny(pod))
    assertFalse(Dra.claimsAny(Json.parseToJsonElement("""{"spec":{"containers":[]}}""")))
  }

  @Test
  fun aNodeListsItsDevicesByDriverWithTheClaimThatHoldsEach() {
    val list = Dra.nodeDevices(slices, claims).single().en()
    assertEquals("gpu.example.com · 2 of 4 devices in use", list.title)
    assertEquals(listOf("gpu-0", "gpu-1", "gpu-2", "gpu-3"), list.entries.map { it.title })
    val held = list.entries[0]
    assertEquals("LATEST-GPU-MODEL · 80Gi · held by dra1-example/shared-gpu", held.detail)
    assertEquals(Ref("ResourceClaim", "dra1-example", "shared-gpu", "resource.k8s.io"), held.target)
    assertEquals(listOf("Pods" to "shared-a, shared-b"), held.facts)
    val free = list.entries[2]
    assertEquals("LATEST-GPU-MODEL · 80Gi · free", free.detail)
    assertEquals(null, free.target)
    assertEquals("Pool" to "lookout-control-plane", free.more.first())
    assertTrue("model" to "LATEST-GPU-MODEL" in free.more)
    assertTrue("memory" to "80Gi" in free.more)
    // Claims that could not be read leave out what holds a device, never call it free.
    assertEquals("LATEST-GPU-MODEL · 80Gi", Dra.nodeDevices(slices, null).single().en().entries[0].detail)
  }

  @Test
  fun aContainerNamesTheClaimsItUsesWithTheirRequest() {
    val c = Json.parseToJsonElement("""{"name":"c","resources":{"claims":[{"name":"gpu"},{"name":"nic","request":"fast"}]}}""")
    assertEquals(listOf("gpu", "nic/fast"), Dra.containerClaims(c))
  }

  @Test
  fun devicesSortAsPeopleCountThem() {
    val slice = Json.parseToJsonElement("""{"spec":{"driver":"d","pool":{"name":"p"},"devices":[{"name":"gpu-10"},{"name":"gpu-2"},{"name":"gpu-1"}]}}""").jsonObject
    assertEquals(listOf("gpu-1", "gpu-2", "gpu-10"), Dra.nodeDevices(listOf(slice), emptyList()).single().entries.map { it.title })
  }
}
