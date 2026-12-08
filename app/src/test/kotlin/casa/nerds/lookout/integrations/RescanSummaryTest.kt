package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

class RescanSummaryTest {
  private val argo = Integration(IntegrationKind.ARGO_CD, raw("argoproj.io"))
  private val certs = Integration(IntegrationKind.CERT_MANAGER, raw("cert-manager.io"))
  private val talos = Integration(IntegrationKind.TALOS, raw("6 of 6 nodes"))
  private fun prometheus(namespace: String) = Integration(IntegrationKind.PROMETHEUS, raw(""), ServiceRef(namespace, "prometheus-operated", 9090))

  @Test
  fun theSameIntegrationsSayNothingChanged() {
    assertEquals("Nothing changed", RescanSummary.of(listOf(argo, certs), listOf(certs, argo), null).en())
  }

  @Test
  fun newAndGoneOnesAreNamedAfterTheCountTheListShows() {
    assertEquals("2 integrations found · new: Argo CD", RescanSummary.of(listOf(certs, talos), listOf(certs, argo, talos), null).en())
    assertEquals("1 integration found · gone: Argo CD", RescanSummary.of(listOf(certs, argo), listOf(certs), null).en())
    assertEquals("1 integration found · new: Talos Linux · gone: cert-manager", RescanSummary.of(listOf(argo, certs), listOf(argo, talos), null).en())
  }

  @Test
  fun twoOfAKindAreNamedOnce() {
    assertEquals("2 integrations found · new: Prometheus", RescanSummary.of(emptyList(), listOf(prometheus("a"), prometheus("b")), null).en())
  }

  @Test
  fun aFirstAnswerOnlyCounts() {
    assertEquals("0 integrations found", RescanSummary.of(null, emptyList(), null).en())
    assertEquals("1 integration found", RescanSummary.of(null, listOf(argo, talos), null).en())
  }

  @Test
  fun aFailureIsToldInItsPlainWords() {
    val failure = ReadFailure.of(UnknownHostException("lab.example"))
    assertEquals(failure.sentence.en(), RescanSummary.of(listOf(argo), listOf(argo), failure).en())
    val other = ReadFailure.of(IllegalStateException("boom"))
    assertEquals("Rescan failed: boom", RescanSummary.of(listOf(argo), listOf(argo), other).en())
  }
}
