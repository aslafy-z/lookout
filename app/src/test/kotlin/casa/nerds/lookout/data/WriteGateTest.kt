package casa.nerds.lookout.data

import casa.nerds.lookout.demo.DemoApi
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WriteGateTest {

  @Test
  fun letsAnActionThroughOnAWritableCluster() = runTest {
    assertEquals("restarted", WriteGate { false }.pass { "restarted" })
  }

  @Test
  fun refusesBeforeTheActionRunsOnAReadOnlyCluster() = runTest {
    var sent = false
    val error = runCatching { WriteGate { true }.pass { sent = true } }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(ReadOnlyException.MESSAGE.en(), error!!.en())
    assertFalse(sent)
  }

  @Test
  fun asksTheSwitchAtEveryPass() = runTest {
    var readOnly = true
    val gate = WriteGate { readOnly }
    assertTrue(runCatching { gate.check() }.isFailure)
    readOnly = false
    assertEquals(3, gate.pass { 3 })
    readOnly = true
    assertTrue(runCatching { gate.pass { 3 } }.exceptionOrNull() is ReadOnlyException)
  }

  @Test
  fun refusesEveryActionOnTheDemoWhateverTheSwitchSays() = runTest {
    var sent = false
    val error = runCatching { WriteGate(demo = true) { false }.pass { sent = true } }.exceptionOrNull()
    assertTrue(error is ReadOnlyException)
    assertEquals(DemoApi.READ_ONLY.en(), error!!.en())
    assertFalse(sent)
  }
}
