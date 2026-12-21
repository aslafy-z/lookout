package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Verdict
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArgoConditionsTest {

  @Test
  fun anErrorBreaksTheAppAndComesBeforeAWarning() {
    val read =
      ArgoConditions.readings(
        listOf(
          ArgoCondition("OrphanedResourceWarning", "Application has 2 orphaned resources", "2026-12-10T11:55:00Z"),
          ArgoCondition("ComparisonError", "Failed to load target state", "2026-12-10T11:50:00Z"),
        )
      )
    assertEquals(listOf(Verdict.BROKEN, Verdict.LOOK), read.map { it.verdict })
    assertEquals("Argo CD cannot compare the app with its source", read[0].words?.en())
    // It has no status: its type stands alone, and its message is whole.
    assertEquals("ComparisonError", read[0].written)
    assertEquals("Failed to load target state", read[0].message)
    assertEquals(Instant.parse("2026-12-10T11:50:00Z"), read[0].since)
  }

  @Test
  fun aTypeLookoutDoesNotKnowHasNoWords() {
    val other = ArgoConditions.readings(listOf(ArgoCondition("SomeNewError", "it broke"))).single()
    assertEquals(Verdict.BROKEN, other.verdict)
    assertNull(other.words)
    assertEquals("SomeNewError", other.written)
  }
}
