package casa.nerds.lookout.data

import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WriteFollowsTest {
  private val start = Instant.parse("2026-12-24T18:00:00Z")

  /** Follows an object that says in one word where it is. */
  private val follow =
    object : WriteFollow {
      override val going = raw("going")
      override val late = raw("nobody took it")

      override fun taken(obj: JsonObject) = obj.text("at") == "running"

      override fun ended(obj: JsonObject) =
        when (obj.text("at")) {
          "done" -> WriteEnd(raw("it worked"))
          "failed" -> WriteEnd(raw("it broke"), trouble = true)
          "waits" -> WriteEnd(raw("after another"), waits = true)
          else -> null
        }
    }

  private fun live(at: String) = WorkloadLive(Json.parseToJsonElement("""{"at":"$at"}""").jsonObject)

  /** What is told of an object that goes through [steps], one a minute, then stays. */
  private suspend fun TestScope.went(vararg steps: String): Notice? {
    val watch = {
      flow {
        steps.forEach {
          emit(live(it))
          delay(60_000)
        }
        awaitCancellation()
      }
    }
    return howItWent(follow, watch, clock = { start.plusMillis(testScheduler.currentTime) })
  }

  @Test
  fun theEndIsToldInItsTone() = runTest {
    assertEquals("it worked" to Tone.POSITIVE, went("asked", "running", "done")?.let { it.title.en() to it.tone })
    assertEquals("it broke" to Tone.CRITICAL, went("asked", "running", "failed")?.let { it.title.en() to it.tone })
    assertEquals("after another" to Tone.CAUTION, went("waits")?.let { it.title.en() to it.tone })
  }

  @Test
  fun oneNobodyTakesIsNotWaitedForWithoutEnd() = runTest {
    assertEquals("nobody took it" to Tone.CAUTION, went("asked")?.let { it.title.en() to it.tone })
    assertTrue("a couple of minutes", testScheduler.currentTime in 120_000..130_000)
    assertEquals("one that is under way has its time", "it worked", went("running", "running", "running", "running", "running", "done")?.title?.en())
  }

  @Test
  fun anObjectThatIsGoneTellsNothing() = runTest { assertNull(howItWent(follow, { flow { emit(WorkloadLive(null)) } })) }
}
