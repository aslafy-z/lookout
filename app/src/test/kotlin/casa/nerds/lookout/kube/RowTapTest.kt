package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every row of an object's page that names an object opens it; a row with more to tell unfolds; the rest take no tap. */
class RowTapTest {

  private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

  @Test
  fun thePodsThatMountAClaimOpen() {
    val page = KindPages.pvc(json("""{"metadata": {"name": "data", "namespace": "media"}, "status": {"phase": "Bound"}}"""), listOf("app-0", "app-1"))
    assertEquals(listOf(RowTap.OPEN, RowTap.OPEN), page.entries.map { it.tap })
    assertEquals(listOf("Pod"), page.entries.map { it.target?.kind }.distinct())
  }

  @Test
  fun theJobsOfACronJobOpen() {
    val job = json("""{"metadata": {"name": "backup-1", "namespace": "home"}, "status": {"active": 1}}""")
    val page = KindPages.cronJob(json("""{"metadata": {"name": "backup", "namespace": "home"}, "spec": {"schedule": "0 2 * * *"}}"""), listOf(job))
    assertEquals(listOf(RowTap.OPEN), page.entries.map { it.tap })
  }

  @Test
  fun theRoutesOfAnIngressOpenTheirService() {
    val page =
      KindPages.ingress(
        json("""{"metadata": {"name": "tv", "namespace": "media"}, "spec": {"rules": [{"host": "tv.example.com", "http": {"paths": [{"path": "/", "backend": {"service": {"name": "jellyfin", "port": {"number": 8096}}}}]}}]}}""")
      )
    assertEquals(listOf(RowTap.OPEN), page.entries.map { it.tap })
    assertEquals("Service", page.entries.single().target?.kind)
  }

  @Test
  fun theContainersOfAWorkloadUnfold() {
    val page = KindPages.workload(json("""{"metadata": {"name": "app"}, "spec": {"template": {"spec": {"containers": [{"name": "app", "image": "nginx:1.27"}]}}}}"""), "Deployment")
    assertEquals(listOf(RowTap.UNFOLD), page.entries.map { it.tap })
  }

  @Test
  fun anEntryWithNothingMoreTakesNoTap() {
    val page = KindPages.node(json("""{"metadata": {"name": "worker-1"}, "spec": {"taints": [{"key": "dedicated", "value": "gpu", "effect": "NoSchedule"}]}}"""))
    assertEquals(listOf(RowTap.NONE), page.entries.map { it.tap })
  }

  @Test
  fun anEntryNamingAnObjectOpensItEvenWithMoreToTell() {
    assertEquals(RowTap.OPEN, Entry("app-0", target = Ref("Pod", "media", "app-0"), more = listOf(casa.nerds.lookout.text.raw("a") to casa.nerds.lookout.text.raw("b"))).tap)
  }
}
