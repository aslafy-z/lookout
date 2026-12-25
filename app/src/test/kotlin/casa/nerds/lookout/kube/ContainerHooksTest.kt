package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the row of a container says of its hooks, of its stop and of its restarts. */
class ContainerHooksTest {
  private fun rows(container: String, pod: String = "", list: String = "containers"): List<String> {
    val spec = Json.parseToJsonElement("""{$pod"$list":[{"name":"web",$container}]}""").jsonObject
    return KindPages.containers(spec).single().more.map { (label, value) -> "${label.en()}: ${value.en()}" }
  }

  private fun stop(hook: String, pod: String = ""): String = rows(""""lifecycle":{"preStop":$hook}""", pod).single()

  @Test
  fun eachHookSaysWhatItRuns() {
    assertEquals(
      listOf("postStart hook: sh -c curl -fsS localhost:8080/warm", "preStop hook: HTTP GET :8080/drain", "Stop signal: SIGQUIT"),
      rows(""""lifecycle":{"postStart":{"exec":{"command":["sh","-c","curl -fsS\\n localhost:8080/warm"]}},"preStop":{"httpGet":{"path":"/drain","port":8080}},"stopSignal":"SIGQUIT"}"""),
    )
    assertEquals("a credential stays hidden", "preStop hook: consul leave --token ${YamlView.HIDDEN}", stop("""{"exec":{"command":["consul","leave","--token","s3cr3t"]}}"""))
    assertEquals(emptyList<String>(), rows(""""lifecycle":{}"""))
  }

  @Test
  fun aHookThatWaitsAsLongAsThePodHasToStopSaysSo() {
    assertEquals("preStop hook: sleep 15 s", stop("""{"sleep":{"seconds":15}}"""))
    assertEquals("preStop hook: sleep 30 · all of the 30 s given to stop", stop("""{"exec":{"command":["sleep","30"]}}"""))
    assertEquals("preStop hook: /bin/sh -c sleep 30 · all of the 30 s given to stop", stop("""{"exec":{"command":["/bin/sh","-c","sleep 30"]}}"""))
    assertEquals("preStop hook: sleep 30", stop("""{"exec":{"command":["sleep","30"]}}""", """"terminationGracePeriodSeconds":60,"""))
    assertEquals("more than a wait", "preStop hook: sh -c sleep 40 && nginx -s quit", stop("""{"exec":{"command":["sh","-c","sleep 40 && nginx -s quit"]}}"""))
  }

  @Test
  fun aRestartPolicyOfItsOwnIsToldWithItsExitCodes() {
    val never = """"restartPolicy":"Never","""
    fun rule(action: String, operator: String, vararg codes: Int) = """{"action":"$action","exitCodes":{"operator":"$operator","values":[${codes.joinToString()}]}}"""
    assertEquals(
      listOf("Restart policy: Never · restarts on exit 42, 43 · all containers restart on any exit but 0"),
      rows(""""restartPolicy":"Never","restartPolicyRules":[${rule("Restart", "In", 42, 43)},${rule("RestartAllContainers", "NotIn", 0)}]""", never),
    )
    assertEquals(listOf("Restart policy: OnFailure"), rows(""""restartPolicy":"OnFailure"""", never))
    assertEquals("that of its pod", emptyList<String>(), rows(""""restartPolicy":"Never"""", never))
    assertEquals("its role says it", emptyList<String>(), rows(""""restartPolicy":"Always"""", never, "initContainers"))
  }

  @Test
  fun aPodThatAsksForAnotherTimeToStopSaysIt() {
    fun time(spec: String) = ContainerHooks.timeToStop(Json.parseToJsonElement(spec))?.let { (label, value) -> "${label.en()}: ${value.en()}" }
    assertEquals("Time to stop: 10 min", time("""{"terminationGracePeriodSeconds":600}"""))
    assertEquals(null, time("""{"terminationGracePeriodSeconds":30}"""))
    assertEquals(null, time("{}"))
  }
}
