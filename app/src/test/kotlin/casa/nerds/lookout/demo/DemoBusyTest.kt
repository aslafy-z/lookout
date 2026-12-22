package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.kube.KubeClient
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The busy Argo CD app of the demo (`demo_busy`): its resources, conditions and last sync, the other apps left as captured. */
class DemoBusyTest {

  private val data = listOf("src/main/assets/demo/cluster.json", "app/src/main/assets/demo/cluster.json").map(::File).first { it.exists() }.inputStream().use(DemoData::read)
  private val key = "argoproj.io/v1alpha1/applications"
  private val captured = data.list(key)!!
  private val busy = DemoBusy.list(key, captured, data)

  private fun app(name: String) = KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), busy.first { it["metadata"].toString().contains("\"name\":\"$name\"") })

  @Test
  fun theBusyAppTellsWhatAPageMustShow() {
    val app = app(DemoBusy.APP)
    val view = Argo.view(app)
    assertEquals(47, app.status.resources.size)
    assertEquals(listOf("ComparisonError", "OrphanedResourceWarning"), app.status.conditions.map { it.type }.sorted())
    assertEquals("Application has 8 orphaned resources", app.status.conditions.first { it.type == "OrphanedResourceWarning" }.message)
    assertEquals(2, view.failed)
    assertTrue(app.status.resources.any { it.requiresPruning })
    assertTrue(app.status.resources.any { it.health?.status == "Missing" })
  }

  @Test
  fun everyOtherListAndAppIsAsCaptured() {
    assertEquals(captured.size, busy.size)
    captured.zip(busy).filterNot { (c, _) -> c["metadata"].toString().contains("\"name\":\"${DemoBusy.APP}\"") }.forEach { (c, b) -> assertEquals(c, b) }
    assertEquals(data.list("v1/pods"), DemoBusy.list("v1/pods", data.list("v1/pods")!!, data))
  }
}
