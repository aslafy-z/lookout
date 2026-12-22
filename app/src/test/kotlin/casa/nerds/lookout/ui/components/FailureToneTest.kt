package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.toNotice
import org.junit.Assert.assertEquals
import org.junit.Test

class FailureToneTest {

  @Test
  fun theWayOrTheServerFailingIsCaution() {
    listOf(FailureKind.OFFLINE, FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER, FailureKind.SERVER, FailureKind.OTHER).forEach { assertEquals(it.name, Tone.CAUTION, it.tone()) }
  }

  @Test
  fun aRefusalOfTheCredentialsIsCritical() {
    listOf(FailureKind.CREDENTIALS, FailureKind.SIGN_IN, FailureKind.CERTIFICATE_ENDED, FailureKind.UNTRUSTED, FailureKind.TALOS_CREDENTIALS).forEach { assertEquals(it.name, Tone.CRITICAL, it.tone()) }
  }

  @Test
  fun aRoleThatMayNotReadIsGray() {
    assertEquals(Tone.NEUTRAL, FailureKind.FORBIDDEN.tone())
  }

  @Test
  fun aFailedReadAndItsNoticeHaveOneTone() {
    FailureKind.entries.forEach { assertEquals(it.name, it.toNotice().tone, it.tone()) }
  }
}
