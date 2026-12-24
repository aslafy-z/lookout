package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiskPartsTest {
  private fun parts(node: String, pods: String = "") = DiskParts.of(KubeClient.json.decodeFromString(StatsSummary.serializer(), """{"node":$node,"pods":[$pods]}"""))

  private val shared = """{"fs":{"availableBytes":20,"capacityBytes":100,"usedBytes":75},"runtime":{"imageFs":{"availableBytes":20,"capacityBytes":100,"usedBytes":40}}}"""

  private fun pod(name: String, wrote: Long, volumes: String = "") = """{"podRef":{"name":"$name","namespace":"media"},"ephemeral-storage":{"usedBytes":$wrote},"volume":[$volumes]}"""

  @Test
  fun theRestIsWhatNeitherTheImagesNorThePodsTake() {
    assertEquals(DiskParts(100, images = 40, pods = 15, rest = 20, claims = emptyList()), parts(shared, pod("web", 10) + "," + pod("db", 5)))
    assertEquals("the layers the containers write are in both counts", 0L, parts(shared, pod("web", 60))!!.rest)
    assertEquals(0.4f, parts(shared)!!.share(40), 0.001f)
    assertNull(parts("""{"nodeName":"n1"}"""))
  }

  @Test
  fun aClaimKeptOnTheDiskIsNamedOnce() {
    val local = """{"name":"data","usedBytes":75,"capacityBytes":100,"pvcRef":{"name":"library","namespace":"media"}}"""
    val remote = """{"name":"db","usedBytes":2,"capacityBytes":10,"pvcRef":{"name":"db","namespace":"media"}}"""
    val scratch = """{"name":"tmp","usedBytes":1,"capacityBytes":100}"""
    assertEquals(listOf("media/library"), parts(shared, pod("web", 1, "$local,$remote,$scratch") + "," + pod("job", 1, local))!!.claims)
  }

  @Test
  fun imagesOnTheirOwnDiskAreNotAPartOfThisOne() {
    val apart = parts("""{"fs":{"availableBytes":20,"capacityBytes":100,"usedBytes":80},"runtime":{"imageFs":{"availableBytes":5,"capacityBytes":50,"usedBytes":45}}}""", pod("web", 10))!!
    assertNull(apart.images)
    assertEquals(70L, apart.rest)
  }
}
