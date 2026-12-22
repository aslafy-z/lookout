package casa.nerds.lookout.demo

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.WriteAction
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

/** A dry run in the demo goes through the demo's own webhooks, as the API server sends a real one through them. */
class DemoAdmissionTest {

  private val data = listOf("src/main/assets/demo/cluster.json", "app/src/main/assets/demo/cluster.json").map(::File).first { it.exists() }.inputStream().use(DemoData::read)
  private val kube = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(data) })

  private fun refusal(action: WriteAction): KubeApiException? = runBlocking { runCatching { kube.writes.apply(action, dryRun = true) }.exceptionOrNull() as KubeApiException? }

  @Test
  fun aWriteCaughtByADownWebhookThatFailsClosedIsRefused() {
    val refused = refusal(WriteAction.Restart("Deployment", "media", "jellyfin"))
    assertEquals(500, refused?.code)
    assertEquals(
      "Internal error occurred: failed calling webhook \"validate.volume-guard.lookout.dev\": failed to call webhook: Post \"https://volume-guard.kube-system.svc:443/validate?timeout=5s\": no endpoints available for service \"volume-guard\"",
      refused?.message,
    )
  }

  @Test
  fun aCreationInItsNamespaceIsRefusedToo() {
    val claim = Json.parseToJsonElement("""{"apiVersion": "v1", "kind": "PersistentVolumeClaim", "metadata": {"name": "books", "namespace": "media"}, "spec": {}}""").jsonObject
    assertEquals(500, refusal(WriteAction.Create("/api/v1/namespaces/media/persistentvolumeclaims", "media", "books", "PersistentVolumeClaim", claim))?.code)
  }

  @Test
  fun aWriteNoDownWebhookStopsIsAccepted() {
    // Another namespace, whose webhook that is down fails open.
    assertEquals(null, refusal(WriteAction.Restart("Deployment", "home", "esphome")))
    assertEquals(null, refusal(WriteAction.Restart("Deployment", "monitoring", "grafana")))
    // The rule of the one that fails closed names Deployments, not their scale.
    assertEquals(null, refusal(WriteAction.Scale("Deployment", "media", "jellyfin", from = 1, to = 2)))
  }

  @Test
  fun aScaleReadsAsTheReplicasOfItsWorkload() = runBlocking {
    val scale = kube.raw("/apis/apps/v1/namespaces/media/deployments/immich-server/scale").jsonObject
    assertEquals("Scale", scale["kind"]?.jsonPrimitive?.content)
    assertEquals("2", scale["spec"]?.jsonObject?.get("replicas")?.jsonPrimitive?.content)
    assertEquals("2", scale["status"]?.jsonObject?.get("replicas")?.jsonPrimitive?.content)
    assertEquals(404, (runCatching { kube.raw("/api/v1/nodes/worker-1/scale") }.exceptionOrNull() as KubeApiException).code)
  }
}
