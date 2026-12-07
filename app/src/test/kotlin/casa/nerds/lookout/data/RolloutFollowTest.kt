package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.RolloutPhase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RolloutFollowTest {

  private fun daemonSet(updated: Int, available: Int = updated) =
    WorkloadLive(Json.parseToJsonElement("""{"metadata":{"generation":1},"status":{"observedGeneration":1,"desiredNumberScheduled":3,"updatedNumberScheduled":$updated,"numberAvailable":$available}}""").jsonObject)

  @Test
  fun theRolloutIsFollowedUntilItIsOverThenSaidCompleteForAWhile() = runTest {
    val states = followRollout("DaemonSet", { flowOf(daemonSet(1), daemonSet(2), daemonSet(3, available = 2), daemonSet(3), daemonSet(3)) }).toList()
    // Every pod updated and one not available yet is still the rollout; what comes after its end is not read.
    assertEquals(listOf(RolloutPhase.RUNNING, RolloutPhase.RUNNING, RolloutPhase.COMPLETE, RolloutPhase.COMPLETE), states.map { it?.phase })
    assertEquals(listOf(true, true, true, false), states.map { it!!.running || it.settling })
    assertEquals(ROLLOUT_DONE_SHOWN, currentTime)
  }

  @Test
  fun aWatchTheServerClosedOrThatFailedStartsAgain() = runTest {
    var opened = 0
    val states =
      followRollout("DaemonSet", {
        when (opened++) {
          0 -> flowOf(daemonSet(1))
          1 -> flow { throw KubeApiException(410, "too old resource version") }
          else -> flowOf(daemonSet(2), daemonSet(3))
        }
      }).toList()
    assertEquals(3, opened)
    assertEquals(listOf(1, 2, 3), states.map { it!!.done })
  }

  @Test
  fun aWorkloadThatIsGoneOrAWatchThatIsRefusedEndsItWithNothingToShow() = runTest {
    assertEquals(listOf(null), followRollout("DaemonSet", { flowOf(WorkloadLive(null)) }).toList())
    assertEquals(listOf(null), followRollout("DaemonSet", { flow { throw KubeApiException(403, "forbidden") } }).toList())
    assertEquals(0, currentTime)
  }
}
