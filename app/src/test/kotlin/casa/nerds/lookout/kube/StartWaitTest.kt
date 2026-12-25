package casa.nerds.lookout.kube

import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartWaitTest {
  private var looks = 0

  @Test
  fun aLookWithoutAnAnswerIsFollowedByAnother() = runTest {
    val end =
      awaitStart {
        when (looks++) {
          0 -> throw IOException("Software caused connection abort")
          1 -> throw KubeApiException(503, "etcdserver: leader changed")
          2 -> throw KubeApiException(429, "too many requests")
          3 -> false
          else -> true
        }
      }
    assertTrue(end.runs)
    assertEquals(5, looks)
  }

  @Test
  fun aRefusalEndsTheWait() = runTest {
    val refused =
      runCatching {
        awaitStart {
          looks++
          throw KubeApiException(403, "pods is forbidden")
        }
      }
    assertEquals("pods is forbidden", refused.exceptionOrNull()?.message)
    assertEquals(1, looks)
  }

  @Test
  fun theWaitEndsAndTellsAnApiServerThatStoppedAnswering() = runTest {
    val pending = awaitStart(withinMs = 3_000) { false }
    assertFalse(pending.runs)
    assertNull(pending.silence)
    val silent = awaitStart(withinMs = 3_000) { if (looks++ == 0) false else throw IOException("timeout") }
    assertFalse(silent.runs)
    assertEquals("timeout", silent.silence?.message)
  }
}
