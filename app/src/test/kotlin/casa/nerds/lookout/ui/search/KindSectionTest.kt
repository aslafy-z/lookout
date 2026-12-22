package casa.nerds.lookout.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class KindSectionTest {

  @Test
  fun podsAndDeploymentsComeFirstWhateverTheirCount() {
    val sections = KindSection.of(listOf("Service" to 46, "Job" to 7, "Deployment" to 45, "Pod" to 3))
    assertEquals(listOf(KindSection.WORKLOADS, KindSection.NETWORK), sections.map { it.first })
    assertEquals(listOf("Pod" to 3, "Deployment" to 45, "Job" to 7), sections.first().second)
  }

  @Test
  fun aKindOfNoSectionIsListedByNameAtTheEnd() {
    val sections = KindSection.of(listOf("Snapshot" to 9, "Backup" to 2, "Secret" to 1))
    assertEquals(listOf("Backup" to 2, "Snapshot" to 9), sections.last().second)
    assertEquals(KindSection.OTHER, sections.last().first)
  }

  @Test
  fun noKindIsInTwoSections() {
    val kinds = KindSection.entries.flatMap { it.kinds }
    assertEquals(kinds.distinct(), kinds)
  }

  @Test
  fun aLongKindBreaksBetweenItsWords() {
    fun words(kind: String) = breakable(kind).split('\u200B')
    assertEquals(listOf("Horizontal", "Pod", "Autoscaler"), words("HorizontalPodAutoscaler"))
    assertEquals(listOf("HTTP", "Route"), words("HTTPRoute"))
    assertEquals(listOf("Pod"), words("Pod"))
  }
}
