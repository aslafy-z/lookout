package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeApiException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ObjectFollowTest {

  private fun step(n: Int) = WorkloadLive(Json.parseToJsonElement("""{"step":$n}""").jsonObject)

  private fun read(obj: JsonObject): Int = obj["step"]!!.jsonPrimitive.int

  @Test
  fun theObjectIsFollowedUntilItSettlesAndWhatComesAfterIsNotRead() = runTest {
    val told = followObject({ flowOf(step(1), step(2), step(3), step(4)) }, ::read, { it < 3 }).toList()
    assertEquals(listOf(1, 2, 3), told)
  }

  @Test
  fun timeAloneEndsAFollowWhoseWatchSaysNothingMore() = runTest {
    val told = followObject({ flow { emit(step(1)); awaitCancellation() } }, ::read, { currentTime < 5_000 }).toList()
    assertEquals(listOf(1), told)
    assertEquals(5_000L, currentTime)
  }

  @Test
  fun aWatchTheServerClosedOrThatFailedStartsAgain() = runTest {
    var opened = 0
    val told =
      followObject({
        when (opened++) {
          0 -> flowOf(step(1))
          1 -> flow { throw KubeApiException(410, "too old resource version") }
          else -> flowOf(step(2), step(3))
        }
      }, ::read, { it < 3 }).toList()
    assertEquals(3, opened)
    assertEquals(listOf(1, 2, 3), told)
  }

  @Test
  fun anObjectThatIsGoneOrAWatchThatIsRefusedEndsItWithNothing() = runTest {
    assertEquals(listOf(null), followObject({ flowOf(WorkloadLive(null)) }, ::read, { true }).toList())
    assertEquals(listOf(null), followObject({ flow<WorkloadLive> { throw KubeApiException(403, "forbidden") } }, ::read, { true }).toList())
  }
}
