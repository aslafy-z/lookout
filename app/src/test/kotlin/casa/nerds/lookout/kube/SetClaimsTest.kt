package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SetClaimsTest {
  private fun json(text: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), text)

  private fun claim(name: String, asks: String = "10Gi", has: String = asks) = json(claimText(name, asks, has))

  private fun claimText(name: String, asks: String = "10Gi", has: String = asks) =
    """{"metadata":{"name":"$name","namespace":"shop","resourceVersion":"7"},"spec":{"storageClassName":"fast","resources":{"requests":{"storage":"$asks"}}},"status":{"phase":"Bound","capacity":{"storage":"$has"}}}"""

  private fun set(replicas: Int = 2, size: String = "10Gi") =
    json("""{"metadata":{"name":"db","namespace":"shop"},"spec":{"replicas":$replicas,"volumeClaimTemplates":[{"metadata":{"name":"data"},"spec":{"resources":{"requests":{"storage":"$size"}}}}]}}""")

  private val claims = listOf(claim("data-db-1"), claim("data-db-0"), claim("data-db-10"), claim("data-db"), claim("data-db-web-0"), claim("logs-db-0"))

  private fun fill(name: String, percent: Long) = ClaimFill("shop", name, usedBytes = percent, capacityBytes = 100, inodesUsed = null, inodes = null, node = "n1", pod = "db-0", pods = listOf("db-0"), shared = false)

  private fun rows(set: JsonObject, claims: List<JsonObject>, use: VolumeUse? = null) = SetClaims.list(set, claims, use)!!.entries

  @Test
  fun aStatefulSetListsTheClaimsItMadeAndTheOnesLeftBehind() {
    val rows = rows(set(), claims, VolumeUse(mapOf("shop/data-db-0" to fill("data-db-0", 97), "shop/data-db-1" to fill("data-db-1", 88))))
    assertEquals(listOf("data-db-0", "data-db-1", "data-db-10"), rows.map { it.title })
    assertEquals(listOf("10Gi · 97 %", "10Gi · 88 %", "10Gi · no replica uses it"), rows.map { it.detail!!.en() })
    assertEquals(listOf(false, null, null), rows.map { it.ok })
    assertEquals(listOf(true, true, false), rows.map { it.look })
    assertNull(SetClaims.list(json("""{"metadata":{"name":"db","namespace":"shop"},"spec":{}}"""), claims, null))
  }

  @Test
  fun aScaleDownDropsTheClaimsOfTheReplicasItStopsWhenTheSetAsksForIt() {
    fun dropped(from: Int, to: Int, spec: String) =
      SetClaims.dropped(json("""{"metadata":{"name":"db","namespace":"shop"},"spec":{"volumeClaimTemplates":[{"metadata":{"name":"data"}},{"metadata":{"name":"wal"}}]$spec}}"""), from, to).map { it.second }
    val drops = ""","persistentVolumeClaimRetentionPolicy":{"whenDeleted":"Retain","whenScaled":"Delete"}"""
    assertEquals(listOf("data-db-1", "data-db-2", "wal-db-1", "wal-db-2"), dropped(3, 1, drops))
    assertEquals(listOf("data-db-5", "wal-db-5"), dropped(1, 0, """$drops,"ordinals":{"start":5}"""))
    assertEquals("no replica stops", emptyList<String>(), dropped(1, 3, drops))
    assertEquals("kept unless asked", emptyList<String>(), dropped(3, 1, ""))
    assertEquals(emptyList<String>(), dropped(3, 1, ""","persistentVolumeClaimRetentionPolicy":{"whenDeleted":"Delete","whenScaled":"Retain"}"""))
  }

  @Test
  fun aTemplateSmallerThanItsClaimsSaysWhatANewReplicaGets() {
    val rows = rows(set(), listOf(claim("data-db-0", asks = "20Gi"), claim("data-db-1", asks = "20Gi", has = "10Gi")))
    assertEquals(listOf("20Gi", "Growing from 10Gi to 20Gi", "a new replica starts with 10Gi"), rows.map { it.detail!!.en() })
    assertEquals("data", rows.last().title)
  }

  @Test
  fun theClaimsOfOneTemplateGrowTogether() {
    val grow = SetClaims.grow(set(), listOf(claim("data-db-0"), claim("data-db-1", asks = "20Gi")))!!
    assertEquals("15Gi", grow.to)
    assertEquals("a claim that has as much is left as it is", "data-db-0", (grow.parts.last() as WritePart.Names).line.en())
    assertEquals("data-db-0\ndata-db-1", (grow.copy(to = "30Gi").parts.last() as WritePart.Names).line.en())
    assertNull("no claim, nothing to grow", SetClaims.grow(set(), emptyList()))
    fun grown(replicas: Int) = SetClaims.grow(set(replicas), claims)!!.volumes.getValue("data").map { it.claim }
    assertEquals("not the ones a scale down left", listOf("data-db-0"), grown(1))
    assertEquals("a set scaled to none, to grow them", listOf("data-db-0", "data-db-1", "data-db-10"), grown(0))
  }

  @Test
  fun aClaimKnowsTheOthersOfItsTemplate() {
    val grow = SetClaims.beside("data-db-0", "db-0", set(), claims)!!
    assertEquals(listOf("data-db-0", "data-db-1"), grow.volumes.getValue("data").map { it.claim })
    assertEquals("db", grow.name)
    assertNull("one replica grows on its own", SetClaims.beside("data-db-0", "db-0", set(), listOf(claim("data-db-0"))))
    assertNull("a pod about to go with a scale down", SetClaims.beside("data-db-10", "db-10", set(), claims))
    assertNull("a claim the pod names itself is of no template", SetClaims.beside("shared", "db-0", set(), claims))
  }

  @Test
  fun eachClaimIsAskedForMoreAtTheVersionRead() = runBlocking {
    val server = FakeServer()
    val writes = KubeWrites(server.url("").toString().trimEnd('/'), server.client)
    val path = "/api/v1/namespaces/shop/persistentvolumeclaims"
    val grow = SetClaims.grow(set(), listOf(claim("data-db-0"), claim("data-db-1")))!!
    var refuses: String? = null
    val patched = mutableListOf<String>()
    server.dispatcher = { r ->
      val at = r.url.encodedPath
      when {
        r.method == "PATCH" && at == refuses -> MockResponse(code = 422, body = """{"kind":"Status","message":"exceeded quota"}""")
        r.method == "PATCH" -> MockResponse(body = "{}").also { patched += at }
        at == "/apis/storage.k8s.io/v1/storageclasses/fast" -> MockResponse(body = """{"allowVolumeExpansion":true}""")
        else -> MockResponse(body = claimText(at.substringAfterLast('/')))
      }
    }
    val sent = writes.apply(grow, dryRun = false)
    assertEquals(listOf("$path/data-db-0", "$path/data-db-1"), patched)
    assertEquals("$path/data-db-1", sent.path)
    assertEquals(listOf("$path/data-db-0"), sent.ahead.map { it.path })
    assertEquals("""{"metadata":{"resourceVersion":"7"},"spec":{"resources":{"requests":{"storage":"15Gi"}}}}""", sent.body)
    assertNull(sent.caution)
    refuses = "$path/data-db-1"
    val e = assertThrows(TxtException::class.java) { runBlocking { writes.apply(grow, dryRun = false) } }
    assertEquals("data-db-1: exceeded quota. Grown: data-db-0.", e.txt.en())
    val checked = assertThrows(KubeApiException::class.java) { runBlocking { writes.apply(grow, dryRun = true) } }
    assertEquals("a check changes nothing, so no part of it is done", "exceeded quota", checked.message)
  }

  @Test
  fun aClaimThatGrowsToMoreIsNotBroughtBack() = runBlocking {
    val server = FakeServer()
    val writes = KubeWrites(server.url("").toString().trimEnd('/'), server.client)
    val grow = SetClaims.grow(set(), listOf(claim("data-db-0"), claim("data-db-1")))!!
    assertEquals("15Gi", grow.to)
    var both = false
    val patched = mutableListOf<String>()
    server.dispatcher = { r ->
      val name = r.url.encodedPath.substringAfterLast('/')
      when {
        r.method == "PATCH" -> MockResponse(body = "{}").also { patched += name }
        name == "fast" -> MockResponse(body = """{"allowVolumeExpansion":true}""")
        name == "data-db-0" || both -> MockResponse(body = claimText(name, asks = "20Gi", has = "10Gi"))
        else -> MockResponse(body = claimText(name))
      }
    }
    val _ = writes.apply(grow, dryRun = false)
    assertEquals(listOf("data-db-1"), patched)
    both = true
    val e = assertThrows(TxtException::class.java) { runBlocking { writes.apply(grow, dryRun = false) } }
    assertEquals("The claim asks for 20Gi already.", e.txt.en())
    assertEquals(listOf("data-db-1"), patched)
  }

  @Test
  fun aClassThatGivesNoMoreRoomRefusesThemAll() = runBlocking {
    val server = FakeServer()
    val writes = KubeWrites(server.url("").toString().trimEnd('/'), server.client)
    server.dispatcher = { r -> MockResponse(body = if ("storageclasses" in r.url.encodedPath) "{}" else claimText("data-db-0")) }
    val e = assertThrows(TxtException::class.java) { runBlocking { writes.apply(SetClaims.grow(set(), listOf(claim("data-db-0")))!!, dryRun = true) } }
    assertEquals("StorageClass fast does not allow expansion", e.txt.en())
  }
}
