package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadFailedFixTest {

  @Test
  fun retryOnlyOnACaution() {
    assertEquals(Fix.RETRY, readFailedFix(Tone.CAUTION, retry = true, seeAccess = true))
    assertNull(readFailedFix(Tone.CRITICAL, retry = true, seeAccess = true))
    assertNull(readFailedFix(Tone.NEUTRAL, retry = true, seeAccess = false))
    assertNull(readFailedFix(Tone.CAUTION, retry = false, seeAccess = true))
  }

  @Test
  fun seeAccessOnlyOnAGrayRefusal() {
    assertEquals(Fix.SEE_ACCESS, readFailedFix(Tone.NEUTRAL, retry = true, seeAccess = true))
    assertNull(readFailedFix(Tone.CRITICAL, retry = false, seeAccess = true))
  }

  @Test
  fun aTalosReadOffersRetryAlone() {
    val retry = {}
    assertEquals(mapOf(Fix.RETRY to retry), talosFixes(retry))
    assertEquals(emptyMap<Fix, () -> Unit>(), talosFixes(null))
  }

  @Test
  fun aTalosReadNeverOffersRetryOnRefusedCredentials() {
    val fixes = talosFixes {}
    val credentials = listOf(FailureKind.TALOS_CREDENTIALS, FailureKind.CERTIFICATE_ENDED, FailureKind.CLIENT_REFUSED, FailureKind.UNTRUSTED, FailureKind.CREDENTIALS)
    credentials.forEach { assertNull(it.name, readFailedFix(it.tone(), Fix.RETRY in fixes, Fix.SEE_ACCESS in fixes)) }
    assertNull(readFailedFix(FailureKind.FORBIDDEN.tone(), Fix.RETRY in fixes, Fix.SEE_ACCESS in fixes))
    listOf(FailureKind.NO_ANSWER, FailureKind.REFUSED, FailureKind.SERVER).forEach { assertEquals(it.name, Fix.RETRY, readFailedFix(it.tone(), Fix.RETRY in fixes, Fix.SEE_ACCESS in fixes)) }
  }
}
