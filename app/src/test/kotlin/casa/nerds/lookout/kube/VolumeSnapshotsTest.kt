package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeSnapshotsTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun snapshot(status: String?, source: String = """{"persistentVolumeClaimName":"library"}"""): JsonObject =
    json("""{"metadata":{"name":"before-upgrade","namespace":"media"},"spec":{"volumeSnapshotClassName":"fast","source":$source}${status?.let { ""","status":$it""" }.orEmpty()}}""")

  private val ready = """{"readyToUse":true,"restoreSize":"20Gi","creationTime":"2026-12-24T09:00:00Z","boundVolumeSnapshotContentName":"snapcontent-1"}"""

  private val refused = """{"readyToUse":false,"error":{"time":"2026-12-24T11:00:00Z","message":"rpc error: the pool is full"}}"""

  private val library = json("""{"spec":{"accessModes":["ReadWriteMany"],"storageClassName":"fast","volumeMode":"Filesystem","volumeName":"pv-1","resources":{"requests":{"storage":"50Gi"}}}}""")

  private fun claimed(name: String, size: String, more: String, modes: String = """["ReadWriteOnce"]"""): JsonObject =
    json(
      """{"apiVersion":"v1","kind":"PersistentVolumeClaim","metadata":{"name":"$name","namespace":"media"},"spec":{"accessModes":$modes$more,
        "resources":{"requests":{"storage":"$size"}},"dataSource":{"apiGroup":"snapshot.storage.k8s.io","kind":"VolumeSnapshot","name":"before-upgrade"}}}"""
    )

  @Test
  fun aClaimIsMadeFromASnapshotAsTheOneItWasTakenFrom() {
    val draft = VolumeSnapshots.claim(snapshot(ready), SavedFrom(library))!!
    assertEquals("New claim from it", draft.label.en())
    assertEquals(claimed("library-restored", "50Gi", ""","storageClassName":"fast","volumeMode":"Filesystem"""", """["ReadWriteMany"]"""), draft.obj)
    assertEquals(listOf("No pod uses library-restored until a workload names it."), draft.notes.map { it.en() })
    // A claim cannot be smaller than what it is filled from.
    val grown = snapshot(ready.replace("20Gi", "80Gi"))
    assertEquals("80Gi", VolumeSnapshots.claim(grown, SavedFrom(library))!!.obj.text("spec", "resources", "requests", "storage"))
  }

  @Test
  fun aClaimThatIsGoneGivesItsNameBack() {
    val draft = VolumeSnapshots.claim(snapshot(ready), SavedFrom(null, gone = true))!!
    assertEquals(claimed("library", "20Gi", ""), draft.obj)
    assertEquals(listOf("library is gone: this one takes its name, so the pods that wait for it find it."), draft.notes.map { it.en() })
    assertEquals(listOf("The storage class is left to the default one: it must be of the driver that took the snapshot."), draft.fill.map { it.en() })
    // Not read is not gone.
    assertEquals("library-restored", VolumeSnapshots.claim(snapshot(ready), SavedFrom(null))!!.obj.text("metadata", "name"))
    val given = VolumeSnapshots.claim(snapshot(ready, """{"volumeSnapshotContentName":"snapcontent-1"}"""), SavedFrom(null))!!
    assertEquals("before-upgrade-restored", given.obj.text("metadata", "name"))
  }

  @Test
  fun aSnapshotWithoutASizeAsksForIt() {
    val draft = VolumeSnapshots.claim(snapshot("""{"readyToUse":true,"restoreSize":"0"}"""), SavedFrom(null, gone = true))!!
    assertEquals("", draft.obj.text("spec", "resources", "requests", "storage"))
    assertEquals("Set its size: the snapshot does not tell it.", draft.fill.last().en())
  }

  @Test
  fun thePageReadsTheClaimItWasTakenFromOnceItIsReady() = runBlocking {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    fun name() = runBlocking { VolumeSnapshots.read(kube, snapshot(ready)) }.next!!.obj.text("metadata", "name")
    server.enqueue(MockResponse(body = library.toString()))
    assertEquals("library-restored", name())
    assertEquals("/api/v1/namespaces/media/persistentvolumeclaims/library", server.takeRequest().target)
    server.enqueue(MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound","details":{"name":"library","kind":"persistentvolumeclaims"}}"""))
    assertEquals("library", name())
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden","details":{"name":"library","kind":"persistentvolumeclaims"}}"""))
    assertEquals("a refusal does not say it is gone", "library-restored", name())
    assertNull(VolumeSnapshots.read(kube, snapshot(refused)).next)
    assertEquals("nothing is read for one that cannot be used", 3, server.requestCount)
  }

  private fun bound(policy: String, uid: String = "u-1"): JsonObject =
    json("""{"spec":{"deletionPolicy":"$policy","volumeSnapshotRef":{"name":"before-upgrade","namespace":"media","uid":"$uid"}}}""")

  private fun named(status: String): JsonObject = json("""{"metadata":{"name":"before-upgrade","namespace":"media","uid":"u-1"},"status":$status}""")

  @Test
  fun aDeleteSaysWhatBecomesOfTheData() {
    val lost = VolumeSnapshots.goes(named(ready), bound("Delete"))!!
    assertEquals("The data of the snapshot is deleted with it: nothing can be restored from it after.", lost.warning?.en())
    assertEquals(listOf(KindCount("VolumeSnapshotContent", 1)), lost.goes)
    val kept = VolumeSnapshots.goes(named(ready), bound("Retain"))!!
    assertNull(kept.warning)
    assertEquals("Its data stays, by the deletion policy of its VolumeSnapshotContent.", kept.note?.en())
    assertEquals(listOf(KindCount("VolumeSnapshotContent", 1)), kept.stays)
    assertNull("the content is of another snapshot of that name", VolumeSnapshots.goes(named(ready), bound("Delete", uid = "u-0")))
    val grouped = named("""{"boundVolumeSnapshotContentName":"snapcontent-1","volumeGroupSnapshotName":"nightly"}""")
    val member = VolumeSnapshots.goes(grouped, bound("Delete"))!!
    assertEquals("It is part of the group snapshot nightly: it goes once that one is deleted.", member.note?.en())
    assertNull(member.warning)
  }

  @Test
  fun aContentDeletedByItselfIsHeldUntilItsSnapshotIs() = runBlocking {
    for (policy in listOf("Delete", "Retain")) {
      val held = VolumeSnapshots.goes(bound(policy)) { false }
      assertNull(policy, held.warning)
      assertEquals(policy, "It stays, with its data, until its VolumeSnapshot before-upgrade is deleted.", held.note?.en())
      val stuck = VolumeSnapshots.goes(bound(policy)) { true }
      assertNull(policy, stuck.warning)
      assertEquals(
        policy,
        "Its VolumeSnapshot before-upgrade is gone, so the snapshot controller does not finish the delete: it stays, with its data, until its finalizer is removed.",
        stuck.note?.en(),
      )
    }
  }

  @Test
  fun aContentNothingHoldsFollowsItsPolicy() = runBlocking {
    val marked = """"metadata":{"annotations":{"snapshot.storage.kubernetes.io/volumesnapshot-being-deleted":"yes"}},"spec":{"volumeSnapshotRef":{"name":"before-upgrade","namespace":"media","uid":"u-1"},"""
    val given = """"spec":{"source":{"snapshotHandle":"0001-0009"},"volumeSnapshotRef":{"name":"before-upgrade","namespace":"media"},"""
    for (content in listOf(marked, given)) {
      val lost = VolumeSnapshots.goes(json("""{$content"deletionPolicy":"Delete"}}""")) { error("not asked for") }
      assertEquals("The data of the snapshot is deleted with it: nothing can be restored from it after.", lost.warning?.en())
      val kept = VolumeSnapshots.goes(json("""{$content"deletionPolicy":"Retain"}}""")) { error("not asked for") }
      assertEquals("Its data stays on the storage, but nothing in the cluster leads to it once this is gone.", kept.note?.en())
    }
  }

  @Test
  fun aDeleteOfAContentLooksForTheSnapshotItNames() {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val api = "/apis/snapshot.storage.k8s.io/v1"
    fun deleted(snapshot: MockResponse) = runBlocking {
      server.dispatcher = { r -> if (r.target.startsWith("$api/volumesnapshotcontents/")) MockResponse(body = bound("Retain").toString()) else snapshot }
      VolumeSnapshots.deleted(kube, "VolumeSnapshotContent", "$api/volumesnapshotcontents/snapcontent-1")?.note?.en()
    }
    val waits = "It stays, with its data, until its VolumeSnapshot before-upgrade is deleted."
    assertEquals(waits, deleted(MockResponse(body = named(ready).toString())))
    assertEquals(listOf("$api/volumesnapshotcontents/snapcontent-1", "$api/namespaces/media/volumesnapshots/before-upgrade"), List(2) { server.takeRequest().target })
    assertEquals("these credentials may not read it", waits, deleted(MockResponse(code = 403, body = "{}")))
    val other = MockResponse(body = """{"metadata":{"name":"before-upgrade","namespace":"media","uid":"u-2"}}""")
    for (gone in listOf(MockResponse(code = 404, body = "{}"), other)) assertTrue(deleted(gone)!!.startsWith("Its VolumeSnapshot before-upgrade is gone"))
  }

  @Test
  fun aSnapshotJustTakenHasItsContentUnderAFixedName() {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val api = "/apis/snapshot.storage.k8s.io/v1"
    val taken = """{"metadata":{"name":"before-upgrade","namespace":"media","uid":"u-1"},"spec":{"source":{"persistentVolumeClaimName":"library"}}}"""
    server.dispatcher = { r -> MockResponse(body = if (r.target == "$api/volumesnapshotcontents/snapcontent-u-1") bound("Delete").toString() else taken) }
    assertNotNull(runBlocking { VolumeSnapshots.deleted(kube, "VolumeSnapshot", "$api/namespaces/media/volumesnapshots/before-upgrade") }?.warning)
  }

  @Test
  fun aDeleteReadsTheContentTheSnapshotIsBoundTo() {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val path = "/apis/snapshot.storage.k8s.io/v1/namespaces/media/volumesnapshots/before-upgrade"
    fun deleted(status: String = ready) = runBlocking {
      server.enqueue(MockResponse(body = named(status).toString()))
      VolumeSnapshots.deleted(kube, "VolumeSnapshot", path)
    }
    assertNull("not taken yet", deleted("{}"))
    server.dispatcher = { MockResponse(body = bound("Delete").toString()) }
    assertNotNull(deleted()?.warning)
    assertEquals(listOf(path, path, "/apis/snapshot.storage.k8s.io/v1/volumesnapshotcontents/snapcontent-1"), List(3) { server.takeRequest().target })
    server.dispatcher = { MockResponse(code = 404, body = "{}") }
    assertNull("the content is gone", deleted())
    server.dispatcher = { MockResponse(code = 403, body = "{}") }
    assertEquals("Whether its data goes with it is not known: its VolumeSnapshotContent was not read.", deleted()?.note?.en())
  }

  @Test
  fun aSnapshotThatCannotBeUsedMakesNoClaim() {
    assertNull(VolumeSnapshots.claim(snapshot(refused), SavedFrom(library)))
    assertNull(VolumeSnapshots.claim(snapshot(null), SavedFrom(library)))
  }

  @Test
  fun aSnapshotThatCanBeUsedSaysItsSizeAndWhenItWasTaken() {
    val read = VolumeSnapshots.snapshot(snapshot(ready), now)
    val page = read.en()
    assertEquals("Ready", page.headline)
    assertNull(page.problem)
    assertNull(read.health)
    assertEquals(listOf(StatEn("20Gi", "size")), page.stats)
    assertEquals(listOf("Taken" to "3 h ago"), page.rows)
    assertEquals(
      listOf(
        "claim" to Ref("PersistentVolumeClaim", "media", "library"),
        "content" to Ref("VolumeSnapshotContent", null, "snapcontent-1", "snapshot.storage.k8s.io"),
        "class" to Ref("VolumeSnapshotClass", null, "fast", "snapshot.storage.k8s.io"),
      ),
      page.links,
    )
  }

  @Test
  fun aSnapshotItsDriverRefusesSaysWhy() {
    val read = VolumeSnapshots.snapshot(snapshot(refused), now)
    val page = read.en()
    assertEquals("Not ready", page.headline)
    assertEquals("rpc error: the pool is full", page.problem)
    assertEquals(PageHealth.FAIL, read.health)
  }

  @Test
  fun aSnapshotBeingTakenIsUnderWay() {
    val read = VolumeSnapshots.snapshot(snapshot("""{"readyToUse":false}"""), now)
    val page = read.en()
    assertEquals("Not ready", page.headline)
    assertNull(page.problem)
    assertEquals(PageHealth.PENDING, read.health)
  }

  @Test
  fun aSnapshotNothingHasLookedAtSaysSo() {
    assertEquals("No status", VolumeSnapshots.snapshot(snapshot(null), now).en().headline)
  }

  @Test
  fun aSnapshotMadeFromAContentNamesItBeforeItIsBound() {
    val page = VolumeSnapshots.snapshot(snapshot(null, source = """{"volumeSnapshotContentName":"imported"}"""), now).en()
    assertEquals(listOf("content" to Ref("VolumeSnapshotContent", null, "imported", "snapshot.storage.k8s.io"), "class" to Ref("VolumeSnapshotClass", null, "fast", "snapshot.storage.k8s.io")), page.links)
  }

  @Test
  fun aContentSaysWhereItIsAndWhatBecomesOfIt() {
    fun content(policy: String) =
      VolumeSnapshots.content(
          json(
            """{"metadata":{"name":"snapcontent-1"},"spec":{"driver":"rbd.csi.example.com","deletionPolicy":"$policy","volumeSnapshotClassName":"fast",
              "volumeSnapshotRef":{"kind":"VolumeSnapshot","namespace":"media","name":"before-upgrade"}},
              "status":{"readyToUse":true,"restoreSize":21474836480,"snapshotHandle":"0001-0009"}}"""
          )
        )
        .en()
    val page = content("Delete")
    assertEquals("Ready", page.headline)
    assertEquals(listOf(StatEn("20.0 GiB", "size")), page.stats)
    assertEquals(listOf("Deletion policy" to "Delete: its data goes with the VolumeSnapshot", "Driver" to "rbd.csi.example.com", "Snapshot handle" to "0001-0009"), page.rows)
    assertEquals(
      listOf("snapshot" to Ref("VolumeSnapshot", "media", "before-upgrade", "snapshot.storage.k8s.io"), "class" to Ref("VolumeSnapshotClass", null, "fast", "snapshot.storage.k8s.io")),
      page.links,
    )
    assertEquals("Deletion policy" to "Retain: its data stays when the VolumeSnapshot is deleted", content("Retain").rows.firstOrNull())
  }

  @Test
  fun bothKindsHaveTheirPage() {
    assertNotNull(ClusterPages.of(VolumeSnapshots.GROUP, "VolumeSnapshot", snapshot(ready)))
    assertNotNull(ClusterPages.of(VolumeSnapshots.GROUP, "VolumeSnapshotContent", snapshot(ready)))
    assertNull("a kind of another group", ClusterPages.of("example.com", "VolumeSnapshot", snapshot(ready)))
  }

  @Test
  fun aListOfSnapshotsTellsTheOnesThatFailed() {
    assertEquals(InstanceHealth.OK, CustomKinds.instance(snapshot(ready)).health)
    assertNull(CustomKinds.instance(snapshot(ready)).state)
    val failed = CustomKinds.instance(snapshot(refused))
    assertEquals(InstanceHealth.FAIL, failed.health)
    assertEquals("rpc error: the pool is full", failed.state?.en())
    assertEquals(InstanceHealth.PENDING, CustomKinds.instance(snapshot("""{"readyToUse":false}""")).health)
    assertNull(CustomKinds.instance(snapshot(null)).health)
  }
}
