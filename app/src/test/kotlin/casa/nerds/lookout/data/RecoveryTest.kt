package casa.nerds.lookout.data

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryTest {

  @Test
  fun aClusterThatAnswersAgainIsOneRecovery() = runBlocking {
    // Reads that never failed, and failures that go on, are none.
    assertEquals(0, flowOf(false, false).recoveries().toList().size)
    assertEquals(0, flowOf(true, true).recoveries().toList().size)
    // Each failure that ends is one, however many failed reads it took.
    assertEquals(2, flowOf(false, true, true, false, false, true, false).recoveries().toList().size)
  }
}
