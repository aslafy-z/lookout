package casa.nerds.lookout.data

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTest {

  @Test
  fun listsAnswerOnceReadWithoutAFailure() {
    val read = Loaded(listOf(1), fetchedAt = 10)
    assertTrue(answering(read, read))
    // Never read (a cleared cache too) is not an answer, nor is a failure, even over an older value.
    assertFalse(answering(read, Loaded<List<Int>>()))
    assertFalse(answering(read, read.copy(error = ReadFailure.of(java.net.ConnectException("Connection refused")))))
    // A list the credentials may not read answers as far as it goes.
    assertTrue(answering(read, Loaded<List<Int>>(error = ReadFailure.of(casa.nerds.lookout.kube.KubeApiException(403, "pods is forbidden: User \"jo\" cannot list resource \"pods\"")))))
  }

  @Test
  fun aClusterThatAnswersAgainIsOneRecovery() = runBlocking {
    // Reads that never failed, and failures that go on, are none.
    assertEquals(0, flowOf(false, false).recoveries().toList().size)
    assertEquals(0, flowOf(true, true).recoveries().toList().size)
    // Each failure that ends is one, however many failed reads it took.
    assertEquals(2, flowOf(false, true, true, false, false, true, false).recoveries().toList().size)
  }
}
