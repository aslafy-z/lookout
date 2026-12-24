package casa.nerds.lookout.page

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageProblemTest {
  private val hpa =
    "FailedGetResourceMetric: the HPA was unable to compute the replica count: failed to get cpu utilization: unable to get metrics for resource cpu: no metrics returned from resource metrics API"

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
    val card = PageProblem.card(null, raw(hpa), PageHealth.FAIL)!!
    assertEquals("What the cluster says", card.title.en())
    assertEquals(hpa, card.detail!!.en())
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
  fun theClustersWordsCountInsideLookoutsSentence() {
    // Lookout's words around a long message of the cluster: the message makes it long.
    assertTrue(PageProblem.long(txt(R.string.mon_target_problem, "10.0.0.1:8080", raw(hpa))))
    assertTrue(PageProblem.long(txt(R.string.kp_launch_failed, hpa)))
    // A second line is never a line.
    assertTrue(PageProblem.long(raw("Insufficient cpu\nno node group can take it")))
    assertFalse(PageProblem.long(raw("Insufficient cpu\n")))
  }

  @Test
  fun aLookIsAmberAndWhatIsWellOrUnderWayHasNoCard() {
    assertEquals(Tone.CAUTION, PageProblem.card(raw("Ready"), raw(hpa), PageHealth.WARN)!!.tone)
    assertNull(PageProblem.card(raw("0 of 1 ready"), raw(hpa), PageHealth.PENDING))
    assertNull(PageProblem.card(raw("Ready"), null, null))
  }
}
