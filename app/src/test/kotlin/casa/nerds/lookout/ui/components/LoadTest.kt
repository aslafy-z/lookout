package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.KubeApiException
import java.net.SocketTimeoutException
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoadTest {
  private val at = Instant.parse("2026-12-09T14:02:00Z").toEpochMilli()
  private val timeout = ReadFailure.of(SocketTimeoutException("timeout"))

  @Test
  fun aFailedRefreshKeepsTheValueUnderAStaleNoticeDatedWhenItWasRead() {
    val load = Loaded("pods", fetchedAt = at, error = timeout).toLoad() as Load.Ready
    assertEquals("pods", load.value)
    val notice = load.problem!!
    assertEquals(Freshness.Stale(Instant.ofEpochMilli(at)), notice.freshness)
    assertEquals(Presentation.COMPACT, notice.presentation)
    assertEquals(Tone.CAUTION, notice.tone)
  }

  @Test
  fun aValueAStreamKeepsCurrentIsNotStale() {
    assertNull((Loaded("pods", fetchedAt = at, error = timeout, live = true).toLoad() as Load.Ready).problem)
  }

  @Test
  fun nothingReadIsAnExpandedNotice() {
    val notice = (Loaded<String>(error = timeout).toLoad() as Load.Failed).notice
    assertEquals(Presentation.EXPANDED, notice.presentation)
    assertEquals(listOf(Fix.RETRY), notice.fixes)
  }

  @Test
  fun aTalosPageMendsTheTalosconfig() {
    val refused = ReadFailure.of(KubeApiException(401, "Unauthorized"))
    assertEquals(FailureKind.CREDENTIALS, refused.kind)
    assertEquals(listOf(Fix.CLUSTER_SETTINGS), (Loaded<String>(error = refused).toLoad() as Load.Failed).notice.fixes)
    assertEquals(listOf(Fix.TALOS_SETTINGS), (Loaded<String>(error = refused).toLoad(talos = true) as Load.Failed).notice.fixes)
  }

  @Test
  fun aValueReadWithoutFailureHasNoNotice() {
    assertNull((Loaded("pods", fetchedAt = at).toLoad() as Load.Ready).problem)
    assertEquals(Load.Loading, Loaded<String>().toLoad())
  }
}
