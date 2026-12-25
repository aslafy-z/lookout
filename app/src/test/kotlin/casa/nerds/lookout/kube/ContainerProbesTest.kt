package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a container's row says of its probes. */
class ContainerProbesTest {
  private fun rows(container: String): List<String> {
    val raw = Json.parseToJsonElement("""{"kind":"Pod","metadata":{"name":"web-1"},"spec":{"containers":[$container]}}""").jsonObject
    return KindPages.podContainers(raw, KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)).single().spec.more.map { (label, value) -> "${label.en()}: ${value.en()}" }
  }

  @Test
  fun eachProbeSaysWhatIsAskedAndItsPace() {
    assertEquals(
      listOf(
        "Ports: 8080",
        "Startup probe: TCP :5432 · every 5 s · timeout 1 s · 30 tries",
        "Readiness probe: HTTPS GET :https/ready · after 15 s · every 10 s · timeout 2 s · 1 try",
        "Liveness probe: HTTP GET :8080/ · every 10 s · timeout 1 s · 3 tries",
      ),
      rows(
        """{"name":"web","image":"web:1","ports":[{"containerPort":8080}],
          "livenessProbe":{"httpGet":{"port":8080,"httpHeaders":[{"name":"Authorization","value":"Bearer s3cr3t"}]}},
          "readinessProbe":{"httpGet":{"path":"ready","port":"https","scheme":"HTTPS"},"initialDelaySeconds":15,"periodSeconds":10,"timeoutSeconds":2,"failureThreshold":1},
          "startupProbe":{"tcpSocket":{"port":5432},"periodSeconds":5,"timeoutSeconds":1,"failureThreshold":30}}"""
      ),
    )
  }

  @Test
  fun aCommandReadsOnOneLineAndIsCut() {
    fun command(vararg words: String) = rows("""{"name":"db","livenessProbe":{"exec":{"command":[${words.joinToString(",") { "\"$it\"" }}]}}}""").single().substringBefore(" · ")
    assertEquals("Liveness probe: sh -c pg_isready -U app", command("sh", "-c", "pg_isready\\n  -U app"))
    assertEquals("Liveness probe: " + "x".repeat(80) + "…", command("x".repeat(200)))
    assertEquals(listOf("Liveness probe: gRPC :9090 health · every 10 s · timeout 1 s · 3 tries"), rows("""{"name":"db","livenessProbe":{"grpc":{"port":9090,"service":"health"}}}"""))
    assertEquals("a credential stays hidden", "Liveness probe: mysqladmin ping --password ${YamlView.HIDDEN}", command("mysqladmin", "ping", "--password", "s3cr3t"))
    assertEquals("no probe", emptyList<String>(), rows("""{"name":"db"}"""))
  }
}
