package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.Json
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
