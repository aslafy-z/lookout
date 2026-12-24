package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.RancherTlsException
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.SocketTimeoutException
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeTest {
  private val since = Instant.parse("2026-12-09T14:02:00Z")

  private fun notice(cause: Cause = Cause.FAILED, scope: Scope = Scope.PAGE, freshness: Freshness = Freshness.Live, source: Source? = null) =
    Notice(cause, raw("t"), scope = scope, freshness = freshness, source = source, fixes = listOf(Fix.RETRY))

  @Test
  fun thePresentationFollowsTheScopeAndTheFreshness() {
    assertEquals(Presentation.EXPANDED, notice(freshness = Freshness.Missing).presentation)
    assertEquals(Presentation.COMPACT, notice(freshness = Freshness.Stale(since)).presentation)
    assertEquals(Presentation.EXPANDED, notice(scope = Scope.OPERATION).presentation)
    assertEquals(Presentation.INLINE, notice(scope = Scope.SECTION, freshness = Freshness.Missing).presentation)
    assertEquals(Presentation.INLINE, notice(scope = Scope.ROW).presentation)
  }

  @Test
  fun aFactOrAResultIsANoteExceptOnARow() {
    assertEquals(Presentation.NOTE, Notice(Cause.INFO, raw("Demo cluster")).presentation)
    assertEquals(Presentation.NOTE, Notice(Cause.SUCCESS, raw("Scaled"), scope = Scope.OPERATION).presentation)
    assertEquals(Presentation.NOTE, Notice(Cause.MANAGED, raw("Argo CD"), scope = Scope.SECTION, fixes = listOf(Fix.OPEN)).presentation)
    assertEquals(Presentation.INLINE, Notice(Cause.INFO, raw("row"), scope = Scope.ROW).presentation)
    // A caution is never a note, even with nothing to do about it.
    assertFalse(Notice(Cause.INFO, raw("x"), tone = Tone.CAUTION).informational)
    assertFalse(Notice(Cause.INFO, raw("x"), fixes = listOf(Fix.RETRY)).informational)
  }

  @Test
  fun aFactOfTheCredentialsThatOpensTheAccessIsANote() {
    val limited = Notice(Cause.DENIED, raw("These credentials may not read everything"), tone = Tone.NEUTRAL, recovery = Recovery.NONE, scope = Scope.SECTION, fixes = listOf(Fix.SEE_ACCESS))
    assertEquals(Presentation.NOTE, limited.presentation)
    // A refusal a person has to mend is not a fact: it keeps the anatomy.
    assertEquals(Presentation.INLINE, FailureKind.FORBIDDEN.toNotice().copy(scope = Scope.SECTION).presentation)
  }

  @Test
  fun theIconTellsCoverageThenFreshnessThenCause() {
    assertEquals(Glyph.FAILED, notice().glyph)
    assertEquals(Glyph.STALE, notice(freshness = Freshness.Stale(since)).glyph)
    assertEquals(Glyph.PARTIAL, notice(freshness = Freshness.Stale(since)).copy(parts = listOf(notice())).glyph)
  }

  @Test
  fun aPartialTakesTheLoudestToneOfItsParts() {
    val parts = listOf(Notice(Cause.DENIED, raw("a"), tone = Tone.NEUTRAL), Notice(Cause.FAILED, raw("b"), tone = Tone.CRITICAL))
    assertEquals(Tone.CRITICAL, Notice(Cause.INFO, raw("p"), tone = Tone.NEUTRAL, parts = parts).loudest)
  }

  @Test
  fun staleContentIsNeverQuieterThanACaution() {
    val denied = FailureKind.FORBIDDEN.toNotice()
    assertEquals(Tone.NEUTRAL, denied.tone)
    assertEquals(Tone.CAUTION, denied.stale(since).tone)
    assertEquals(Tone.CRITICAL, FailureKind.CREDENTIALS.toNotice().stale(since).tone)
    assertEquals(Freshness.Stale(since), denied.stale(since).freshness)
  }

  @Test
  fun everyKindHasACauseATitleAndAFix() {
    for (kind in FailureKind.entries) {
      val n = kind.toNotice()
      assertTrue(kind.name, n.title.en().isNotBlank())
      assertTrue(kind.name, n.fixes.isNotEmpty())
      // Retry is offered when asking again may pass, or when what is wrong is mended out of Lookout.
      assertEquals(kind.name, Fix.RETRY in n.fixes, n.recovery == Recovery.AUTOMATIC || kind in setOf(FailureKind.CLOCK_LATE, FailureKind.SERVER_EXPIRED, FailureKind.TLS))
      // What a shared read tries again soon (Resource) passes by itself; a failure of no known kind waits for its own poll.
      assertEquals(kind.name, kind.passes, n.recovery == Recovery.AUTOMATIC && kind != FailureKind.OTHER)
    }
  }

  @Test
  fun theWayIsAmberTheCredentialsRedAndARoleGray() {
    // A page that timed out may pass: amber, with Retry.
    FailureKind.NO_ANSWER.toNotice().let {
      assertEquals(Cause.DISCONNECTED, it.cause)
      assertEquals(Tone.CAUTION, it.tone)
      assertEquals(listOf(Fix.RETRY), it.fixes)
      assertEquals("Connection timed out", it.title.en())
    }
    FailureKind.CREDENTIALS.toNotice().let {
      assertEquals(Cause.DENIED, it.cause)
      assertEquals(Tone.CRITICAL, it.tone)
      assertEquals(listOf(Fix.CLUSTER_SETTINGS), it.fixes)
    }
    // Nothing at the address or no such name: the address in the cluster's settings may be what is wrong.
    assertEquals(listOf(Fix.RETRY, Fix.CLUSTER_SETTINGS), FailureKind.REFUSED.toNotice().fixes)
    assertEquals(listOf(Fix.RETRY, Fix.CLUSTER_SETTINGS), FailureKind.NO_NAME.toNotice().fixes)
    assertEquals(listOf(Fix.SIGN_IN), FailureKind.SIGN_IN.toNotice().fixes)
    // What no setting of Lookout mends: the clock of the device, the server's certificate, a proxy on the way.
    assertEquals(listOf(Fix.DATE_SETTINGS, Fix.RETRY), FailureKind.CLOCK_LATE.toNotice().fixes)
    assertEquals(listOf(Fix.RETRY), FailureKind.SERVER_EXPIRED.toNotice().fixes)
    assertEquals(listOf(Fix.RETRY), FailureKind.TLS.toNotice().fixes)
    assertEquals(listOf(Fix.TALOS_SETTINGS), FailureKind.TALOS_CREDENTIALS.toNotice().fixes)
    FailureKind.FORBIDDEN.toNotice().let {
      assertEquals(Tone.NEUTRAL, it.tone)
      assertEquals(listOf(Fix.SEE_ACCESS), it.fixes)
      assertEquals("Access denied", it.title.en())
    }
    assertEquals(Tone.CAUTION, FailureKind.SERVER.toNotice().tone)
  }

  @Test
  fun aReadFailureKeepsItsSentenceAsBodyAndItsWordsAsDetail() {
    val timeout = ReadFailure.of(SocketTimeoutException("timeout")).toNotice()
    assertEquals("Connection timed out", timeout.title.en())
    assertEquals(ReadFailure.of(SocketTimeoutException("timeout")).sentence.en(), timeout.body?.en())
    assertEquals("timeout", timeout.detail?.en())
    assertEquals(Freshness.Missing, timeout.freshness)
    assertEquals(Presentation.EXPANDED, timeout.presentation)
  }

  @Test
  fun aFailureOfNoKnownKindIsToldInItsOwnWordsUnderTheTitleGiven() {
    val failure = ReadFailure.of(KubeApiException(409, "the object has been modified"))
    assertEquals(FailureKind.OTHER, failure.kind)
    val n = failure.toNotice(Scope.SECTION, title = txt(R.string.notice_failed))
    assertEquals("Read failed", n.title.en())
    assertEquals(failure.said.en(), n.body?.en())
    assertNull(n.detail)
    assertEquals(Presentation.INLINE, n.presentation)
  }

  @Test
  fun oneSourceAndOneCauseAreToldOnceAtTheirCommonPath() {
    val prometheus = Source("Prometheus")
    val charts = listOf("CPU", "Memory", "Network", "Filesystem").map { Report(listOf("pod", "metrics", it), notice(scope = Scope.SECTION, source = prometheus)) }
    val placed = place(charts)
    assertEquals(1, placed.size)
    assertEquals(listOf("pod", "metrics"), placed[0].at)
    assertEquals(Scope.SECTION, placed[0].notice.scope)
    assertEquals(charts.map { it.path }, placed[0].covered)
  }

  @Test
  fun aGroupAcrossTabsGoesUpToThePage() {
    val api = Source("api")
    val placed = place(listOf(Report(listOf("pod", "overview"), notice(scope = Scope.SECTION, source = api)), Report(listOf("pod", "metrics", "CPU"), notice(scope = Scope.SECTION, source = api))))
    assertEquals(listOf("pod"), placed.single().at)
    assertEquals(Scope.PAGE, placed.single().notice.scope)
  }

  @Test
  fun anotherCauseOrSourceOrNoSourceStaysWhereItWasReported() {
    val a = Source("a")
    val reports =
      listOf(
        Report(listOf("p", "x"), notice(Cause.FAILED, Scope.SECTION, source = a)),
        Report(listOf("p", "y"), notice(Cause.DENIED, Scope.SECTION, source = a)),
        Report(listOf("p", "z"), notice(Cause.FAILED, Scope.SECTION, source = Source("b"))),
        Report(listOf("p", "u"), notice(Cause.FAILED, Scope.SECTION)),
        Report(listOf("p", "v"), notice(Cause.FAILED, Scope.SECTION)),
      )
    val placed = place(reports)
    assertEquals(reports.map { it.path }, placed.map { it.at })
    assertTrue(placed.all { it.covered.isEmpty() && it.notice.scope == Scope.SECTION })
  }

  @Test
  fun aTalosRefusalKeepsItsRoleSentence() {
    val role = ReadFailure.of(GrpcException(7, "not authorized")).toNotice()
    assertEquals("Access denied", role.title.en())
    assertEquals(txt(R.string.talos_api_role).en(), role.body?.en())
    assertEquals("not authorized", role.detail?.en())
  }

  @Test
  fun onATalosPageTheCredentialsAreMendedOnTheTalosPage() {
    assertEquals(listOf(Fix.TALOS_SETTINGS), FailureKind.UNTRUSTED.toNotice().onTalos().fixes)
    assertEquals(listOf(Fix.TALOS_SETTINGS), FailureKind.TALOS_CREDENTIALS.toNotice().onTalos().fixes)
    // The cluster's access is Kubernetes roles: it says nothing of a Talos role.
    assertEquals(emptyList<Fix>(), FailureKind.FORBIDDEN.toNotice().onTalos().fixes)
    assertEquals(listOf(Fix.RETRY), FailureKind.NO_ANSWER.toNotice().onTalos().fixes)
  }

  @Test
  fun twoProblemsOfOneSourceAreNotMerged() {
    val api = Source("api")
    val forbidden = ReadFailure.of(KubeApiException(403, "events is forbidden")).toNotice(Scope.SECTION, source = api)
    val credentials = ReadFailure.of(KubeApiException(401, "Unauthorized")).toNotice(Scope.SECTION, source = api)
    val otherList = ReadFailure.of(KubeApiException(403, "nodes is forbidden")).toNotice(Scope.SECTION, source = api)
    // A 403 and a 401 are both "denied", and two 403s name two lists: three problems, each where it was reported.
    val placed = place(listOf(Report(listOf("p", "a"), forbidden), Report(listOf("p", "b"), credentials), Report(listOf("p", "c"), otherList)))
    assertEquals(listOf(listOf("p", "a"), listOf("p", "b"), listOf("p", "c")), placed.map { it.at })
  }

  @Test
  fun wordsThatSayTheNextStepAreTheBodyAndNotRepeatedAsDetail() {
    val n = ReadFailure.of(RancherTlsException(raw("Import the config again from Rancher."), javax.net.ssl.SSLHandshakeException("handshake"))).toNotice()
    assertEquals("Import the config again from Rancher.", n.body?.en())
    assertNull(n.detail)
  }

  @Test
  fun stalePartsReadAMomentApartAreOneProblemAsOldAsTheOldest() {
    val prometheus = Source("Prometheus")
    val failure = ReadFailure.of(SocketTimeoutException("timeout"))
    val reports = (0L..3L).map { i -> Report(listOf("pod", "metrics", "chart$i"), failure.toNotice(Scope.SECTION, source = prometheus).stale(since.plusMillis(i * 7))) }
    val placed = place(reports).single()
    assertEquals(listOf("pod", "metrics"), placed.at)
    assertEquals(Freshness.Stale(since), placed.notice.freshness)
  }
}
