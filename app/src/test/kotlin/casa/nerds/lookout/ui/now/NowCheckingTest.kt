package casa.nerds.lookout.ui.now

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
    val claims = NowChecking(AT, parts = setOf(NowPart.CLAIMS), shown = true)
    assertTrue(claims.of(volume))
    assertFalse(claims.of(cordoned))
    val pods = NowChecking(AT, pods = true, shown = true)
    assertTrue(pods.of(cordoned))
    assertFalse(pods.of(volume))
    assertFalse("no read tells it", pods.of(certificate))
  }

  @Test
  fun nothingSaysItInTheFirstMoment() {
    val quick = NowChecking(AT, nodes = true, parts = setOf(NowPart.CLAIMS))
    assertFalse(quick.of(cordoned))
    assertFalse(quick.of(volume))
    assertFalse(quick.of(NowPart.CLAIMS))
    assertNull(quick.told)
    assertEquals("a snapshot is dated from the first frame", AT, quick.copy(saved = true).told)
  }

  @Test
  fun theTimeStandsUntilAllWasReadAgain() {
    assertEquals(AT, NowChecking(AT, parts = setOf(NowPart.HELM), shown = true).told)
    assertNull(NowChecking(AT, saved = true, shown = true).told)
  }

  private companion object {
    const val AT = 1_766_480_000_000L
  }
}
