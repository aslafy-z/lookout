package casa.nerds.lookout.data

import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosTargetTest {

  private suspend fun refusal(node: String?, machine: String, answers: suspend (String) -> String?): String? =
    runCatching { TalosTarget(answers).check(node, machine) }.exceptionOrNull()?.en()

  @Test
  fun aMachineIsItsNameOrTheShortFormOfIt() {
    assertTrue(TalosTarget.same("cp-1", "CP-1"))
    assertTrue(TalosTarget.same("cp-1", "cp-1.example.com"))
    assertTrue(TalosTarget.same("cp-1.example.com.", "cp-1"))
    assertFalse(TalosTarget.same("cp-1", "cp-10"))
    assertFalse(TalosTarget.same("cp-1.a.example.com", "cp-1.b.example.com"))
  }

  @Test
  fun aMachineKnownByItsAddressAloneIsNotHeldToAName() = runTest { assertNull(refusal("10.0.0.5", "10.0.0.5") { "cp-1" }) }

  @Test
  fun aMachineThatGivesNoNameOrDoesNotAnswerIsRefused() = runTest {
    assertTrue(refusal("10.0.0.5", "cp-1") { null }!!.contains("does not give its name"))
    assertTrue(refusal("10.0.0.5", "cp-1") { throw GrpcException(14, "desc = connection refused") }!!.contains("connection refused"))
  }
}
