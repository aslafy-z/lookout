package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowRefusalsTest {
  private val forbidden = ReadFailure(FailureKind.FORBIDDEN, txt(R.string.read_forbidden), raw("nodes is forbidden"))
  private val offline = ReadFailure(FailureKind.OFFLINE, txt(R.string.read_offline), raw("no network"))
  private val pods = Loaded<List<PodSummary>>(value = emptyList(), fetchedAt = 1)

  @Test
  fun nodesTheCredentialsMayNotListAreNoneForTheItemsRefusedOnTheTileAndNoProblem() {
    val nodes = Loaded<List<KubeNode>>(error = forbidden)
    assertEquals(emptyList<KubeNode>(), NowRefusals.nodes(nodes))
    assertTrue(NowRefusals.refused(nodes))
    assertNull(NowRefusals.problem(nodes, pods))
  }

  @Test
  fun aNodeReadThatFailedOtherwiseIsStillAProblem() {
    val nodes = Loaded<List<KubeNode>>(error = offline)
    assertNull(NowRefusals.nodes(nodes))
    assertFalse(NowRefusals.refused(nodes))
    assertEquals(offline, NowRefusals.problem(nodes, pods))
  }

  @Test
  fun podsRefusedEverywhereAreAProblem() {
    assertEquals(forbidden, NowRefusals.problem(Loaded(value = emptyList<KubeNode>(), fetchedAt = 1), Loaded<List<PodSummary>>(error = forbidden)))
  }

  @Test
  fun aListOnceReadIsNotRefusedByALaterFailure() {
    assertFalse(NowRefusals.refused(Loaded(value = emptyList<KubeNode>(), fetchedAt = 1, error = forbidden)))
  }

  @Test
  fun nothingToShowIsQuietOnlyWhenEverythingWasRead() {
    assertEquals(R.string.now_quiet, NowRefusals.quiet(NowSummary()))
    assertEquals(R.string.now_quiet_limited, NowRefusals.quiet(NowSummary(limited = true)))
    assertEquals(R.string.now_quiet_limited, NowRefusals.quiet(NowSummary(refused = setOf(NowTile.NODES))))
  }
}
