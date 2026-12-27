package casa.nerds.lookout.page

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageProblemTest {
  /** A long message that starts at its cause: no controller Lookout knows wraps it. */
  private val refused = "the driver does not attach the volume while the machine that used it last gives no answer, and asks for it to be detached by hand first"

  @Test
  fun anObjectInTroubleSaysItsStateAndWhyInOneCard() {
    val since = Instant.parse("2026-12-07T16:30:00Z")
    val card = PageProblem.card(raw("Not ready"), raw("CrashLoopBackOff"), PageHealth.FAIL, since)!!
    assertEquals("Not ready", card.title.en())
    assertEquals("CrashLoopBackOff", card.body!!.en())
    assertNull("a sentence is whole on the card", card.detail)
    assertEquals(Tone.CRITICAL, card.tone)
    assertEquals(Presentation.EXPANDED, card.presentation)
    assertEquals(Recovery.PERSON, card.recovery)
    assertEquals(since, card.since)
    assertNull("the state alone is a card too", PageProblem.card(raw("Degraded"), null, PageHealth.FAIL)!!.body)
  }

  @Test
  fun aLongFailureIsStartedAndKeptWhole() {
    val card = PageProblem.card(null, raw(refused), PageHealth.FAIL)!!
    assertEquals("What the cluster says", card.title.en())
    assertEquals(refused, card.detail!!.en())
    assertTrue(card.excerpt)
  }

  @Test
  fun whatLookoutFoundIsNeverCut() {
    val attach = "Multi-Attach error for volume \"pvc-1\" Volume is already exclusively attached to one node and can't be attached to another"
    val found = txt(R.string.volume_attached_lost, "n1", "12 min")
    val card = PageProblem.card(raw("0 of 1 containers ready"), raw(attach), PageHealth.WARN, found = found)!!
    assertEquals("Attached to n1, not ready for 12 min", card.body!!.en())
    assertEquals("the cluster's words alone", attach, card.detail!!.en())
    assertFalse(card.excerpt)
    val short = PageProblem.card(raw("0 of 1 containers ready"), raw("Not attached"), PageHealth.WARN, found = found)!!
    assertEquals("Not attached\nAttached to n1, not ready for 12 min", short.body!!.en())
    assertNull(short.detail)
  }

  @Test
  fun theStateIsNotSaidTwice() {
    assertEquals("Unready resources: route", PageProblem.card(raw("Creating"), raw("Creating: Unready resources: route"), PageHealth.WARN)!!.body!!.en())
    assertEquals("Creating a route", PageProblem.card(raw("Creating"), raw("Creating a route"), PageHealth.WARN)!!.body!!.en())
  }

  @Test
  fun theAgeIsSaidOnceBesideTheTitle() {
    val since = Instant.parse("2026-12-24T22:23:00Z")
    val lasts = txt(R.string.object_not_ready_for, "11 min")
    val probe = "Readiness probe failed: Get \"http://10.0.0.7:10428/health\": context deadline exceeded (Client.Timeout exceeded while awaiting headers)"
    val card = PageProblem.card(raw("0 of 1 containers ready"), listOf(lasts, raw(probe)).joined("\n"), PageHealth.WARN, since)!!
    assertEquals(probe, card.body!!.en())
    assertEquals(probe, card.detail!!.en())
    assertNull("nothing left to say", PageProblem.card(raw("0 of 1 containers ready"), lasts, PageHealth.WARN, since)!!.body)
    assertEquals("the title has no age", "Not ready for 11 min", PageProblem.card(raw("0 of 1 ready"), lasts, PageHealth.WARN)!!.body!!.en())
  }

  @Test
  fun theDetailsShowOnlyWhenTheySayMore() {
    val card = PageProblem.card(null, raw(refused), PageHealth.FAIL)!!
    assertTrue("cut on the card", card.hasMore(cut = true))
    assertFalse("all of it is on the card", card.hasMore(cut = false))
    val wrapped = PageProblem.card(null, raw("ReconcileError: $refused"), PageHealth.FAIL)!!
    assertTrue("the card starts at the cause", wrapped.hasMore(cut = false))
    val crashed = PageProblem.card(raw("Keeps crashing"), listOf(raw(refused), raw("0 of 1 containers ready")).joined("\n"), PageHealth.FAIL, said = raw(refused))!!
    assertFalse("the card has it, and more", crashed.hasMore(cut = false))
    val stated = PageProblem.card(raw("Creating"), raw("Creating: $refused"), PageHealth.WARN)!!
    assertFalse("the title has the rest", stated.hasMore(cut = false))
    assertTrue("Lookout's words on the card, the cluster's under them", PageProblem.card(null, raw(refused), PageHealth.FAIL, found = raw("Attached to n1"))!!.hasMore(cut = false))
    assertFalse(PageProblem.card(null, raw("Not attached"), PageHealth.FAIL)!!.hasMore(cut = true))
  }

  @Test
  fun theClustersWordsCountInsideLookoutsSentence() {
    // Lookout's words around a long message of the cluster: the message makes it long.
    assertTrue(PageProblem.long(txt(R.string.mon_target_problem, "10.0.0.1:8080", raw(refused))))
    assertTrue(PageProblem.long(txt(R.string.kp_launch_failed, refused)))
    // A second line is never a line.
    assertTrue(PageProblem.long(raw("Insufficient cpu\nno node group can take it")))
    assertFalse(PageProblem.long(raw("Insufficient cpu\n")))
  }

  @Test
  fun aLookIsAmberAndWhatIsWellOrUnderWayHasNoCard() {
    assertEquals(Tone.CAUTION, PageProblem.card(raw("Ready"), raw(refused), PageHealth.WARN)!!.tone)
    assertNull(PageProblem.card(raw("0 of 1 ready"), raw(refused), PageHealth.PENDING))
    assertNull(PageProblem.card(raw("Ready"), null, null))
  }
}
