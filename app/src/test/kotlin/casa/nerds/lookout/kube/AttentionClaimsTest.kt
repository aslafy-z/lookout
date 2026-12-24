package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class AttentionClaimsTest {
  private val json = Json { ignoreUnknownKeys = true }

  @Test
  fun aVolumeIsNamedByTheClaimBoundToIt() {
    val bound = Claim(ClaimMeta("data-db-0", "shop"), ClaimSpec("ceph-block", "pvc-aaaaaaaa"))
    val waiting = Claim(ClaimMeta("cache", "shop"), ClaimSpec("ceph-block", null))
    assertEquals(mapOf("pvc-aaaaaaaa" to "shop/data-db-0"), claimsByVolume(listOf(bound, waiting, waiting.copy(spec = ClaimSpec("ceph-block", "")))))
  }

  private val now = Instant.parse("2026-12-04T14:06:00Z")
  private val old = "2026-12-04T13:00:00Z"

  private fun claim(name: String, storageClass: String? = "fast", phase: String = "Pending", created: String = old, node: String? = null) =
    Claim(
      ClaimMeta(name, "media", created, listOfNotNull(node?.let { "volume.kubernetes.io/selected-node" to it }).toMap()),
      ClaimSpec(storageClass),
      ClaimStatus(phase),
    )

  private val classes = listOf(StorageClass(ClaimMeta("fast"), "Immediate"), StorageClass(ClaimMeta("local"), "WaitForFirstConsumer"))

  private fun names(claims: List<Claim>, known: List<StorageClass>? = classes) = Attention.claims(claims, known, now).map { (it as AttentionItem.PendingClaim).name }

  @Test
  fun aClaimPendingForOverFiveMinutesIsListedWithItsClass() {
    val items = Attention.claims(listOf(claim("data"), claim("bound", phase = "Bound"), claim("new", created = "2026-12-04T14:02:00Z")), classes, now)
    assertEquals(listOf(AttentionItem.PendingClaim("media", "data", old, "fast", classMissing = false)), items)
    assertEquals(Severity.WARN, items.single().severity)
    assertEquals("PersistentVolumeClaim|media|data|claim", items.single().id.key)
  }

  @Test
  fun aClaimThatLostItsVolumeFailsAtOnceAndStandsFirst() {
    val items = Attention.claims(listOf(claim("data"), claim("photos", phase = "Lost", created = "2026-12-04T14:05:00Z")), classes, now)
    assertEquals(listOf(AttentionItem.LostClaim("media", "photos"), AttentionItem.PendingClaim("media", "data", old, "fast", classMissing = false)), items)
    assertEquals(listOf(Severity.FAIL, Severity.WARN), items.map { it.severity })
    assertEquals(Reason.LOST, items.first().trouble)
  }

  @Test
  fun theClassesAreAskedForOnlyWhileAClaimIsPending() = runTest {
    val server = FakeServer()
    var phase = "Lost"
    val asked = mutableListOf<String>()
    server.dispatcher = { r ->
      val path = r.url.encodedPath
      if (r.method == "GET") asked += path
      when (path) {
        "/apis/authorization.k8s.io/v1/selfsubjectaccessreviews" -> MockResponse(body = """{"status":{"allowed":true}}""")
        "/api/v1/persistentvolumeclaims" -> MockResponse(body = """{"items":[{"metadata":{"name":"photos","namespace":"media","creationTimestamp":"$old"},"spec":{"storageClassName":"fast"},"status":{"phase":"$phase"}}]}""")
        "/apis/storage.k8s.io/v1/storageclasses" -> MockResponse(body = """{"items":[{"metadata":{"name":"fast"},"volumeBindingMode":"Immediate"}]}""")
        else -> throw AssertionError("unexpected ${r.target}")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    assertEquals(listOf(AttentionItem.LostClaim("media", "photos")), ClaimReads.trouble(kube) { now })
    assertEquals(listOf("/api/v1/persistentvolumeclaims"), asked)
    phase = "Pending"
    assertEquals(listOf(AttentionItem.PendingClaim("media", "photos", old, "fast", classMissing = false)), ClaimReads.trouble(kube) { now })
  }

  @Test
  fun aClaimBeingDeletedForOverAnHourIsListedWithWhatHappensToItsData() = runTest {
    val server = FakeServer()
    val held = """"finalizers":["kubernetes.io/pvc-protection"]"""
    server.dispatcher = { r ->
      when (val path = r.url.encodedPath) {
        "/apis/authorization.k8s.io/v1/selfsubjectaccessreviews" -> MockResponse(body = """{"status":{"allowed":true}}""")
        "/api/v1/persistentvolumeclaims" ->
          MockResponse(
            body =
              """{"items":[
                {"metadata":{"name":"photos","namespace":"media","creationTimestamp":"$old","deletionTimestamp":"2026-12-04T13:05:00Z",$held},"spec":{"volumeName":"pvc-1"},"status":{"phase":"Bound"}},
                {"metadata":{"name":"kept","namespace":"media","creationTimestamp":"$old","deletionTimestamp":"2026-12-04T13:04:00Z",$held},"spec":{"volumeName":"pvc-2"},"status":{"phase":"Bound"}},
                {"metadata":{"name":"just","namespace":"media","creationTimestamp":"$old","deletionTimestamp":"2026-12-04T13:30:00Z",$held},"spec":{"volumeName":"pvc-3"},"status":{"phase":"Bound"}}]}"""
          )
        "/api/v1/persistentvolumes/pvc-1" -> MockResponse(body = """{"spec":{"persistentVolumeReclaimPolicy":"Delete"}}""")
        "/api/v1/persistentvolumes/pvc-2" -> MockResponse(code = 403, body = """{"message":"forbidden"}""")
        else -> throw AssertionError("unexpected $path")
      }
    }
    val items = ClaimReads.trouble(KubeClient(server.url("").toString().trimEnd('/'), server.client)) { now }.map { it as AttentionItem.LeavingClaim }
    assertEquals(listOf("kept" to null, "photos" to "Delete"), items.map { it.name to it.policy })
    assertEquals(Reason.LEAVING, items.first().trouble)
    assertEquals("Being deleted for 1 h, goes once no pod mounts it", ObjectFacts.deleting(items[1].since, items[1].finalizers, now).en())
    assertEquals(listOf("Its data is deleted with it", "Its volume is kept, with the data", null), listOf("Delete", "Retain", null).map { ObjectStates.fate(it)?.en() })
  }

  @Test
  fun manyClaimsBeingDeletedAllSayWhatBecomesOfTheirData() = runTest {
    val server = FakeServer()
    val names = (1..7).map { "data-$it" }
    val claims = names.joinToString(",") { """{"metadata":{"name":"$it","namespace":"media","creationTimestamp":"$old","deletionTimestamp":"2026-12-04T13:05:00Z","finalizers":["kubernetes.io/pvc-protection"]},"spec":{"volumeName":"pv-$it"},"status":{"phase":"Bound"}}""" }
    val volumes = names.joinToString(",") { """{"metadata":{"name":"pv-$it"},"spec":{"persistentVolumeReclaimPolicy":"${if (it == "data-7") "Retain" else "Delete"}"}}""" }
    server.dispatcher = { r ->
      when (val path = r.url.encodedPath) {
        "/apis/authorization.k8s.io/v1/selfsubjectaccessreviews" -> MockResponse(body = """{"status":{"allowed":true}}""")
        "/api/v1/persistentvolumeclaims" -> MockResponse(body = """{"items":[$claims]}""")
        "/api/v1/persistentvolumes" -> MockResponse(body = """{"items":[$volumes]}""")
        else -> throw AssertionError("unexpected $path")
      }
    }
    val items = ClaimReads.trouble(KubeClient(server.url("").toString().trimEnd('/'), server.client)) { now }.map { it as AttentionItem.LeavingClaim }
    assertEquals(names.associateWith { if (it == "data-7") "Retain" else "Delete" }, items.associate { it.name to it.policy })
  }

  @Test
  fun aPendingClaimBeingDeletedWaitsForNothing() {
    val gone = claim("data").let { it.copy(metadata = it.metadata.copy(deletionTimestamp = "2026-12-04T14:00:00Z")) }
    assertEquals(emptyList<AttentionItem>(), Attention.claims(listOf(gone), classes, now))
  }

  @Test
  fun aClassTheClusterDoesNotHaveIsNamedAsMissing() {
    val item = Attention.claims(listOf(claim("data", storageClass = "gone")), classes, now).single() as AttentionItem.PendingClaim
    assertEquals(true, item.classMissing)
    assertEquals(Reason.NO_CLASS, item.trouble)
    assertEquals(Reason.PENDING, AttentionItem.PendingClaim("media", "data", old, "fast", false).trouble)
  }

  @Test
  fun aClaimThatWaitsForItsFirstPodIsNotListedUntilAPodHasANode() {
    assertEquals(listOf("placed"), names(listOf(claim("unused", storageClass = "local"), claim("placed", storageClass = "local", node = "n1"))))
  }

  @Test
  fun aClaimWithoutAClassWaitsForAVolumeMadeByHand() {
    val items = Attention.claims(listOf(claim("none", storageClass = null), claim("static", storageClass = "")), classes, now)
    assertEquals(listOf(null, null), items.map { (it as AttentionItem.PendingClaim).storageClass })
    assertEquals(listOf(false, false), items.map { (it as AttentionItem.PendingClaim).classMissing })
  }

  @Test
  fun withoutTheClassesAClaimOfAClassIsListedOnlyOnceItsNodeIsChosen() {
    assertEquals(listOf("placed", "none"), names(listOf(claim("data"), claim("placed", node = "n1", created = "2026-12-04T12:00:00Z"), claim("none", storageClass = null)), known = null))
  }

  @Test
  fun theOldestComesFirst() {
    assertEquals(listOf("b", "a"), names(listOf(claim("a", created = "2026-12-04T13:30:00Z"), claim("b", created = "2026-12-04T09:00:00Z"))))
  }

  @Test
  fun aClaimListReadsFromTheApi() {
    val list =
      json.decodeFromString(
        ClaimList.serializer(),
        """{"items":[{"metadata":{"name":"data","namespace":"media","creationTimestamp":"$old","annotations":{"volume.kubernetes.io/selected-node":"n1"}},"spec":{"storageClassName":"local","resources":{}},"status":{"phase":"Pending"}}]}""",
      )
    assertEquals(listOf("data"), names(list.items))
  }
}
