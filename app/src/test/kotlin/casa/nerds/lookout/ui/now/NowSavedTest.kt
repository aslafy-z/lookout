package casa.nerds.lookout.ui.now

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.store.NowSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowSavedTest {
  private val full = AttentionItem.VolumeFilling("media", "data", 93, null, 93, 100, listOf("db-0"))

  /** A cold start on a snapshot of 14:02 with a nearly full volume and three etcd members. */
  private val snapshot =
    NowUiState.Ready("lab", "https://10.5.0.2:6443", core = emptyList(), volumes = listOf(full), summary = NowSummary(etcdMembers = 3), savedAt = SAVED, saved = NowPart.entries.toSet())

  @Test
  fun aSnapshotShownWhileTheClusterFailsIsNotNow() {
    assertNull(snapshot.notReadSince)
    assertEquals(SAVED, snapshot.copy(problem = ReadFailure.of(java.net.ConnectException("refused"))).notReadSince)
  }

  @Test
  fun whatWasReadInThisRunIsNotNowOnceTheClusterFails() {
    val live = snapshot.assessed(emptyList(), READ, failedMeanwhile = false)
    assertNull(live.notReadSince)
    assertEquals(READ, live.copy(problem = ReadFailure.of(java.net.ConnectException("refused"))).notReadSince)
  }

  @Test
  fun aColdStartKeepsTheSavedPartsUntilTheirReadsAnswer() {
    val live = snapshot.assessed(emptyList(), READ, failedMeanwhile = false)
    assertEquals(listOf<AttentionItem>(full), live.volumes)
    assertEquals(3, live.summary.etcdMembers)
    assertNull(live.savedAt)
  }

  @Test
  fun backFromAFailureTheSavedPartsNotReadSinceGo() {
    val etcdRead = snapshot.copy(summary = NowSummary(etcdMembers = 2)).read(NowPart.ETCD)
    val back = etcdRead.assessed(emptyList(), READ, failedMeanwhile = true)
    assertTrue(back.volumes.isEmpty())
    // etcd answered through Talos meanwhile: what it told stays.
    assertEquals(2, back.summary.etcdMembers)
    assertTrue(back.saved.isEmpty())
  }

  @Test
  fun aSnapshotKeepsTheTilesItHoldsAReadingFor() {
    val tiles = snapshot.copy(summary = NowSummary(apps = 7, cephHealth = "OK", etcdMembers = 3, helmReleases = 3)).withSavedTiles()
    assertTrue(tiles.argo && tiles.ceph && tiles.helmOn && tiles.etcd != null)
    assertFalse("no NodePool read", tiles.karpenterOn)
    assertFalse("nothing read, no tile", NowUiState.Ready("lab", "https://10.5.0.2:6443").withSavedTiles().argo)
    assertFalse("found since: Argo CD turned off", snapshot.copy(summary = NowSummary(apps = 7), integrationsFound = true).withSavedTiles().argo)
    assertTrue("etcd waits for the nodes, not the integrations", snapshot.copy(integrationsFound = true).withSavedTiles().etcd != null)
  }

  private companion object {
    const val SAVED = 1_000_000L
    const val READ = 2_000_000L
  }
}
