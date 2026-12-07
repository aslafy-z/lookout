package casa.nerds.lookout.store

import casa.nerds.lookout.integrations.HelmSummary
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HelmSnapshotTest {
  private val json = Json { ignoreUnknownKeys = true }

  private val snapshot =
    HelmSnapshot(
      mapOf(
        "sh.helm.release.v1.shop.v2/0a1b" to HelmSummary("demo", "1.0.0", "3.10", "superseded"),
        "sh.helm.release.v1.shop.v1/9f8e" to HelmSummary(null, null, null, "failed"),
      )
    )

  @Test
  fun survivesARoundTrip() {
    assertEquals(snapshot, json.decodeFromString(HelmSnapshot.serializer(), json.encodeToString(HelmSnapshot.serializer(), snapshot)))
  }

  @Test
  fun holdsNothingOfAPayloadButItsSummary() {
    val fields = HelmSummary.serializer().descriptor.let { d -> (0 until d.elementsCount).map(d::getElementName) }
    assertEquals(listOf("chart", "chartVersion", "appVersion", "status"), fields)
    val text = json.encodeToString(HelmSnapshot.serializer(), snapshot)
    listOf("values", "manifest", "notes", "objects").forEach { assertFalse(it, it in text) }
  }
}
