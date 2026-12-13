package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.components.icon
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArgoConditionsTest {

  private val now: Instant = Instant.parse("2026-12-10T12:00:00Z")

  private val message = "Failed to load target state: failed to generate manifest for source 1 of 1: rpc error: code = Unknown desc = kustomize build failed"

  @Test
  fun anErrorIsACriticalNoticeInLookoutsWordsWithArgoCdsUnderIt() {
    val n = ArgoConditions.notice(ArgoCondition("ComparisonError", message, "2026-12-10T11:55:00Z"), now)
    assertEquals(Tone.CRITICAL, n.tone)
    // A strip in the Overview's flow, one line until tapped: the page keeps its content in sight.
    assertEquals(Presentation.COMPACT, n.presentation)
    assertEquals("Argo CD cannot compare the app with its source", n.title.en())
    assertEquals("ComparisonError, 5 min ago: $message", n.body?.en())
    // The body is cut to a few lines; the whole message, as Argo CD wrote it, is the technical details.
    assertTrue(n.excerpt)
    assertEquals(message, n.detail?.en())
  }

  @Test
  fun aWarningIsACautionAndAConditionOfNoKnownTypeKeepsItsType() {
    val warning = ArgoConditions.notice(ArgoCondition("OrphanedResourceWarning", "Application has 2 orphaned resources"), now)
    assertEquals(Tone.CAUTION, warning.tone)
    assertEquals("OrphanedResourceWarning: Application has 2 orphaned resources", warning.body?.en())
    // A warning is read where it shows: whole, with nothing to copy.
    assertFalse(warning.excerpt)
    assertNull(warning.detail)
    assertEquals(Presentation.COMPACT, warning.presentation)
    val other = ArgoConditions.notice(ArgoCondition("SomeNewError", "it broke"), now)
    assertEquals(Tone.CRITICAL, other.tone)
    assertEquals("SomeNewError", other.title.en())
    // The type is the title: the body does not repeat it.
    assertEquals("it broke", other.body?.en())
  }

  @Test
  fun anErrorStripShowsTheFailureIconAndAWarningStripTheTriangle() {
    val error = ArgoConditions.notice(ArgoCondition("ComparisonError", message), now)
    assertEquals(R.drawable.ic_notice_failed, error.glyph.icon(error.loudest))
    val warning = ArgoConditions.notice(ArgoCondition("OrphanedResourceWarning", "Application has 2 orphaned resources"), now)
    assertEquals(R.drawable.ic_notice_partial, warning.glyph.icon(warning.loudest))
  }
}
