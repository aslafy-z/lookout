package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The message about an object that may hold a credential does not tell what a request was asked. */
class SaidAddressesTest {
  private val failed = "Get \"https://shop:example@ci.example.com/check?of=example\": EOF"
  private val kept = "Get \"https://<hidden>@ci.example.com/check?of=example\": EOF"
  private val short = "Get \"https://ci.example.com/…\": EOF"

  @Test
  fun anAddressInAnEventStopsAtItsHost() {
    fun said(kind: String?) = KubeEvent(ObjectMeta(name = "e"), ObjectReference(kind = kind, name = "web", namespace = "shop"), message = " $failed\n").said
    for (kind in listOf("Rollout", "AnalysisRun", "ScaledObject")) assertEquals(kind, short, said(kind))
    for (kind in listOf("Certificate", "Pod", null)) assertEquals("$kind", kept, said(kind))
  }

  @Test
  fun theUserOfAnAddressEndsAtItsLastAt() {
    for ((said, told) in
      listOf(
        "Get https://shop:ex@mple@ci.example.com/check: EOF" to "Get https://ci.example.com/… EOF",
        "Get \"http://shop:ex@mple@ci.example.com:8080\": EOF" to "Get \"http://ci.example.com:8080\": EOF",
        "see https://keda.sh/docs or ask ops@example.com" to "see https://keda.sh/… or ask ops@example.com",
      )) assertEquals(told, SaidAddresses.toHost(said))
  }

  @Test
  fun anAddressInAConditionStopsAtItsHost() {
    fun told(kind: String, message: String) =
      ObjectFacts.conditions(Json.parseToJsonElement("""{"kind":"$kind","status":{"conditions":[{"type":"Progressing","status":"False","message":${JsonPrimitive(message)}}]}}""").jsonObject).single().message
    assertEquals(listOf(short, kept, "3 of 3 pods, http://metrics"), listOf(told("Rollout", failed), told("Certificate", failed), told("Rollout", "3 of 3 pods, http://metrics")))
  }
}
