package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NowNoticesTest {
  private val timeout = ReadFailure(FailureKind.NO_ANSWER, txt(R.string.read_no_answer), raw("SocketTimeoutException: timeout"))
  private val since = Instant.parse("2026-12-09T14:02:00Z").toEpochMilli()

  @Test
  fun aClusterNotReadOverWhatNowShowsIsAStaleStripDatedByTheLastRead() {
    val n = NowNotices.failure(timeout, since)!!
    assertEquals(Presentation.COMPACT, n.presentation)
    assertEquals(Freshness.Stale(Instant.ofEpochMilli(since)), n.freshness)
    assertEquals("Connection timed out", n.title.en())
    assertEquals(listOf(Fix.RETRY), n.fixes)
  }

  @Test
  fun aQuietNowSaysWhenTheVolumesWereNotMeasured() {
    val read = NowSummary(limited = false)
    assertNull(NowNotices.quiet(read, unmeasured = false))
    val n = NowNotices.quiet(read, unmeasured = true)
    assertEquals("Volumes not measured: needs nodes/proxy or a metrics store", n?.title?.en())
    assertEquals(Tone.NEUTRAL, n?.tone)
    assertEquals("one line is enough", "These credentials may not read everything", NowNotices.quiet(NowSummary(limited = true), unmeasured = true)?.title?.en())
    assertNull("still checking", NowNotices.quiet(NowSummary(), unmeasured = true))
  }

  @Test
  fun aClusterNeverReadIsTheWholeNoticeWithTheServersWords() {
    val n = NowNotices.failure(timeout, null)!!
    assertEquals(Presentation.EXPANDED, n.presentation)
    assertEquals(Freshness.Missing, n.freshness)
    assertEquals("SocketTimeoutException: timeout", n.detail?.en())
  }

  @Test
  fun refusedCredentialsSendToTheClusterPageAndStayRed() {
    val refused = ReadFailure(FailureKind.CREDENTIALS, txt(R.string.read_credentials), raw("Unauthorized"))
    val n = NowNotices.failure(refused, since)!!
    assertEquals(Tone.CRITICAL, n.tone)
    assertEquals(listOf(Fix.CLUSTER_SETTINGS), n.fixes)
  }

  @Test
  fun signedOutTheStripOnlyDatesWhatNowShowsAndTheSignInCardSaysTheRest() {
    val lapsed = ReadFailure(FailureKind.SIGN_IN, txt(R.string.read_sign_in), raw("Unauthorized"))
    val strip = NowNotices.failure(lapsed, since, signedOut = true)!!
    assertEquals(Presentation.COMPACT, strip.presentation)
    assertEquals(emptyList<Fix>(), strip.fixes)
    assertNull(strip.body)
    assertNull(strip.detail)
    assertNull(NowNotices.failure(lapsed, null, signedOut = true))
  }

  @Test
  fun nothingToTellWithoutAProblem() {
    assertNull(NowNotices.failure(null, since))
  }

  @Test
  fun aLimitedAccessIsAGrayNoteThatOpensTheAccess() {
    val n = NowNotices.limited()
    assertEquals(Presentation.NOTE, n.presentation)
    assertEquals(Tone.NEUTRAL, n.tone)
    assertEquals(Cause.DENIED, n.cause)
    assertEquals(listOf(Fix.SEE_ACCESS), n.fixes)
  }

  @Test
  fun talosAnsweringIsANoteThatOpensMachines() {
    val n = NowNotices.talosAnswers()
    assertEquals(Presentation.NOTE, n.presentation)
    assertEquals(listOf(Fix.OPEN), n.fixes)
    assertEquals("Machines", n.source?.name?.en())
  }
}
