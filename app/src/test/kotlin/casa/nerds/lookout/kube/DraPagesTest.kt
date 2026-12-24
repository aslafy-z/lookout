package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The pages of the claims and of the slice of `dra/`, read from kind running the DRA example driver, and of a few made up. */
class DraPagesTest {
  private fun items(name: String) = (Json.parseToJsonElement(javaClass.getResource("/dra/$name.json")!!.readText()).jsonObject["items"] as JsonArray).map { it.jsonObject }

  private val claims = items("claims").associateBy { it.text("metadata", "name") }

  private fun page(kind: String, obj: JsonObject): KindPage = ClusterPages.of("resource.k8s.io", kind, obj)!!

  private fun claim(name: String) = page("ResourceClaim", claims.getValue(name))

  private fun made(spec: String, status: String = "{}", owner: String = "[]") =
    page("ResourceClaim", Json.parseToJsonElement("""{"metadata":{"name":"gpu","namespace":"media","ownerReferences":$owner},"spec":{"devices":{"requests":$spec}},"status":$status}""").jsonObject)

  @Test
  fun aClaimSaysWhichDeviceItGotOnWhichNodeAndWhoSharesIt() {
    val page = claim("shared-gpu")
    assertEquals("Allocated", page.en().headline)
    assertNull(page.health)
    assertEquals(listOf("Asks for" to "1 × gpu.example.com"), page.en().rows)
    assertEquals("Devices", page.en().listTitle)
    assertEquals(listOf(EntryEn("gpu-0", "gpu.example.com")), page.en().entries)
    assertEquals(listOf("node" to Ref("Node", null, "lookout-control-plane")), page.en().links)
    assertEquals(
      listOf(SectionEn("Used by", listOf(EntryEn("shared-a", target = Ref("Pod", "dra1-example", "shared-a")), EntryEn("shared-b", target = Ref("Pod", "dra1-example", "shared-b"))))),
      page.en().sections,
    )
  }

  @Test
  fun thePodAClaimWasMadeForIsNamedOnceAsItsOwner() {
    val page = claim("trainer-gpu-c5n26").en()
    assertEquals(listOf(EntryEn("gpu-1", "gpu.example.com")), page.entries)
    assertEquals(listOf("node" to Ref("Node", null, "lookout-control-plane")), page.links)
    assertEquals(emptyList<SectionEn>(), page.sections)
  }

  @Test
  fun aClaimWithoutADeviceWaitsOnlyWhenAPodNeedsIt() {
    val alone = claim("too-many-gpus")
    assertEquals("Not allocated", alone.en().headline)
    assertNull(alone.health)
    assertEquals(listOf("Asks for" to "6 × gpu.example.com"), alone.en().rows)
    assertNull(alone.en().listTitle)

    val waiting = made("""[{"name":"gpu","exactly":{"deviceClassName":"gpu.example.com"}}]""", owner = """[{"kind":"Pod","name":"trainer"}]""")
    assertEquals("Waits for a device", waiting.en().headline)
    assertEquals(PageHealth.PENDING, waiting.health)
  }

  @Test
  fun aClaimAsksForEveryDeviceOrForTheFirstFreeOfSeveral() {
    val requests =
      """[{"name":"nic","exactly":{"deviceClassName":"nic.example.com","allocationMode":"All"}},
          {"name":"gpu","firstAvailable":[{"name":"large","deviceClassName":"large.example.com"},{"name":"small","deviceClassName":"small.example.com","count":2}]}]"""
    assertEquals(listOf("Asks for" to "every nic.example.com, the first free of 1 × large.example.com, 2 × small.example.com"), made(requests).en().rows)
  }

  @Test
  fun aDeviceTheDriverSaysIsNotReadyAsksForALook() {
    val status =
      """{"allocation":{"devices":{"results":[{"request":"nic","driver":"nic.example.com","pool":"rack-7","device":"nic-0"},{"request":"nic","driver":"nic.example.com","pool":"rack-7","device":"nic-1","adminAccess":true}]}},
          "devices":[{"driver":"nic.example.com","pool":"rack-7","device":"nic-0","conditions":[{"type":"Ready","status":"False","reason":"NoLink","message":"no carrier on the cable"}]}]}"""
    val page = made("""[{"name":"nic","exactly":{"deviceClassName":"nic.example.com","count":2}}]""", status).en()
    assertEquals("Allocated, no pod uses it", page.headline)
    assertEquals(
      listOf(EntryEn("nic-0", "no carrier on the cable · nic.example.com, pool rack-7", look = true), EntryEn("nic-1", "watches it, does not hold it · nic.example.com, pool rack-7")),
      page.entries,
    )
  }

  @Test
  fun aSliceListsTheDevicesItsDriverOffers() {
    val page = page("ResourceSlice", items("slices").single()).en()
    assertEquals(listOf("Driver" to "gpu.example.com"), page.rows)
    assertEquals("Devices", page.listTitle)
    assertEquals(listOf("gpu-0", "gpu-1", "gpu-2", "gpu-3"), page.entries.map { it.title })
    assertEquals("LATEST-GPU-MODEL, 80Gi", page.entries.first().detail)
    // Its node is its owner, and the pool has the name of that node.
    assertEquals(emptyList<Pair<String, Ref>>(), page.links)
    assertEquals(emptyList<String>(), page.entries.flatMap { e -> e.more.map { it.first } }.filter { it == "Pool" })
  }
}
