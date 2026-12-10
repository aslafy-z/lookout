package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.en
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
    assertEquals(Presentation.EXPANDED, n.presentation)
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
    // It stays in the flow of the Overview, without a box of its own.
    assertEquals(Presentation.INLINE, warning.presentation)
    val other = ArgoConditions.notice(ArgoCondition("SomeNewError", "it broke"), now)
    assertEquals(Tone.CRITICAL, other.tone)
    assertEquals("SomeNewError", other.title.en())
    // The type is the title: the body does not repeat it.
    assertEquals("it broke", other.body?.en())
  }
}
