package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.AlertClusters
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.ArgoAppList
import casa.nerds.lookout.integrations.LogQueries
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.RangeResponse
import java.io.ByteArrayInputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.decodeFromStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KeptTest {
  private val json = KubeClient.json

  @OptIn(ExperimentalSerializationApi::class)
  private fun apps(text: String) = json.decodeFromStream(ArgoAppList.serializer(), ByteArrayInputStream(text.toByteArray())).items

  private fun app(name: String, status: String) = """{"metadata":{"name":"$name"},"status":{"resources":[{"kind":"Service","name":"a","status":$status}]}}"""

  private val odd = app("odd", """{"was":"Synced"}""")

  @Test
  fun anItemThatDoesNotFitLeavesTheOthers() {
    val read = apps("""{"kind":"List","items":[${app("one", "\"Synced\"")},$odd,${app("two", "null")}],"metadata":{}}""")
    assertEquals(listOf("one", "two"), read.map { it.metadata.name })
    assertEquals(1, Kept.unread(read))
    assertEquals(0, Kept.unread(apps("""{"items":[${app("one", "null")}]}""")))
    assertEquals(0, apps("""{"items":[]}""").size)
  }

  @Test
  fun aListOfWhichNothingFitsOrThatIsCutFails() {
    assertThrows(SerializationException::class.java) { apps("""{"items":[$odd]}""") }
    assertThrows(SerializationException::class.java) { apps("""{"items":[${app("one", "null")},{"metadata":""") }
  }

  @Test
  fun anAlertWithALabelThatHoldsNothingIsKept() {
    val alerts = json.decodeFromString(KeptItems(AmAlert.serializer()), """[{"labels":{"alertname":"Down","severity":"critical","team":null},"annotations":{"summary":["x"]}},{"labels":{"alertname":"Up"},"status":3}]""")
    assertEquals(mapOf("alertname" to "Down", "severity" to "critical"), alerts.single().labels)
    assertEquals(1, Kept.unread(alerts))
    val marked = AlertClusters(mapOf("alertname" to setOf("mine")), mapOf("alertname" to setOf("Down"))).mark(alerts)
    assertEquals("Down", marked.single().elsewhere)
    assertEquals("the count goes with the list", 1, Kept.unread(marked))
  }

  @Test
  fun aStreamOrASeriesWithANullLabelIsKept() {
    val lines = LogQueries.parseLoki("""{"status":"success","data":{"result":[{"stream":{"pod":"web-1","trace":null},"values":[["1000000000","hello"]]}]}}""")
    assertEquals(listOf("web-1" to "hello"), lines.map { it.pod to it.text })
    val series = Prom.parse(json.decodeFromString(RangeResponse.serializer(), """{"status":"success","data":{"result":[{"metric":{"pod":"a","x":null},"values":[[1,"2"]]},{"metric":{},"values":"no"}]}}"""))
    assertEquals(1, series.size)
  }
}
