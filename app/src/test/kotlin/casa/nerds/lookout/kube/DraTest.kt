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

  private fun line(group: DeviceGroup) = listOf(group.name, group.short.en(), group.words?.en())

  private fun rows(group: DeviceGroup) = group.devices.map { it.title to it.detail?.en() }

  @Test
  fun aPodFromATemplateNamesItsDeviceAndWhatItIs() {
    val group = Dra.pod(pods.getValue("trainer"), claims, slices).single()
    assertEquals(listOf("gpu", "gpu-1", "class gpu.example.com"), line(group))
    assertEquals(listOf("gpu-1" to "LATEST-GPU-MODEL, 80Gi"), rows(group))
    assertEquals(Ref("ResourceClaim", "dra1-example", "trainer-gpu-c5n26", "resource.k8s.io"), group.devices.single().target)
    assertFalse(group.look)
    assertEquals("without the slices the device alone", listOf("gpu-1" to null), rows(Dra.pod(pods.getValue("trainer"), claims, emptyList()).single()))
  }

  @Test
  fun aSharedDeviceNamesTheOtherPods() {
    assertEquals(listOf("gpu-0" to "LATEST-GPU-MODEL, 80Gi \u00b7 shared with shared-b"), rows(Dra.pod(pods.getValue("shared-a"), claims, slices).single()))
  }

  @Test
  fun aPodThatWaitsSaysSoAndClaimsNotReadAreNoAnswer() {
    val waiting = Dra.pod(pods.getValue("greedy"), claims, emptyList()).single()
    assertEquals(listOf("gpus", "waits for a device", "class gpu.example.com"), line(waiting))
    assertTrue(waiting.look)
    val unread = Dra.pod(pods.getValue("trainer"), null, emptyList()).single()
    assertEquals("not read", unread.short.en())
    assertFalse(unread.look)
    val gone = Dra.pod(pods.getValue("trainer"), emptyList(), emptyList()).single()
    assertEquals("claim trainer-gpu-c5n26 not found", gone.short.en())
  }

  @Test
  fun aClaimOfATemplateNotMadeYetHasNoName() {
    val pod = Json.parseToJsonElement("""{"metadata":{"name":"p","namespace":"a"},"spec":{"resourceClaims":[{"name":"gpu","resourceClaimTemplateName":"t"}],"containers":[{"name":"c"}]}}""").jsonObject
    assertEquals("claim not made yet", Dra.pod(pod, emptyList(), emptyList()).single().short.en())
    assertTrue(Dra.claimsAny(pod["spec"]))
    assertFalse(Dra.claimsAny(Json.parseToJsonElement("""{"containers":[]}""")))
  }

  @Test
  fun aWorkloadHoldsTheDevicesOfItsPods() {
    val made = Json.parseToJsonElement("""{"resourceClaims":[{"name":"gpu","resourceClaimTemplateName":"single-gpu"}]}""")
    val group = Dra.workload(made, setOf("trainer"), claims).single()
    assertEquals(listOf("gpu", "gpu-1", "class gpu.example.com"), line(group))
    assertEquals(listOf("gpu-1" to "trainer"), rows(group))
    assertEquals("another workload's claims are not its own", "no device", Dra.workload(made, setOf("other"), claims).single().short.en())
    val shared = Json.parseToJsonElement("""{"resourceClaims":[{"name":"gpu","resourceClaimName":"shared-gpu"}]}""")
    assertEquals(listOf("gpu-0" to "shared-a, shared-b"), rows(Dra.workload(shared, setOf("shared-a", "shared-b"), claims).single()))
    val greedy = Json.parseToJsonElement("""{"resourceClaims":[{"name":"gpus","resourceClaimName":"too-many-gpus"}]}""")
    assertEquals("waits for a device", Dra.workload(greedy, setOf("greedy"), claims).single().also { assertTrue(it.look) }.short.en())
  }

  @Test
  fun aNodeListsItsDevicesByDriverWithThePodsThatHoldThem() {
    val group = Dra.node(slices, claims).single()
    assertEquals(listOf("gpu.example.com", 2, 4), listOf(group.name, group.held, group.of))
    assertEquals(
      listOf("gpu-0" to "held by shared-a, shared-b \u00b7 LATEST-GPU-MODEL, 80Gi", "gpu-1" to "held by trainer \u00b7 LATEST-GPU-MODEL, 80Gi", "gpu-2" to "free \u00b7 LATEST-GPU-MODEL, 80Gi", "gpu-3" to "free \u00b7 LATEST-GPU-MODEL, 80Gi"),
      rows(group),
    )
    assertEquals(Ref("ResourceClaim", "dra1-example", "shared-gpu", "resource.k8s.io"), group.devices[0].target)
    val free = group.devices[2].en()
    assertEquals(null, free.target)
    assertEquals("Pool" to "lookout-control-plane", free.more.first())
    assertTrue("memory" to "80Gi" in free.more)
    // Claims that could not be read leave out who holds a device, never call it free.
    val unread = Dra.node(slices, null).single()
    assertEquals(null, unread.held)
    assertEquals("LATEST-GPU-MODEL, 80Gi", unread.devices[0].detail!!.en())
  }

  @Test
  fun devicesSortAsPeopleCountThemAndATaintAsksForALook() {
    val slice = Json.parseToJsonElement("""{"spec":{"driver":"d","pool":{"name":"p"},"devices":[{"name":"gpu-10"},{"name":"gpu-2","taints":[{"key":"ecc-errors","effect":"NoSchedule"}]},{"name":"gpu-1"}]}}""").jsonObject
    val group = Dra.node(listOf(slice), emptyList()).single()
    assertEquals(listOf("gpu-1" to "free", "gpu-2" to "tainted: ecc-errors \u00b7 free", "gpu-10" to "free"), rows(group))
    assertTrue(group.look)
  }

  private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun claimOf(name: String, device: String, pod: String, more: String = "", request: String = "gpu") =
    obj("""{"metadata":{"name":"$name","namespace":"a"},"spec":{"devices":{"requests":[{"name":"gpu","firstAvailable":[{"name":"large","deviceClassName":"large"},{"name":"small","deviceClassName":"small"}]}]}},
      "status":{"allocation":{"devices":{"results":[{"request":"$request","driver":"d","pool":"p","device":"$device"$more}]}},"reservedFor":[{"resource":"pods","name":"$pod"}]}}""")

  @Test
  fun aClaimThatWatchesADeviceLeavesItFree() {
    val slice = obj("""{"spec":{"driver":"d","pool":{"name":"p"},"devices":[{"name":"gpu-0"},{"name":"gpu-1"}]}}""")
    val watch = ""","adminAccess":true"""
    val claims = listOf(claimOf("w0", "gpu-0", "exporter", watch), claimOf("w1", "gpu-1", "exporter", watch), claimOf("t", "gpu-1", "trainer"))
    val group = Dra.node(listOf(slice), claims).single()
    assertEquals(1 to 2, group.held to group.of)
    assertEquals(listOf("gpu-0" to "free \u00b7 watched by exporter", "gpu-1" to "held by trainer \u00b7 watched by exporter"), rows(group))
    val pod = obj("""{"metadata":{"name":"exporter","namespace":"a"},"spec":{"resourceClaims":[{"name":"gpu","resourceClaimName":"w0"}]}}""")
    assertEquals(listOf("gpu-0" to "watches it, does not hold it"), rows(Dra.pod(pod, claims, emptyList()).single()))
  }

  @Test
  fun aPartOfADeviceHeldWholeIsNotFree() {
    fun device(name: String, set: String) = """{"name":"$name","consumesCounters":[{"counterSet":"$set","counters":{"memory":{"value":"1Gi"}}}]}"""
    val slice = obj("""{"spec":{"driver":"d","pool":{"name":"p"},"devices":[${device("gpu-0", "a")},${device("gpu-0-half", "a")},${device("gpu-1", "b")}]}}""")
    val group = Dra.node(listOf(slice), listOf(claimOf("t", "gpu-0", "trainer"))).single()
    assertEquals(setOf("gpu-0" to "held by trainer", "gpu-0-half" to null, "gpu-1" to "free"), rows(group).toSet())
    assertEquals("no count of parts and wholes together", null, group.held)
  }

  @Test
  fun theClassIsTheOneOfTheChoiceGiven() {
    assertEquals(listOf("small"), Dra.claim(claimOf("t", "gpu-0", "trainer", request = "gpu/small")).classes)
    assertEquals(listOf("large"), Dra.claim(claimOf("t", "gpu-0", "trainer")).classes)
  }
}
