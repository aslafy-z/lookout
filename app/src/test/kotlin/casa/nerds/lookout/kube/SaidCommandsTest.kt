package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ArgoHealth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A command in a message of the cluster reads as it does in the object it is from. */
class SaidCommandsTest {
  private val json = Json { ignoreUnknownKeys = true }

  private val probe = "Liveness probe failed: command timed out: \"mysqladmin ping --password made-up-1\" timed out after 1s"
  private val probeRead = "Liveness probe failed: command timed out: \"mysqladmin ping --password <hidden>\" timed out after 1s"

  private val script = "sh -c web --token made-up-1 && touch /ready"
  private val scriptRead = "sh -c web --token <hidden> && touch /ready"
  private val hook = hook(script)
  private val hookRead = hook(scriptRead)

  private fun hook(command: String) =
    "Exec lifecycle hook ([$command]) for Container \"web\" in Pod \"web-1_shop(1)\" failed - error: command '$command' exited with 1: web: token: expired, message: \"web: token: expired\""

  private fun event(message: String) = KubeEvent(ObjectMeta(name = "e"), ObjectReference(kind = "Pod", name = "web", namespace = "shop"), message = message)

  private fun pod(waiting: String, command: String = "[]"): JsonObject =
    Json.parseToJsonElement(
        """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"web","namespace":"shop"},"spec":{"containers":[{"name":"web","image":"web:1","command":$command}]},
          "status":{"containerStatuses":[{"name":"web","state":{"waiting":{"reason":"PostStartHookError","message":${JsonPrimitive(waiting)}}},
          "lastState":{"terminated":{"reason":"StartError","exitCode":128,"message":${JsonPrimitive(waiting)}}}}]}}"""
      )
      .jsonObject

  @Test
  fun theCommandOfAMessageIsReadAsOne() {
    val said =
      listOf(
        probe to probeRead,
        "Liveness probe failed: command \"sh -c web --password=\\\"made up 1\\\" -v\" timed out" to "Liveness probe failed: command \"sh -c web --password=\\\"<hidden>\\\" -v\" timed out",
        hook to hookRead,
        hook("sh -c export DB_PASSWORD='made up 1'\nweb --token made-up-2") to hook("sh -c export DB_PASSWORD='<hidden>'\nweb --token <hidden>"),
        "unable to start container process: exec: \"web --password made-up-1\": executable file not found in \$PATH: unknown" to
          "unable to start container process: exec: \"web --password <hidden>\": executable file not found in \$PATH: unknown",
        "exec: \"/web --password made-up-1\": stat /web --password made-up-1: no such file or directory" to "exec: \"/web --password <hidden>\": stat /web --password <hidden>: no such file or directory",
        "executable file `web --password made-up-1` not found in \$PATH: No such file or directory" to "executable file `web --password <hidden>` not found in \$PATH: No such file or directory",
      )
    assertEquals(said.joinToString("\n") { it.second }, said.joinToString("\n") { event(it.first).said })
  }

  @Test
  fun theRestOfAMessageIsProse() {
    for (message in
      listOf(
        "Readiness probe failed: token: expired",
        "the password: wrong, the command failed",
        "Liveness probe failed: command timed out: \"web --password \$PASSWORD\" timed out after 1s",
        "Readiness probe failed: HTTP probe failed with statuscode: 503",
        "command 'web --password never closed",
      )) assertEquals(message, event(message).said)
  }

  @Test
  fun theStateOfAContainerReadsTheSame() {
    val status = json.decodeFromString(PodStatus.serializer(), pod(hook)["status"].toString()).containerStatuses.single()
    assertEquals(listOf(hookRead, hookRead), listOf(status.state.waiting?.message, status.lastState.terminated?.message))
    assertEquals(hookRead, json.decodeFromString(ArgoHealth.serializer(), """{"status":"Degraded","message":${JsonPrimitive(hook)}}""").message)
    val conditions = """{"kind":"Web","status":{"conditions":[{"type":"Ready","status":"False","message":${JsonPrimitive(probe)}}]}}"""
    assertEquals(probeRead, ObjectFacts.conditions(Json.parseToJsonElement(conditions).jsonObject).single().message)
  }

  @Test
  fun theYamlReadsTheSame() {
    val live = pod(hook, """["sh","-c","web --token made-up-1 && touch /ready"]""")
    val text = YamlView.render(live)
    assertTrue(YamlView.hides(live))
    assertFalse(text, "made-up" in text)
    assertTrue(text, "web: token: expired" in text && "touch /ready" in text)
    for ((version, field) in listOf("v1" to "message", "events.k8s.io/v1" to "note")) {
      val event = Json.parseToJsonElement("""{"apiVersion":"$version","kind":"Event","metadata":{"name":"e"},"$field":${JsonPrimitive(probe)}}""").jsonObject
      assertEquals(field, probeRead, (InlineCredentials.at(ChartValues.hidden(event), listOf(field)) as JsonPrimitive).content)
      assertFalse("made-up" in YamlView.render(event))
    }
    assertFalse(YamlView.hides(pod("Back-off pulling image \"web:1\"")))
  }

  @Test(timeout = 20_000)
  fun aLongMessageIsReadAtOnce() {
    val long = listOf("Exec lifecycle hook ([ ".repeat(20_000), "command '".repeat(50_000), "command \"${"\\\"".repeat(100_000)}", "exec: \"a\": stat ".repeat(20_000), hook("web --password ${"x".repeat(100_000)}"))
    for (message in long) assertTrue(event(message).said.isNotEmpty())
  }
}
