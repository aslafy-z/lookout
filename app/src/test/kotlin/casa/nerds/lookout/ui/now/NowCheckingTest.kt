package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AttentionItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowCheckingTest {

  private val cordoned = AttentionItem.NodeCordoned("node-a", "2026-12-23T10:00:00Z")
  private val volume = AttentionItem.PendingClaim("shop", "data", "2026-12-23T10:00:00Z", null, false)
  private val certificate = AttentionItem.KubeconfigCertificate(1_800_000_000, ended = false)

  @Test
  fun anItemWaitsForItsOwnSourceOnly() {
    val claims = NowChecking(AT, parts = setOf(NowPart.OfCluster.CLAIMS))
    assertTrue(claims.of(volume))
    assertFalse(claims.of(cordoned))
    val pods = NowChecking(AT, pods = true)
    assertTrue(pods.of(cordoned))
    assertFalse(pods.of(volume))
    assertFalse("no read tells it", pods.of(certificate))
  }

  @Test
  fun anOldStateWaitsWholeFromTheFirstFrame() {
    val snapshot = NowChecking.opening(AT, saved = true, now = AT + 1_000)
    assertTrue(snapshot.of(cordoned))
    assertTrue(snapshot.of(volume))
    assertTrue(snapshot.of(NowPart.OfCluster.CLAIMS))
    assertFalse("no read tells it", snapshot.of(certificate))
    assertEquals(AT, snapshot.told)
    assertEquals(AT, NowChecking.opening(AT, saved = false, now = AT + 10 * 60_000).told)
    assertFalse("left for a moment", NowChecking.opening(AT, saved = false, now = AT + 60_000).any)
    assertFalse("nothing was read yet", NowChecking.opening(null, saved = false, now = AT).any)
  }

  @Test
  fun theTimeStandsUntilAllWasReadAgain() {
    assertEquals(AT, NowChecking(AT, parts = setOf(NowPart.OfModule(IntegrationKind.HELM))).told)
    assertNull(NowChecking(AT, saved = true).told)
  }

  private companion object {
    const val AT = 1_766_480_000_000L
  }
}
