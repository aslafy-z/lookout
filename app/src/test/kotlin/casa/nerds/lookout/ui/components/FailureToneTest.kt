package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Test

class FailureToneTest {

  @Test
  fun theWayOrTheServerFailingIsDegraded() {
    listOf(FailureKind.OFFLINE, FailureKind.NO_NAME, FailureKind.REFUSED, FailureKind.NO_ANSWER, FailureKind.SERVER, FailureKind.OTHER).forEach { assertEquals(it.name, FailureTone.DEGRADED, it.tone()) }
  }

  @Test
  fun aRefusalOfWhoAsksFails() {
    listOf(FailureKind.CREDENTIALS, FailureKind.FORBIDDEN, FailureKind.SIGN_IN, FailureKind.CERTIFICATE_ENDED, FailureKind.UNTRUSTED, FailureKind.TALOS_CREDENTIALS).forEach { assertEquals(it.name, FailureTone.FAILING, it.tone()) }
  }
}
