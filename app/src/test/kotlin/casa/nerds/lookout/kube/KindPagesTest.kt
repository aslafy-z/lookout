package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KindPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  @Test
  fun aDeploymentMidRollout() {
    val page =
      KindPages.workload(
        json(
          """{"metadata":{"generation":4,"annotations":{"deployment.kubernetes.io/revision":"7"}},
          "spec":{"replicas":3,"strategy":{"type":"RollingUpdate","rollingUpdate":{"maxSurge":"25%","maxUnavailable":0}},
          "template":{"spec":{"containers":[{"name":"web","image":"nginx:1.27","resources":{"requests":{"cpu":"100m","memory":"70Mi"},"limits":{"cpu":"1"}},
          "ports":[{"containerPort":53,"protocol":"UDP","name":"dns"},{"containerPort":8080,"protocol":"TCP"}]}]}}},
          "status":{"observedGeneration":3,"readyReplicas":2,"updatedReplicas":1,"availableReplicas":2}}"""
        ),
        "Deployment",
      ).en()
    assertEquals(listOf(Stat("1", "up to date", true), Stat("2", "available")), page.stats)
    assertEquals("RollingUpdate · max surge 25% · max unavailable 0", page.rows.first { it.first == "Strategy" }.second)
    assertEquals("7", page.rows.first { it.first == "Revision" }.second)
    assertTrue(page.rows.any { it.first == "Rollout" })
    assertEquals(listOf("Image" to "nginx:1.27"), page.entries.single().facts)
    assertEquals(
      listOf("CPU" to "request 100m · limit 1", "Memory" to "request 70 MiB · no limit", "Ports" to "53/UDP\u00A0dns · 8080"),
      page.entries.single().more,
    )
  }

  @Test
  fun aSecretKeepsItsValuesHidden() {
    val page = KindPages.secret(json("""{"type":"kubernetes.io/tls","data":{"tls.crt":"aGVsbG8=","bin":"AAEC"}}""")).en()
    assertEquals(listOf("tls.crt", "bin"), page.entries.map { it.title })
    assertEquals(Entry("tls.crt", "5 B", value = "hello", hidden = true), page.entries[0])
    assertEquals("AAEC", page.entries[1].value)
    assertEquals("tls", page.stats[1].value)
  }

  @Test
  fun aConfigMapShowsItsValues() {
    val page = KindPages.configMap(json("""{"data":{"app.conf":"a=1\nb=2"}}""")).en()
    assertEquals(Entry("app.conf", "7 B · 2 lines", value = "a=1\nb=2"), page.entries.single())
  }

  @Test
  fun anIngressListsHostsToServices() {
    val page =
      KindPages.ingress(
        json(
          """{"metadata":{"namespace":"media"},"spec":{"ingressClassName":"nginx","tls":[{"hosts":["tv.lab"]}],
          "rules":[{"host":"tv.lab","http":{"paths":[{"path":"/","backend":{"service":{"name":"jellyfin","port":{"number":8096}}}}]}}]}}"""
        )
      ).en()
    assertEquals(Entry("tv.lab/", "→ jellyfin:8096", target = Ref("Service", "media", "jellyfin")), page.entries.single())
    assertEquals("nginx", page.rows.first { it.first == "Class" }.second)
  }

  @Test
  fun aCronJobWhoseLastRunFailed() {
    val page =
      KindPages.cronJob(
        json(
          """{"metadata":{"namespace":"mb"},"spec":{"schedule":"0 * * * *"},
          "status":{"lastScheduleTime":"2026-12-04T10:00:00Z","lastSuccessfulTime":"2026-12-04T08:00:00Z"}}"""
        ),
        listOf(json("""{"metadata":{"name":"mb-1"},"status":{"failed":1}}""")),
        Instant.parse("2026-12-04T10:30:00Z"),
      ).en()
    assertEquals(Stat("30 min ago", "last run", true), page.stats[2])
    assertEquals(Entry("mb-1", "failed", ok = false, target = Ref("Job", "mb", "mb-1")), page.entries.single())
  }

  @Test
  fun quantitiesReadAsBytes() {
    assertEquals("15.6 GiB", KindPages.bytes("16323848Ki"))
    assertEquals("2 KiB", KindPages.bytes("2048"))
    assertEquals("500m", KindPages.bytes("500m"))
    assertEquals("12 cores", KindPages.cores("11950m").en())
    assertEquals("0.5 cores", KindPages.cores("500m").en())
    assertEquals("4 cores", KindPages.cores("4").en())
  }
}
